package dev.coretrace.core;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class RecoverySearchTest {
    @TempDir Path temp;
    private static MessageData event(int n) {
        String stamp = LocalDateTime.of(2026, 11, 13, 12, 0).minusSeconds(n)
                .format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"));
        return new MessageData("2/h ago - jose: item " + n, List.of(stamp + " UTC"), List.of(), 1000);
    }
    private static CaptureEngine engine(RecoveryTest.Sink sink, int count) {
        var saved = new ArrayList<CaptureEngine.Page>();
        for (int i = 0; i < count; i++) saved.add(new CaptureEngine.Page(i + 1, true,
                List.of(event(i * 3), event(i * 3 + 1), event(i * 3 + 2))));
        var c = new Config(); c.delayMs = 750;
        return CaptureEngine.resume(LookupCommand.parse("co l a:command t:7d").orElseThrow(), c.settings(), sink,
                "server", 0, 0, count + 1, 24, saved);
    }
    private static void page(CaptureEngine e, int p, long now, int... items) {
        e.tick(now);
        e.accept(MessageData.plain(CaptureEngineTest.HEADER, now), now);
        for (int n : items) e.accept(event(n), now);
        e.accept(MessageData.plain("Page " + p + "/24", now), now);
    }
    @Test void defaultSearchPassesFourteenPagesAndJoinsAcrossPageBoundary() {
        var sink = new RecoveryTest.Sink(); var e = engine(sink, 3);
        page(e, 1, 0, 0, 1, 2);
        for (int p = 2; p < 18; p++) { page(e, p, p * 1000L, 3); assertTrue(e.active()); }
        page(e, 18, 18000, 4, 5, 6);
        page(e, 19, 19000, 7, 8, 9);
        assertFalse(e.recovering()); assertEquals(4, e.completedPages());
        e.endKey(CaptureEngine.Outcome.CANCELLED, "reason.cancelled", 20000);
        assertEquals(10, Report.rows(sink.result).size());
        assertEquals(1, Report.rows(sink.result).stream().filter(r -> r.entry().content().equals("item 8")).count());
    }
    @Test void editedLimitStopsWithSpecificReasonAndPreservesSavedRows() {
        var sink = new RecoveryTest.Sink(); var e = engine(sink, 3); e.configureRecoverySearchPages(14);
        page(e, 1, 0, 0, 1, 2);
        for (int p = 2; p <= 15; p++) page(e, p, p * 1000L, 3);
        assertEquals("smart.search_exhausted", e.diagnosticCode());
        assertEquals(9, Report.rows(sink.result).size());
        assertTrue(e.recoveryDiagnostics().contains("recovery_search_pages.14"));
    }
    @Test void olderProbeSearchesBackwardsAndKeepsCrossPageOverlap() {
        var sink = new RecoveryTest.Sink(); var e = engine(sink, 20);
        page(e, 1, 0, 0, 1, 2);
        page(e, 19, 1000, 90, 91, 92);
        e.tick(1750); assertEquals("co l 18", sink.sent.getLast());
        page(e, 18, 2000, 80, 81, 82);
        page(e, 17, 3000, 60, 61, 62);
        page(e, 16, 4000, 57, 58, 59);
        page(e, 15, 5000, 54, 55, 56);
        assertFalse(e.recovering()); assertEquals(21, e.completedPages());
        e.endKey(CaptureEngine.Outcome.CANCELLED, "reason.cancelled", 6000);
        assertEquals(63, Report.rows(sink.result).size());
    }
    @Test void sameTimestampWithDifferentContentNeverConfirmsAnAnchor() {
        var sink = new RecoveryTest.Sink(); var e = engine(sink, 3); e.configureRecoverySearchPages(1);
        page(e, 1, 0, 0, 1, 2);
        e.tick(1000); e.accept(MessageData.plain(CaptureEngineTest.HEADER, 1000), 1000);
        for (int n = 4; n <= 8; n++) e.accept(new MessageData("2/h ago - mathias: changed", event(n).hovers(), List.of(), 1000), 1000);
        e.accept(MessageData.plain("Page 2/24", 1000), 1000);
        assertEquals("smart.search_exhausted", e.diagnosticCode());
        assertEquals(9, Report.rows(sink.result).size());
    }
    @Test void defaultsPersistAndTaskCopiesKeepTheSearchLimit() throws Exception {
        var c = new Config(); assertEquals(100, c.recoverySearchPages);
        c.recoverySearchPages = 250; c.save(temp.resolve("settings.json"));
        assertEquals(250, Config.load(temp.resolve("settings.json")).recoverySearchPages);
        assertEquals(250, new TaskDefinition().effective(c).recoverySearchPages);
        c.recoverySearchPages = -1; c.normalize(); assertEquals(100, c.recoverySearchPages);
    }
    @Test void diagnosticsExplainSearchWithoutIncludingRecordContent() {
        var sink = new RecoveryTest.Sink(); var e = engine(sink, 3); e.configureRecoverySearchPages(1);
        page(e, 1, 0, 0, 1, 2); page(e, 2, 1000, 3);
        var report = DiagnosticReport.text(new DiagnosticReport.Incident("test", 0, "capture", e.diagnosticCode(),
                3, 0, 1, 5, 0, 0, 750, true, e.recoveryDiagnostics(), null));
        assertTrue(report.contains("recovery_search_limit.1"));
        assertTrue(report.contains("recovery_received_page.2"));
        assertTrue(report.contains("recovery_stage.TAIL"));
        assertFalse(report.contains("jose")); assertFalse(report.contains("item 3"));
    }
}
