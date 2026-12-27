package com.shinianjava.memory.semantic;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CachingEmbeddingClientTest {

    /** 计数用的假 embedding：按文本长度生成确定性向量。 */
    static final class CountingClient implements EmbeddingClient {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public double[] embed(String text) {
            calls.incrementAndGet();
            return new double[] {text.length(), 1.0};
        }
    }

    @Test
    void cachesByTextAndAvoidsRepeatCalls() {
        var delegate = new CountingClient();
        var client = new CachingEmbeddingClient(delegate);
        client.embed("相同文本");
        client.embed("相同文本");
        assertEquals(1, delegate.calls.get(), "相同文本应只调用一次底层 embedding");
        assertEquals(1, client.size());
        client.embed("另一段");
        assertEquals(2, delegate.calls.get());
    }

    @Test
    void returnsDefensiveCopies() {
        var client = new CachingEmbeddingClient(new CountingClient());
        double[] first = client.embed("abc");
        first[0] = 999; // 外部修改不应污染缓存
        assertArrayEquals(new double[] {3, 1.0}, client.embed("abc"));
    }

    @Test
    void blankTextRejected() {
        var client = new CachingEmbeddingClient(new CountingClient());
        assertThrows(IllegalArgumentException.class, () -> client.embed("  "));
    }

    @Test
    void delegatesSemantically() {
        var client = new CachingEmbeddingClient(new HashingEmbeddingClient(32));
        assertEquals(32, client.embed("江湖").length);
        assertTrue(client.size() == 1);
    }
}
