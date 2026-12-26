package com.shinianjava.agent.routing.outline.classification;

import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;

/**
 * 大纲采用意图的分类契约。
 *
 * <p>规则实现和模型实现都使用这个契约；分类器只给出判断，不拥有保存正式大纲的权限。</p>
 */
public interface OutlineIntentClassifier {

    OutlineIntentClassification classify(String currentOutline, String userMessage);
}
