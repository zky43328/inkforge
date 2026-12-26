package com.shinianjava.evaluation.outline.benchmark;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.runtime.routing.OutlineRoutingTrace.Selection;
import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static java.nio.file.StandardOpenOption.*;

/** 显式执行的顺序评测；无 Spring 上下文／正式数据服务、重试或稿件写入。 */
public final class OutlineRoutingBenchmarkRun {
    public record Output(String caseId, int repetition, String errorCode, OutlineUnderstanding understanding,
                         String rawOutput, boolean rawOutputCaptured, boolean rawOutputTruncated,
                         OutlineRoutingObservation.Metadata metadata, Map<String, Long> phaseNanos, long elapsedNanos) {}
    public record Manifest(String runVersion, Instant startedAt, String datasetSha256, String datasetVersion,
                           String labelPolicyVersion, String labelStatus, String split, String source,
                           String model, String promptVersion, String promptSha256, String schemaVersion,
                           String decoderVersion, String policyVersion, String catalogVersion, String contextVersion,
                           double minimumConfidence, int repetitions, int plannedAttempts, int maxCalls,
                           boolean automaticRetry, boolean commitExecuted) {}

    public OutlineRoutingBenchmarkReport run(String datasetJson, OutlineRoutingBenchmark.Source source,
            OutlineIntentInterpreter interpreter, String model, int repetitions, int maxCalls, double threshold, Path directory) throws IOException {
        var data = OutlineRoutingDataset.read(datasetJson);
        if (source == OutlineRoutingBenchmark.Source.RECORDED_OUTPUTS) throw new IllegalArgumentException("运行器不能冒充外部记录");
        if (source == OutlineRoutingBenchmark.Source.LIVE_MODEL && data.split() == OutlineRoutingDataset.Split.HOLDOUT) data.requireHumanReviewed();
        if (repetitions < 1 || repetitions > 3 || maxCalls < 0 || maxCalls > 180
                || source == OutlineRoutingBenchmark.Source.LIVE_MODEL && (interpreter == null || model == null || model.isBlank()
                || repetitions * data.cases().size() > maxCalls)
                || source == OutlineRoutingBenchmark.Source.POLICY_FIXTURE && repetitions != 1) throw new IllegalArgumentException("次数预算／模型／重复轮数无效");
        new OutlineRoutingPolicy(threshold); // 配置错误必须在创建目录、调用模型前失败。
        Path out = directory.toAbsolutePath().normalize();
        Files.createDirectories(out.getParent());
        Files.createDirectory(out); // 已存在直接失败；不覆盖任何历史结果。
        var manifest = new Manifest("outline-routing-run-i06-1", Instant.now(), sha256(datasetJson), data.datasetVersion(),
                data.labelPolicyVersion(), data.review().status().name(), data.split().name(), source.name(),
                source == OutlineRoutingBenchmark.Source.LIVE_MODEL ? model : null,
                DeepSeekOutlineIntentInterpreter.PROMPT_VERSION, DeepSeekOutlineIntentInterpreter.promptHash(), OutlineUnderstanding.SCHEMA_VERSION,
                DeepSeekOutlineIntentInterpreter.DECODER_VERSION, OutlineRoutingPolicy.VERSION,
                Selection.CATALOG_VERSION, Selection.CONTEXT_VERSION, threshold, repetitions,
                source == OutlineRoutingBenchmark.Source.LIVE_MODEL ? data.cases().size()*repetitions : 0, maxCalls, false, false);
        write(out.resolve("manifest.json"), manifest);
        Files.writeString(out.resolve("dataset.json"), datasetJson, StandardCharsets.UTF_8, CREATE_NEW);
        Files.writeString(out.resolve("INCOMPLETE"), "运行未结束；没有最终报告不得当完整结果。", StandardCharsets.UTF_8, CREATE_NEW);
        OutlineRoutingBenchmarkReport report;
        if (source == OutlineRoutingBenchmark.Source.POLICY_FIXTURE) {
            report = new OutlineRoutingBenchmark().policyFixtures(data, threshold);
        } else {
            var attempts = new ArrayList<OutlineRoutingBenchmark.Attempt>();
            int number = 0;
            for (int repetition = 1; repetition <= repetitions; repetition++) {
                for (var c : data.cases()) {
                    Capture capture = new Capture();
                    OutlineUnderstanding result = null;
                    String error = null;
                    long started = System.nanoTime();
                    try {
                        result = interpreter.interpret(c.input(), capture);
                        new OutlineUnderstandingValidator().validate(c.input(), result);
                    } catch (OutlineModelOutputException e) { error = "MODEL_OUTPUT_INVALID"; }
                    catch (ModelCallException e) { error = causedBy(e, HttpTimeoutException.class) ? "MODEL_TIMEOUT"
                            : causedBy(e, InterruptedException.class) ? "MODEL_INTERRUPTED" : "MODEL_CALL_FAILED"; }
                    catch (RuntimeException e) { error = "INTERPRETER_FAILED"; }
                    long elapsed = System.nanoTime() - started;
                    if (error != null) result = null;
                    var attempt = new OutlineRoutingBenchmark.Attempt(c.id(), repetition, result, error, elapsed);
                    attempts.add(attempt);
                    write(out.resolve(String.format(Locale.ROOT, "attempt-%03d.json", ++number)),
                            new Output(c.id(), repetition, error, result, capture.raw, capture.captured, capture.truncated,
                                    capture.metadata, Map.copyOf(capture.phases), elapsed));
                    // 文件保存失败立即中止，避免继续产生无证据的付费调用。
                    if (Thread.currentThread().isInterrupted()) break;
                }
                if (Thread.currentThread().isInterrupted()) break;
            }
            report = new OutlineRoutingBenchmark().evaluate(data, source, attempts, threshold);
        }
        write(out.resolve("report.json"), report);
        Files.delete(out.resolve("INCOMPLETE"));
        return report;
    }
    public static String sha256(String text) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static void write(Path path, Object value) throws IOException {
        Files.writeString(path, JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValueAsString(value), StandardCharsets.UTF_8, CREATE_NEW);
    }
    private static boolean causedBy(Throwable e, Class<? extends Throwable> type) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (e != null && seen.add(e)) { if (type.isInstance(e)) return true; e = e.getCause(); }
        return false;
    }
    private static final class Capture implements OutlineRoutingObservation {
        String raw; boolean captured, truncated; Metadata metadata;
        final Map<String, Long> phases = new LinkedHashMap<>();
        @Override public void metadata(Metadata value) { metadata = value; }
        @Override public void rawOutput(String value) {
            captured = true; truncated = value != null && value.length() > 32769;
            raw = truncated ? value.substring(0, 32769) : value;
        }
        @Override public <T> T measure(String phase, java.util.function.Supplier<T> action) {
            long start = System.nanoTime();
            try { return action.get(); } finally { phases.merge(phase, System.nanoTime()-start, Long::sum); }
        }
    }
}
