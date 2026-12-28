package com.shinianjava.writing.work.storage;

import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.storage.FileConversationRepository;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 文件模式「持久化」：写盘后新建实例重新加载，作品/会话/消息仍在（模拟重启）。 */
class FilePersistenceTest {

    @Test
    void workPersistsAcrossReload(@TempDir Path dir) {
        String path = dir.resolve("works.json").toString();
        var repo = new FileWorkRepository(path);
        Work work = repo.create("灵感A");

        var reloaded = new FileWorkRepository(path);
        assertNotNull(reloaded.get(work.id()), "重启后作品应仍在");
        assertEquals("灵感A", reloaded.get(work.id()).idea());
        assertEquals(1, reloaded.list().size());

        reloaded.delete(work.id());
        assertNull(new FileWorkRepository(path).get(work.id()), "软删除后重启仍不可见");
    }

    @Test
    void conversationPersistsAcrossReload(@TempDir Path dir) {
        var works = new WorkService(new InMemoryWorkRepository());
        Work work = works.create("w");
        String path = dir.resolve("conversations.json").toString();

        var repo = new FileConversationRepository(works, path);
        Conversation conversation = repo.create(work.id());
        repo.addUserMessage(work.id(), conversation.id(), "你好");

        var reloaded = new FileConversationRepository(works, path);
        assertEquals(1, reloaded.list(work.id()).size(), "重启后会话应仍在");
        assertEquals(1, reloaded.messages(work.id(), conversation.id()).size(), "重启后消息应仍在");
        assertEquals("你好", reloaded.messages(work.id(), conversation.id()).get(0).content());
    }
}
