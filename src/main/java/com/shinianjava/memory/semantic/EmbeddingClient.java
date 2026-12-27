package com.shinianjava.memory.semantic;

/** 文本向量化端口。实现可接 DashScope 等 embedding 接口；测试用确定性假实现。 */
public interface EmbeddingClient {
    double[] embed(String text);
}
