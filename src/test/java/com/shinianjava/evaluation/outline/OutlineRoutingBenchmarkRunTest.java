package com.shinianjava.evaluation.outline;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.evaluation.outline.benchmark.*;
import com.shinianjava.llm.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class OutlineRoutingBenchmarkRunTest {
    @TempDir Path temp;
    String json() throws IOException { return Files.readString(Path.of("evaluation/outline-routing-v2/dev.json")); }

    @Test void defaultPolicyRunWritesVersionedEvidenceWithoutCallingInterpreter() throws Exception {
        var report = new OutlineRoutingBenchmarkRun().run(json(), OutlineRoutingBenchmark.Source.POLICY_FIXTURE,
                input -> { fail("no model"); return null; }, null, 1, 0, .8, temp.resolve("policy"));
        assertEquals(59, report.actions().matched().numerator());
        var changed = report.rows().stream().filter(r -> r.actualAction() != r.expectedAction()).toList();
        assertEquals(List.of("D21b"), changed.stream().map(r -> r.caseId()).toList());
        assertEquals("RESPOND", changed.get(0).actualAction().name());
        assertTrue(Files.exists(temp.resolve("policy/manifest.json")));
        assertTrue(Files.exists(temp.resolve("policy/dataset.json")));
        assertFalse(Files.exists(temp.resolve("policy/INCOMPLETE")));
        assertEquals(json(), Files.readString(temp.resolve("policy/dataset.json")));
        String manifest = Files.readString(temp.resolve("policy/manifest.json"));
        assertTrue(manifest.contains(DeepSeekOutlineIntentInterpreter.promptHash()));
        assertTrue(manifest.contains(com.shinianjava.application.outline.routing.OutlineRoutingPolicy.VERSION));
        assertTrue(manifest.contains(OutlineRoutingBenchmarkRun.sha256(json())));
        assertThrows(FileAlreadyExistsException.class, () -> new OutlineRoutingBenchmarkRun().run(json(), OutlineRoutingBenchmark.Source.POLICY_FIXTURE,
                null, null, 1, 0, .8, temp.resolve("policy")));
    }

    @Test void blocksUnreviewedHoldoutAndInsufficientBudgetBeforeAnyAttemptOrDirectory() throws Exception {
        var engine = new OutlineRoutingBenchmarkRun(); AtomicInteger calls = new AtomicInteger();
        OutlineIntentInterpreter noCall = input -> { calls.incrementAndGet(); return null; };
        String holdout = Files.readString(Path.of("evaluation/outline-routing-v2/holdout.json"));
        assertThrows(IllegalArgumentException.class, () -> engine.run(holdout, OutlineRoutingBenchmark.Source.LIVE_MODEL, noCall, "fake", 1, 30, .8, temp.resolve("holdout")));
        assertThrows(IllegalArgumentException.class, () -> engine.run(json(), OutlineRoutingBenchmark.Source.LIVE_MODEL, noCall, "fake", 2, 60, .8, temp.resolve("budget")));
        assertEquals(0, calls.get());
        try (var list = Files.list(temp)) { assertEquals(0, list.count()); }
    }

    @Test void perAttemptEvidenceSurvivesFailuresAndNoAutomaticRetryOrWriteIsClaimed() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var client = new DeepSeekClient("fake-client", 1000) {
            @Override public String chat(String system, List<com.shinianjava.conversation.model.ChatMessage> messages) throws IOException {
                if (calls.incrementAndGet() == 1) throw new HttpTimeoutException("private-timeout");
                return "not-json";
            }
        };
        var report = new OutlineRoutingBenchmarkRun().run(json(), OutlineRoutingBenchmark.Source.LIVE_MODEL,
                new DeepSeekOutlineIntentInterpreter(client), "fake-client", 1, 60, .8, temp.resolve("fake-run"));
        assertEquals(60, calls.get()); assertEquals(60, report.attempts());
        assertEquals(1, report.errors().get("MODEL_TIMEOUT"));
        assertEquals(59, report.errors().get("MODEL_OUTPUT_INVALID"));
        assertFalse(report.commitExecuted()); assertNull(report.actualFalseAdoptions());
        var timeout = Files.readString(temp.resolve("fake-run/attempt-001.json"));
        assertFalse(timeout.contains("private-timeout")); assertTrue(timeout.contains("MODEL_TIMEOUT"));
        assertTrue(Files.readString(temp.resolve("fake-run/attempt-002.json")).contains("not-json"));
        assertEquals("COMPLETE", report.completeness());
    }

    @Test void stopsAfterInterruptionAndMarksPartialReport() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try {
            var report = new OutlineRoutingBenchmarkRun().run(json(), OutlineRoutingBenchmark.Source.LIVE_MODEL,
                    input -> { calls.incrementAndGet(); Thread.currentThread().interrupt(); throw new ModelCallException("stop", new InterruptedException()); },
                    "fake", 2, 120, .8, temp.resolve("interrupted"));
            assertEquals(1, calls.get()); assertEquals("PARTIAL_RUN", report.completeness());
            assertEquals(1, report.errors().get("MODEL_INTERRUPTED"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }

    @Test void optionsRejectTyposAndLiveModeNeedsExplicitPaidFlagBeforeKeyLookup() {
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingBenchmarkMain.parseOptions(new String[]{"--mod", "LIVE_MODEL"}));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingBenchmarkMain.parseOptions(new String[]{"--mode", "POLICY_FIXTURE", "--mode", "LIVE_MODEL"}));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingBenchmarkMain.parseOptions(new String[]{"--model"}));
        assertThrows(IllegalArgumentException.class, () -> OutlineRoutingBenchmarkMain.main(new String[]{"--mode", "LIVE_MODEL", "--dataset",
                "evaluation/outline-routing-v2/dev.json", "--output", temp.resolve("unapproved").toString()}));
        assertFalse(Files.exists(temp.resolve("unapproved")));
    }
}
