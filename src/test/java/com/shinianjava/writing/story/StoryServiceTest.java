package com.shinianjava.writing.story;

import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.story.storage.FileStoryStore;
import com.shinianjava.writing.story.storage.StoryStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StoryServiceTest {
    @TempDir // 由 JUnit 提供临时目录，测试里的作品文件会写到这里
    Path tempDir;

    private static class FailingStoryStore implements StoryStore {
        @Override
        public StoryDate load()  {
            return new StoryDate(new HashMap<>(),new HashMap<>());
        }

        @Override
        public void save(StoryDate data) throws IOException {
            throw new IOException("测试: 故意让保存失败");
        }
    }

    private static class FailingUpdateStoryStore implements StoryStore {

        @Override
        public StoryDate load() {
            // 1. 准备一篇已有作品
            Story story = new Story(
                    "story-1", "原标题", "原正文"
            );

            Map<String, Story> stories = new HashMap<>();
            stories.put(story.id(), story);

            // 2. 准备这篇作品的第一版历史
            StoryVersion firstVersion = new StoryVersion(
                    1, "原标题", "原正文"
            );

            List<StoryVersion> history = new ArrayList<>();
            history.add(firstVersion);

            Map<String, List<StoryVersion>> versions = new HashMap<>();
            versions.put(story.id(), history);

            // 3. 把作品和版本一起返回
            return new StoryDate(stories, versions);
        }

        @Override
        public void save(StoryDate data) throws IOException {
            throw new IOException("测试：故意让更新保存失败");
        }
    }

    @Test
    void createShouldRollbackWhenStoreFails() throws IOException {
        StoryStore store = new FailingStoryStore();
        StoryService service = new StoryService(store);

        // 检查保存失败有没有向外报告
        assertThrows(IOException.class, () -> {
            service.create("测试作品", "测试正文");
        });

        // 检查失败后,内存里有没有残留刚创建的作品
        assertTrue(service.getStories().isEmpty());

    }

    @Test
    void updateShouldRollbackWhenStoreFails() throws IOException {

        // 准备:加载已有作品和第一版历史
        StoryService service = new StoryService(
                new FailingUpdateStoryStore()
        );

        Story original = service.getById("story-1");

        // 执行: 更新时保存失败,应向外抛出异常
        assertThrows(IOException.class, () -> {;
            service.update(
                    original.id(),
                    "更新标题",
                    "更新正文"
            );
        });

        // 检查: 当前作品恢复为原稿
        assertEquals(original, service.getById("story-1"));

        // 检查: 历史仍然只有第一版,内容没有改变
        assertEquals(1,service.getVersions("story-1").size());
        assertEquals(
                new StoryVersion(1, "原标题", "原正文"),
                service.getVersion("story-1",1));

        // 检查:没有留下更新失败的第二版
        assertNull(service.getVersion("story-1", 2));

    }

    @Test
    void restoreShouldAppendVersionAndSurviveReload() throws Exception {
        Path file = tempDir.resolve("stories.json");
        StoryService service = new StoryService(
                new FileStoryStore(file.toString())
        );

        // 准备：创建第一版，再修改为第二版
        Story created = service.create("测试作品", "第一版正文");
        String id = created.id();
        service.update(id, "测试作品", "第二版正文");

        // 执行：恢复第一版
        Story restored = service.restore(id, 1);

        // 检查：当前稿恢复了，但第二版仍在
        assertEquals(id, restored.id());
        assertEquals("第一版正文", restored.content());
        assertEquals(3, service.getVersions(id).size());
        assertEquals("第二版正文", service.getVersion(id, 2).content());
        assertEquals("第一版正文", service.getVersion(id, 3).content());

        // 重新创建服务，验证文件中的数据能恢复
        StoryService reloaded = new StoryService(
                new FileStoryStore(file.toString())
        );

        assertEquals("第一版正文", reloaded.getById(id).content());
        assertEquals(3, reloaded.getVersions(id).size());
        assertEquals("第二版正文", reloaded.getVersion(id, 2).content());
    }

    @Test //恢复不存在的版本时，不能改变当前稿，也不能新增版本。
    void missingVersionShouldNotChangeStory() throws Exception {
        Path file = tempDir.resolve("stories.json");
        StoryService service = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story created = service.create("测试作品", "原来的正文");
        String id = created.id();

        // 尝试恢复不存在的版本
        Story result = service.restore(id, 99);

        assertNull(result);
        assertEquals("原来的正文", service.getById(id).content());
        assertEquals(1, service.getVersions(id).size());

        // 检查磁盘中的数据也保持原样
        StoryService reloaded = new StoryService(
                new FileStoryStore(file.toString())
        );

        assertEquals("原来的正文", reloaded.getById(id).content());
        assertEquals(1, reloaded.getVersions(id).size());
    }

    @Test
    void failedSaveShouldNotKeepNewStory() throws Exception {
        Path blocked = tempDir.resolve("blocked");
        Path file = blocked.resolve("stories.json");

        StoryService service = new StoryService(
                new FileStoryStore(file.toString())
        );

        // 本应是目录的位置，故意放一个普通文件
        Files.writeString(blocked, "这是文件，不能作为目录");

        assertThrows(IOException.class, () -> {
            service.create("测试作品", "测试正文");
        });

        // 保存失败后，内存里也不应该留下作品
        assertEquals(0, service.getStories().size());
    }

    @Test
    void failedUpdateShouldKeepCurrentStoryAndVersions() throws Exception {
        Path file = tempDir.resolve("stories.json");
        StoryService service = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story created = service.create("原标题", "原正文");
        String id = created.id();

        // 移走临时数据文件，在原位置创建目录，阻止后续写入
        Files.move(file, tempDir.resolve("backup.json"));
        Files.createDirectory(file);

        assertThrows(IOException.class, () -> {
            service.update(id, "新标题", "新正文");
        });

        // 保存失败，应保留原作品和原版本
        assertEquals(created, service.getById(id));
        assertEquals(1, service.getVersions(id).size());
        assertEquals("原正文", service.getVersion(id, 1).content());
    }

    @Test
    void outdatedVersionShouldNotOverwriteStory() throws IOException {
        Path file = tempDir.resolve("stories.json");

        StoryService service = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story original = service.create("原标题", "第一版正文");

        // 模拟候选生成之后，作者又保存了第二版
        Story latest = service.update(
                original.id(), "新标题", "第二版正文"
        );

        // 旧候选仍然基于第一版，不能覆盖第二版
        assertThrows(IllegalStateException.class, () -> {
            service.updateIfVersion(
                    original.id(),
                    1,
                    "旧候选标题",
                    "旧候选正文"
            );
        });

        assertEquals(latest, service.getById(original.id()));
        assertEquals(2, service.getVersions(original.id()).size());
        assertNull(service.getVersion(original.id(), 3));
    }
}
