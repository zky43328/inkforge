package com.shinianjava.agent.routing.outline.classification;

/** 非法输出属于技术失败，不能伪装成作者表达模糊，也不保存原始模型输出到异常。 */
public final class OutlineModelOutputException extends RuntimeException {
    public OutlineModelOutputException() {
        super("意图理解输出未通过结构或来源检查，请重新尝试");
    }
}
