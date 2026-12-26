package com.shinianjava.agent.routing.outline.model;

import java.util.List;
import java.util.Objects;

/** V2 理解建议。结构正确、证据匹配，仍不等于理解正确或允许写入。 */
public record OutlineUnderstanding(
        String schemaVersion, Status status, List<Intent> intents, Relation relation,
        String revisionRequest, Ambiguity ambiguityCode, double confidence) {

    public static final String SCHEMA_VERSION = "outline-routing-v2";

    public enum Status { UNDERSTOOD, AMBIGUOUS, OUT_OF_SCOPE }
    public enum Type {
        ACCEPT_OUTLINE, REQUEST_OUTLINE_REVISION, ASK_ABOUT_OUTLINE, DEFER_OR_REJECT, UNKNOWN
    }
    public enum Relation { SINGLE, SEQUENTIAL, CONDITIONAL, UNRESOLVED }
    public enum Ambiguity {
        MISSING_CONTEXT, CONFLICTING_INTENTS, CONDITION_UNMET, MULTIPLE_TARGETS, UNSPECIFIED, OUT_OF_SCOPE
    }

    public record Evidence(String messageRef, String quote) {
        public Evidence {
            requireText(messageRef, 64, "messageRef");
            requireText(quote, 2000, "quote");
        }
    }

    public record Intent(Type type, String targetRef, List<Evidence> evidence) {
        public Intent {
            Objects.requireNonNull(type, "type");
            if (targetRef != null) requireText(targetRef, 64, "targetRef");
            if (type != Type.UNKNOWN && targetRef == null) {
                throw new IllegalArgumentException("具体意图必须提供目标");
            }
            evidence = List.copyOf(evidence);
            if (evidence.isEmpty() || evidence.size() > 3) {
                throw new IllegalArgumentException("每项意图需要 1 至 3 条证据");
            }
        }
    }

    public OutlineUnderstanding {
        if (!SCHEMA_VERSION.equals(schemaVersion)) throw new IllegalArgumentException("schemaVersion");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(relation, "relation");
        intents = List.copyOf(intents);
        if (intents.isEmpty() || intents.size() > 5) throw new IllegalArgumentException("intents 数量");
        if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1) {
            throw new IllegalArgumentException("confidence 范围");
        }
        if (relation == Relation.SINGLE && intents.size() != 1) {
            throw new IllegalArgumentException("SINGLE 只能包含一个意图");
        }
        if (status == Status.UNDERSTOOD && (ambiguityCode != null || relation == Relation.UNRESOLVED)) {
            throw new IllegalArgumentException("已理解的结果不能同时声明未解决的歧义");
        }
        if (status != Status.UNDERSTOOD && ambiguityCode == null) {
            throw new IllegalArgumentException("歧义或范围外结果需要原因");
        }
        if (status == Status.UNDERSTOOD && intents.stream().anyMatch(i -> i.type() == Type.UNKNOWN)) {
            throw new IllegalArgumentException("UNKNOWN 不能作为已经理解的结果");
        }
        if (status == Status.OUT_OF_SCOPE && (ambiguityCode != Ambiguity.OUT_OF_SCOPE
                || intents.size() != 1 || intents.get(0).type() != Type.UNKNOWN
                || relation != Relation.SINGLE)) {
            throw new IllegalArgumentException("范围外结果必须是单项 UNKNOWN");
        }
        boolean revises = intents.stream().anyMatch(i -> i.type() == Type.REQUEST_OUTLINE_REVISION);
        if (revises) {
            // 能识别修订意图，并不意味着已有可执行的修改要求；未澄清时不得补造要求。
            if (status != Status.AMBIGUOUS || revisionRequest != null) {
                requireText(revisionRequest, 4000, "revisionRequest");
            }
        }
        else if (revisionRequest != null) throw new IllegalArgumentException("没有修订意图时 revisionRequest 必须为 null");
    }

    /** 供旧客户端展示；仅 SINGLE 的明确采用／修订可投影，不能将复合关系压成一个写入标签。 */
    public OutlineIntentClassification legacyView() {
        OutlineAdoptionIntent type = OutlineAdoptionIntent.UNCLEAR;
        if (status == Status.UNDERSTOOD && relation == Relation.SINGLE) {
            type = switch (intents.get(0).type()) {
                case ACCEPT_OUTLINE -> OutlineAdoptionIntent.ADOPT;
                case REQUEST_OUTLINE_REVISION -> OutlineAdoptionIntent.REVISE;
                default -> OutlineAdoptionIntent.UNCLEAR;
            };
        }
        return new OutlineIntentClassification(type, confidence,
                intents.get(0).evidence().get(0).quote(), revisionRequest);
    }

    private static void requireText(String value, int maximum, String field) {
        if (value == null || value.isBlank() || value.length() > maximum) {
            throw new IllegalArgumentException(field + " 为空或超长");
        }
    }
}
