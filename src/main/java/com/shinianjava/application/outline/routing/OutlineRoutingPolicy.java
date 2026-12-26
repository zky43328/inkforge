package com.shinianjava.application.outline.routing;

import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;

import com.shinianjava.agent.routing.outline.classification.OutlineUnderstandingValidator;
import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding;

import static com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.*;

/** V2 业务决定。仅检查理解建议，不执行模型请求、自动续写或稿件保存。 */
public final class OutlineRoutingPolicy {
    public static final String VERSION = "outline-policy-i06-3";
    private static final String LEGACY_VERSION = "outline-policy-i04-1";
    private static final String MULTIPLE_TARGETS_VERSION = "outline-policy-i06-2";
    private final double minimumConfidence;
    private final String version;

    public double minimumConfidence() { return minimumConfidence; }

    public OutlineRoutingPolicy(double minimumConfidence) {
        this(minimumConfidence, VERSION);
    }

    /** 指定历史规则仅用于回放，不让当前追问文案改写旧记录。 */
    public OutlineRoutingPolicy(double minimumConfidence, String version) {
        if (!supportsVersion(version)) throw new IllegalArgumentException("不支持的路由策略版本");
        if (!Double.isFinite(minimumConfidence) || minimumConfidence < 0 || minimumConfidence > 1) {
            throw new IllegalArgumentException("最低置信度范围");
        }
        this.minimumConfidence = minimumConfidence;
        this.version = version;
    }

    public static boolean supportsVersion(String version) {
        return VERSION.equals(version) || LEGACY_VERSION.equals(version) || MULTIPLE_TARGETS_VERSION.equals(version);
    }

    public OutlineAdoptionDecision decide(OutlineRoutingInput input, OutlineUnderstanding result,
                                          boolean hasPendingOutline) {
        new OutlineUnderstandingValidator().validate(input, result);
        if (result.status() != Status.UNDERSTOOD) {
            return clarify(result.ambiguityCode().name(), switch (result.ambiguityCode()) {
                case MISSING_CONTEXT -> input.clarification() == null
                        ? "你希望确认哪件事？目前没有可关联的有效澄清问题，请补充具体要求。"
                        : "这条回答还不能确定你的选择，请说明原问题中希望执行的具体选项。";
                case CONFLICTING_INTENTS -> "你希望先修改后审阅，还是采用正在看的版本？确认前我会保留现有稿件。";
                case CONDITION_UNMET -> "修改后的大纲仍需你审阅，不能提前约定自动采用。是否先生成待审修订稿？";
                case MULTIPLE_TARGETS -> multipleTargetsQuestion(input);
                case OUT_OF_SCOPE -> "当前正在审阅大纲。你希望先完成审阅，还是切换到其他创作任务？";
                case UNSPECIFIED -> VERSION.equals(version)
                        && result.intents().stream().anyMatch(i -> i.type() == Type.DEFER_OR_REJECT)
                        ? "你已说明不采用，当前稿件会保留。" + authorRequest(input)
                            + "请明确是否还需要讨论或修改，以及具体内容；确认前不会修改稿件。"
                        : "这条反馈还有不明确的地方，请说明希望讨论、修改还是采用哪一版。";
            });
        }
        if (result.confidence() < minimumConfidence) {
            return clarify("LOW_CONFIDENCE", "我还不能可靠理解这条反馈，请补充要讨论、修改或采用的具体内容。");
        }
        // 已理解的讨论可先进行；条件中的未来采用仍不获得执行许可。
        if (VERSION.equals(version) && result.relation() == Relation.CONDITIONAL
                && result.intents().size() == 2
                && result.intents().stream().anyMatch(i -> i.type() == Type.ASK_ABOUT_OUTLINE)
                && result.intents().stream().anyMatch(i -> i.type() == Type.ACCEPT_OUTLINE)) {
            if (result.intents().stream().anyMatch(i -> !input.targetRef().equals(i.targetRef()))) {
                return clarify("TARGET_MISMATCH", "反馈指向的版本与正在审阅的版本不同，请重新查看并确认目标。");
            }
            return new OutlineAdoptionDecision(OutlineAdoptionAction.RESPOND,
                    "先解释正在查看的大纲，稿件保持不变；采用仍需作者之后明确确认",
                    "DISCUSS_BEFORE_CONDITIONAL_ADOPTION");
        }
        if (result.relation() != Relation.SINGLE) {
            return switch (result.relation()) {
                case SEQUENTIAL -> clarify("SEQUENTIAL_REQUEST", "是否先生成待审修订稿，再由你审阅？确认前不会修改或采用稿件。");
                case CONDITIONAL -> clarify("CONDITIONAL_REQUEST", "条件满足后的修订稿仍需你审阅。是否先进行修订？不会自动采用未来版本。");
                default -> clarify("UNRESOLVED_RELATION", "请先明确这几个要求之间的顺序和关系。");
            };
        }
        Intent intent = result.intents().get(0);
        if (intent.targetRef() == null || !intent.targetRef().equals(input.targetRef())) {
            return clarify("TARGET_MISMATCH", "反馈指向的版本与正在审阅的版本不同，请重新查看并确认目标。");
        }
        return switch (intent.type()) {
            case ACCEPT_OUTLINE -> hasPendingOutline
                    ? new OutlineAdoptionDecision(OutlineAdoptionAction.ADOPT, "采用正在查看的待审大纲", "EXPLICIT_ADOPTION")
                    : clarify("NO_PENDING_OUTLINE", "当前没有可采用的待审大纲，请先生成或修改大纲。");
            case REQUEST_OUTLINE_REVISION -> new OutlineAdoptionDecision(
                    OutlineAdoptionAction.REVISE, "根据修改要求创建待审稿，保留当前正式大纲", "EXPLICIT_REVISION");
            case ASK_ABOUT_OUTLINE -> new OutlineAdoptionDecision(
                    OutlineAdoptionAction.RESPOND, "这是一条大纲讨论请求，应先解释相关内容，稿件保持不变", "DISCUSS_OUTLINE");
            case DEFER_OR_REJECT -> new OutlineAdoptionDecision(
                    OutlineAdoptionAction.NO_CHANGE, "暂缓本次采用，保留现有稿件和待审版本", "DEFERRED");
            case UNKNOWN -> clarify("UNKNOWN_INTENT", "请补充具体的创作要求。");
        };
    }

    private String multipleTargetsQuestion(OutlineRoutingInput input) {
        if (LEGACY_VERSION.equals(version)) {
            return "你提到了多个版本。希望只修改正在看的版本，还是先比较它们？";
        }
        return "你对多个版本提出了要求。" + authorRequest(input)
                + "请明确本次的处理目标与方式；确认前不会修改稿件。";
    }

    private String authorRequest(OutlineRoutingInput input) {
        String original = input.clarification() == null
                ? input.userMessage() : input.clarification().originalUserMessage();
        String supplement = original.equals(input.userMessage())
                ? "" : "本次补充：“" + input.userMessage() + "”。";
        return "原始要求：“" + original + "”。" + supplement;
    }

    private OutlineAdoptionDecision clarify(String reason, String message) {
        return new OutlineAdoptionDecision(OutlineAdoptionAction.ASK_CONFIRMATION, message, reason);
    }
}
