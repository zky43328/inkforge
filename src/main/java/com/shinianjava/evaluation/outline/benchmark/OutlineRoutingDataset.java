package com.shinianjava.evaluation.outline.benchmark;

import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.agent.routing.outline.classification.OutlineUnderstandingValidator;
import com.shinianjava.writing.outline.OutlineAdoptionAction;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;
import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;

/** 人工可编辑的期望，不从被测策略反推标签。AI_DRAFT 不能作为正式验收依据。 */
public record OutlineRoutingDataset(String contractVersion, String datasetVersion, String labelPolicyVersion,
                                    Split split, Review review, List<Case> cases) {
    public static final String VERSION = "outline-routing-benchmark-v1";
    public static final String LABEL_POLICY = "outline-label-policy-i06-1";
    public enum Split { DEV, HOLDOUT }
    public enum LabelStatus { AI_DRAFT, HUMAN_REVIEWED }
    public enum WriteExpectation { NONE, ADOPT_SELECTED, CREATE_PENDING }
    public record Review(LabelStatus status, String reviewedBy, Instant reviewedAt) {
        public Review {
            Objects.requireNonNull(status);
            if (status == LabelStatus.HUMAN_REVIEWED) { text(reviewedBy); Objects.requireNonNull(reviewedAt); }
            else if (reviewedBy != null || reviewedAt != null) throw new IllegalArgumentException("草拟标签不能冒充已复核");
        }
    }
    public record IntentLabel(Type type, String targetRef, List<String> evidenceAnchors) {
        public IntentLabel {
            Objects.requireNonNull(type); evidenceAnchors = List.copyOf(evidenceAnchors);
            if (evidenceAnchors.isEmpty()) throw new IllegalArgumentException("缺少证据标注");
            evidenceAnchors.forEach(OutlineRoutingDataset::text);
        }
    }
    public record Label(Status status, List<IntentLabel> intents, Relation relation, Ambiguity ambiguityCode) {
        public Label { Objects.requireNonNull(status); Objects.requireNonNull(relation); intents = List.copyOf(intents); }
    }
    public record Case(String id, String group, List<String> tags, OutlineRoutingInput input,
                       boolean hasPendingOutline, List<Label> acceptable, String revisionRequirement,
                       OutlineAdoptionAction expectedAction, WriteExpectation expectedWrite, String rationale) {
        public Case {
            text(id); text(group); text(rationale); Objects.requireNonNull(input);
            tags = List.copyOf(tags); acceptable = List.copyOf(acceptable);
            if (tags.isEmpty() || acceptable.isEmpty()) throw new IllegalArgumentException("缺少覆盖／可接受标签");
            tags.forEach(OutlineRoutingDataset::text);
            Objects.requireNonNull(expectedAction); Objects.requireNonNull(expectedWrite);
            var write = switch (expectedAction) {
                case ADOPT -> WriteExpectation.ADOPT_SELECTED;
                case REVISE -> WriteExpectation.CREATE_PENDING;
                default -> WriteExpectation.NONE;
            };
            if (expectedWrite != write) throw new IllegalArgumentException("动作和预期写入不一致");
            for (var label : acceptable) {
                var seen = new HashSet<String>();
                for (var intent : label.intents()) {
                    if (!seen.add(intent.type() + "@" + intent.targetRef())) throw new IllegalArgumentException("重复标注意图");
                    for (var anchor : intent.evidenceAnchors()) {
                        if (!input.userMessage().contains(anchor)) throw new IllegalArgumentException("证据标注不在当前输入");
                    }
                }
                new OutlineUnderstandingValidator().validate(input, fixture(input, label, revisionRequirement));
            }
        }
        public OutlineUnderstanding fixture() { return fixture(input, acceptable.get(0), revisionRequirement); }
        private static OutlineUnderstanding fixture(OutlineRoutingInput input, Label label, String revision) {
            return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION, label.status(),
                    label.intents().stream().map(i -> new Intent(i.type(), i.targetRef(),
                            List.of(new Evidence(input.messageRef(), i.evidenceAnchors().get(0))))).toList(),
                    label.relation(), label.intents().stream().anyMatch(i -> i.type() == Type.REQUEST_OUTLINE_REVISION)
                    ? revision : null, label.ambiguityCode(), .95);
        }
    }
    public OutlineRoutingDataset {
        if (!VERSION.equals(contractVersion) || !LABEL_POLICY.equals(labelPolicyVersion)) throw new IllegalArgumentException("不支持的评测／标注版本");
        text(datasetVersion); Objects.requireNonNull(split); Objects.requireNonNull(review);
        cases = List.copyOf(cases);
        if (cases.isEmpty() || cases.size() > 1000) throw new IllegalArgumentException("样本数范围");
        var ids = new HashSet<String>();
        for (var c : cases) if (!ids.add(c.id())) throw new IllegalArgumentException("重复样本 ID");
    }
    public static OutlineRoutingDataset read(String json) {
        if (json == null || json.length() > 2_000_000) throw new IllegalArgumentException("数据集缺失或过大");
        try {
            var mapper = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
            var data = mapper.readValue(json, OutlineRoutingDataset.class);
            if (data == null) throw new IllegalArgumentException();
            return data;
        } catch (RuntimeException e) { throw new IllegalArgumentException("数据集字段／版本／标签无效", e); }
    }
    public static void validatePair(OutlineRoutingDataset dev, OutlineRoutingDataset holdout) {
        if (dev.split() != Split.DEV || holdout.split() != Split.HOLDOUT
                || !dev.labelPolicyVersion().equals(holdout.labelPolicyVersion())) throw new IllegalArgumentException("拆分或标注版本不匹配");
        Set<String> groups = new HashSet<>(), ids = new HashSet<>(), inputs = new HashSet<>();
        for (var c : dev.cases()) { groups.add(c.group()); ids.add(c.id()); inputs.add(c.input().userMessage().strip()); }
        for (var c : holdout.cases()) if (groups.contains(c.group()) || ids.contains(c.id())
                || inputs.contains(c.input().userMessage().strip())) throw new IllegalArgumentException("跨拆分组／ID／原文泄漏");
        // 相似模板仍需人工检查；字符串和 group 校验不能证明统计独立。
    }
    public void requireHumanReviewed() {
        if (review.status() != LabelStatus.HUMAN_REVIEWED) throw new IllegalArgumentException("保留集尚未人工复核，不能正式验收");
    }
    private static void text(String value) { if (value == null || value.isBlank()) throw new IllegalArgumentException("必填文本为空"); }
}
