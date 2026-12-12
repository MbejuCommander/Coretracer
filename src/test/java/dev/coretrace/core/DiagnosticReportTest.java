package dev.coretrace.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticReportTest {
    @TempDir Path temp;

    @Test void onlyTerminalFailuresCreateReports() {
        assertFalse(DiagnosticReport.reportable(CaptureEngine.Outcome.DISCONNECTED, true, false));
        assertFalse(DiagnosticReport.reportable(CaptureEngine.Outcome.CANCELLED, false, false));
        assertFalse(DiagnosticReport.reportable(CaptureEngine.Outcome.TIMEOUT, true, false));
        assertTrue(DiagnosticReport.reportable(CaptureEngine.Outcome.TIMEOUT, true, true));
        assertTrue(DiagnosticReport.reportable(CaptureEngine.Outcome.MISMATCH, true, false));
        assertTrue(DiagnosticReport.reportable(CaptureEngine.Outcome.STORAGE_ERROR, false, false));
    }

    @Test void reportKeepsUsefulCodesAndPagesWithoutPrivateMessages() throws Exception {
        var error = new IllegalStateException("/co l u:SecretPlayer on secret.example:25565 C:\\Users\\private\\chat.txt");
        var incident = new DiagnosticReport.Incident("1.7.14+26.3", 1794412423000L,
                "capture", "smart.anchor_passed", 213, 741, 1, 5, 1, 4, 950, true,
                List.of("resume_started.page_214", "SecretPlayer said hello", "capture_finished.page_214"), error);
        Path first = DiagnosticReport.write(temp, incident);
        Path second = DiagnosticReport.write(temp, incident);
        assertNotEquals(first, second);
        String report = Files.readString(first);
        assertTrue(report.contains("Code: smart.anchor_passed"));
        assertTrue(report.contains("Saved pages: 213"));
        assertTrue(report.contains("Announced pages: 741"));
        assertTrue(report.contains("Recovery attempts: 1"));
        assertTrue(report.contains("resume_started.page_214"));
        assertTrue(report.contains("redacted"));
        assertFalse(report.contains("SecretPlayer"));
        assertFalse(report.contains("secret.example"));
        assertFalse(report.contains("chat.txt"));
        assertFalse(report.contains("/co l"));
    }
    @Test void reportReferencesTheFormerExportWithoutExposingAbsolutePaths() {
        var incident = new DiagnosticReport.Incident("1.7.16+26.3", 1794412423000L,
                "capture", "smart.search_exhausted", 482, 0, 1, 5, 1, 4, 736, true,
                List.of(), null, "exports/s1command");
        String report = DiagnosticReport.text(incident);
        assertTrue(report.contains("Source export: exports/s1command"));
        assertFalse(report.contains("C:\\Users"));
        assertTrue(DiagnosticReport.text(incident.withSourceExport("exports/../secrets"))
                .contains("Source export: redacted"));
    }
    @Test void retentionDeletesOnlyReportsAtLeastFourteenDaysOld() throws Exception {
        Path reports = Files.createDirectory(temp.resolve("reports"));
        Instant now = Instant.parse("2026-11-30T12:00:00Z");
        Path expired = DiagnosticReport.write(reports, new DiagnosticReport.Incident("1.7.16+26.3",
                now.minus(Duration.ofDays(14)).toEpochMilli(), "capture", "smart.search_exhausted",
                1, 2, 0, 0, 0, 0, 750, true, List.of(), null));
        Path recent = DiagnosticReport.write(reports, new DiagnosticReport.Incident("1.7.16+26.3",
                now.minus(Duration.ofDays(13)).toEpochMilli(), "capture", "smart.search_exhausted",
                1, 2, 0, 0, 0, 0, 750, true, List.of(), null));
        Path fake = reports.resolve("error-report-20261101-120000-000-aaaaaaaa.txt");
        Files.writeString(fake, "personal notes");
        Path other = reports.resolve("notes.txt"); Files.writeString(other, "keep");
        assertEquals(1, DiagnosticReport.prune(reports, now, 14));
        assertFalse(Files.exists(expired)); assertTrue(Files.exists(recent));
        assertTrue(Files.exists(fake)); assertTrue(Files.exists(other));
    }
    @Test void reportRetentionDefaultsAreSaved() throws Exception {
        var config = new Config();
        assertTrue(config.autoDeleteReports); assertEquals(14, config.reportRetentionDays);
        config.autoDeleteReports = false; config.reportRetentionDays = 30;
        Path path = temp.resolve("settings.json"); config.save(path);
        var loaded = Config.load(path);
        assertFalse(loaded.autoDeleteReports); assertEquals(30, loaded.reportRetentionDays);
    }
}
