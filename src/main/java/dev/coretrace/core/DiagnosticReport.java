package dev.coretrace.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.nio.file.LinkOption;

/** Small shareable error report. No query, server address, chat line or record content is included. */
public final class DiagnosticReport {
    private DiagnosticReport() {}
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS")
            .withZone(ZoneOffset.UTC);

    public record Incident(String version, long timeUtcMs, String category, String code,
                           int savedPages, int announcedPages, int queuePosition, int queueSize,
                           int recoveryAttempts, int spamKickCount, int smartDelayMs,
                           boolean smartCsv, List<String> recentEvents, Throwable exception,
                           String sourceExport) {
        public Incident(String version, long timeUtcMs, String category, String code,
                        int savedPages, int announcedPages, int queuePosition, int queueSize,
                        int recoveryAttempts, int spamKickCount, int smartDelayMs,
                        boolean smartCsv, List<String> recentEvents, Throwable exception) {
            this(version, timeUtcMs, category, code, savedPages, announcedPages, queuePosition, queueSize,
                    recoveryAttempts, spamKickCount, smartDelayMs, smartCsv, recentEvents, exception, "exports");
        }
        public Incident withSourceExport(String source) {
            return new Incident(version, timeUtcMs, category, code, savedPages, announcedPages, queuePosition,
                    queueSize, recoveryAttempts, spamKickCount, smartDelayMs, smartCsv, recentEvents, exception, source);
        }
    }

    public static boolean reportable(CaptureEngine.Outcome outcome, boolean checkingRecovery, boolean retriesExhausted) {
        return switch (outcome) {
            case MISMATCH, STORAGE_ERROR -> true;
            case TIMEOUT, SERVER_ERROR -> !checkingRecovery || retriesExhausted;
            default -> false;
        };
    }

    public static Path write(Path directory, Incident incident) throws IOException {
        Files.createDirectories(directory);
        String filename = "error-report-" + NAME.format(Instant.ofEpochMilli(incident.timeUtcMs()))
                + "-" + UUID.randomUUID().toString().substring(0, 8) + ".txt";
        Path report = directory.resolve(filename);
        SessionFiles.writeAtomic(report, text(incident));
        return report;
    }

    /** Delete only genuine reports in the dedicated directory, using the UTC timestamp in their filename. */
    public static int prune(Path directory, Instant now, int retentionDays) throws IOException {
        if (retentionDays < 1 || retentionDays > 36500) throw new IllegalArgumentException("Invalid report retention");
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return 0;
        int removed = 0;
        try (var files = Files.newDirectoryStream(directory, "error-report-*.txt")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (!name.matches("error-report-[0-9]{8}-[0-9]{6}-[0-9]{3}-[a-f0-9]{8}\\.txt")
                        || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                Instant created;
                try { created = NAME.parse(name.substring(13, 32), Instant::from); }
                catch (java.time.DateTimeException invalid) { continue; }
                if (created.plus(Duration.ofDays(retentionDays)).isAfter(now)) continue;
                try (var reader = Files.newBufferedReader(file)) {
                    if (!"CORETRACE ERROR REPORT".equals(reader.readLine())) continue;
                }
                Files.delete(file);
                removed++;
            }
        }
        return removed;
    }

    public static String text(Incident incident) {
        StringBuilder result = new StringBuilder("CORETRACE ERROR REPORT\n");
        result.append("Version: ").append(code(incident.version())).append('\n');
        result.append("Java: ").append(code(System.getProperty("java.version", "unknown"))).append('\n');
        result.append("Time UTC: ").append(Instant.ofEpochMilli(incident.timeUtcMs())).append('\n');
        result.append("Category: ").append(code(incident.category())).append('\n');
        result.append("Code: ").append(code(incident.code())).append('\n');
        result.append("Source export: ").append(sourceExport(incident.sourceExport())).append('\n');
        String explanation = switch (incident.code() == null ? "" : incident.code()) {
            case "smart.search_exhausted" -> "The configured search-page budget was exhausted without a verified record overlap. Saved progress was retained. Review the recovery search limit before retrying.";
            case "smart.search_boundary" -> "The search reached the first or last server page without a verified record overlap. Raising the page budget alone may not help.";
            case "smart.unexpected_page" -> "A recovery footer had an unexpected page number or no preceding header. Responses may have overlapped or the active lookup may have changed.";
            case "smart.anchor_insufficient" -> "Fewer than three distinct saved events were available to verify the overlap safely.";
            case "smart.anchor_passed" -> "The initial search passed the saved timestamp without finding the required event sequence.";
            case "smart.missing_time", "smart.anchor_time_incompatible" -> "A server timestamp was missing, invalid or incompatible. Record matching could not be verified.";
            case "smart.changed_zone" -> "Server timestamps used incompatible time zones.";
            case "smart.changed_order" -> "Server timestamps were not in the expected newest-to-oldest order.";
            case "smart.recovery_timeout" -> "The requested recovery page was not completed before the configured timeout.";
            case "smart.recovery_page_limit" -> "A recovery page exceeded the 512-line response guard.";
            case "smart.recovery_total_changed" -> "The server page total changed during overlap search; combining these responses was rejected.";
            default -> "";
        };
        if (!explanation.isEmpty()) result.append("Explanation: ").append(explanation).append('\n');
        result.append("Saved pages: ").append(Math.max(0, incident.savedPages())).append('\n');
        result.append("Announced pages: ").append(Math.max(0, incident.announcedPages())).append('\n');
        result.append("Queue position: ").append(Math.max(0, incident.queuePosition())).append('/')
                .append(Math.max(0, incident.queueSize())).append('\n');
        result.append("Recovery attempts: ").append(Math.max(0, incident.recoveryAttempts())).append('\n');
        result.append("Spam kicks in learning profile: ").append(Math.max(0, incident.spamKickCount())).append('\n');
        result.append("Smart Delay ms: ").append(Math.max(0, incident.smartDelayMs())).append('\n');
        result.append("Smart CSV: ").append(incident.smartCsv()).append('\n');
        if (incident.recentEvents() != null && incident.recentEvents().stream().anyMatch(e -> e.startsWith("recovery_"))) {
            result.append("Recovery diagnostics (server pages, not saved-page numbers):\n");
            for (String event : incident.recentEvents().stream().filter(e -> e.startsWith("recovery_")).limit(16).toList())
                result.append("- ").append(code(event)).append('\n');
        }
        result.append("Recent internal events:\n");
        if (incident.recentEvents() != null) for (String event : incident.recentEvents().stream().filter(e -> !e.startsWith("recovery_")).limit(16).toList())
            result.append("- ").append(code(event)).append('\n');
        if (incident.exception() != null) {
            result.append("Exception: ").append(code(incident.exception().getClass().getName())).append('\n');
            for (StackTraceElement frame : incident.exception().getStackTrace()) {
                if (!frame.getClassName().startsWith("dev.coretrace.")) continue;
                result.append("  at ").append(code(frame.getClassName())).append('.')
                        .append(code(frame.getMethodName())).append(':').append(frame.getLineNumber()).append('\n');
                if (result.length() > 4096) break;
            }
        }
        result.append("\nNo commands, addresses, chat messages or captured records are included.\n");
        return result.toString();
    }

    private static String code(String value) {
        return value == null || !value.matches("[A-Za-z0-9_.+$-]{1,120}") ? "redacted" : value;
    }
    private static String sourceExport(String value) {
        if (value == null || value.equals("exports")) return "exports";
        if (!value.startsWith("exports/")) return "redacted";
        String folder = value.substring("exports/".length());
        if (folder.isBlank() || folder.length() > 120 || folder.equals(".") || folder.equals("..")
                || folder.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '/' || c == '\\'))
            return "redacted";
        return value;
    }
}
