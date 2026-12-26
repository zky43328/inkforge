package com.shinianjava.evaluation.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.classification.*;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.writing.outline.*;
import com.shinianjava.runtime.routing.OutlineRoutingTrace.Selection;

import java.util.Objects;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** 纯解析／策略回放：无模型客户端、业务服务或文件写入依赖。 */
public final class OutlineRoutingReplay {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public static OutlineRoutingReplaySample readSample(String json) {
        if (json == null || json.length() > 2_000_000) throw new IllegalArgumentException("回放样本过大或缺失");
        try {
            var sample = MAPPER.readValue(json, OutlineRoutingReplaySample.class);
            if (sample == null) throw new IllegalArgumentException();
            return sample;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("回放样本格式或字段无效");
        }
    }
    public record Result(String status, String mode, OutlineUnderstanding understanding,
                         OutlineAdoptionDecision decision, Boolean matchesRecorded,
                         String errorCode, boolean executionReplayed) {}

    public Result replay(OutlineRoutingReplaySample sample) {
        if (sample == null || !OutlineRoutingReplaySample.VERSION.equals(sample.sampleVersion())
                || !OutlineRoutingPolicy.supportsVersion(sample.policyVersion())
                || sample.minimumConfidence() == null || !Double.isFinite(sample.minimumConfidence())
                || sample.minimumConfidence() < 0 || sample.minimumConfidence() > 1 || sample.input() == null
                || !Objects.equals(sample.selection(), Selection.from(sample.input()))) {
            throw new IllegalArgumentException("不支持的回放版本或缺失路由依据");
        }
        if (sample.rawOutputTruncated()) return unavailable("OUTPUT_TRUNCATED");
        String mode = sample.rawOutputCaptured() ? "RAW_PARSE_AND_POLICY" : "UNDERSTANDING_AND_POLICY";
        OutlineUnderstanding understanding;
        try {
            if (sample.rawOutputCaptured()) {
                if (sample.metadata() == null) {
                    throw new IllegalArgumentException("没有匹配的原始输出解析版本");
                }
                understanding = DeepSeekOutlineIntentInterpreter.parseRecorded(
                        sample.input(), sample.rawOutput(), sample.metadata().adapterVersion());
            } else {
                understanding = sample.recordedUnderstanding();
                if (understanding == null) return unavailable("NO_MODEL_OUTPUT");
                new OutlineUnderstandingValidator().validate(sample.input(), understanding);
            }
        } catch (OutlineModelOutputException e) {
            return new Result("OUTPUT_INVALID", mode, null, null,
                    "MODEL_OUTPUT_INVALID".equals(sample.recordedFailureCode()), "MODEL_OUTPUT_INVALID", false);
        }
        var decision = new OutlineRoutingPolicy(sample.minimumConfidence(), sample.policyVersion())
                .decide(sample.input(), understanding, sample.hasPendingOutline());
        return new Result("REPLAYED", mode, understanding, decision,
                Objects.equals(understanding, sample.recordedUnderstanding()) && Objects.equals(decision, sample.recordedDecision()), null, false);
    }
    private Result unavailable(String reason) { return new Result("NOT_REPLAYABLE", "NONE", null, null, null, reason, false); }
}
