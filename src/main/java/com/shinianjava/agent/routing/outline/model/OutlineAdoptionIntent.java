package com.shinianjava.agent.routing.outline.model;

/**
 * 作者对当前待审大纲表达的业务意图。
 */
public enum OutlineAdoptionIntent {
    /** 明确要求采用当前大纲。 */
    ADOPT,
    /** 明确要求修改当前大纲。 */
    REVISE,
    /** 语义不足以安全执行采用或修改。 */
    UNCLEAR
}
