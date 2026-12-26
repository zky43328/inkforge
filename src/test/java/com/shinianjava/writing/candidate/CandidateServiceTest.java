package com.shinianjava.writing.candidate;

import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.story.StoryVersion;

import com.shinianjava.common.web.ApiError;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.writing.story.StoryService;
import com.shinianjava.writing.candidate.storage.CandidateStore;
import com.shinianjava.writing.candidate.storage.FileCandidateStore;
import com.shinianjava.writing.story.storage.FileStoryStore;
import com.shinianjava.writing.story.storage.StoryStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class CandidateServiceTest {

    @TempDir
    Path tempDir;

    private static class FailingCandidateStore implements StoryStore {

        @Override
        public StoryDate load() {
            Story story = new Story("story-1", "原标题", "原正文"
            );

            StoryVersion firstVersion = new StoryVersion(1, "原标题", "原正文"
            );

            return new StoryDate(
                    Map.of(story.id(), story),
                    Map.of(story.id(), List.of(firstVersion))
            );
        }

        @Override
        public void save(StoryDate data) throws IOException {
            throw new IOException("测试：接受候选时保存失败");
        }
    }


    // 创建候选稿
    @Test
    void creatingCandidateShouldNotChangeStory() throws Exception {

        // 1.准备一篇已有作品
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(new FileStoryStore(file.toString()));

        Story original = storyService.create("原标题", "原正文");

        List<StoryVersion> versions = storyService.getVersions(original.id());

        CandidateService candidateService = new CandidateService(
                storyService,
                new FileCandidateStore(
                        tempDir.resolve("candidates.json").toString()
                )
        ); // 初始化candidate类里面的storyService对象,指向上面的对象,使得使用同一个对象的服务

        // 2.为这篇作品创建改稿候选
        StoryCandidate candidate = candidateService.create(
                original.id(),
                "候选",
                "候选正文"
        );

        // 3.候选已保存,处于待审阅状态
        assertNotNull(candidate);
        assertEquals(candidate,candidateService.getById(candidate.id())); // 判断候选是否保存
        assertEquals(original.id(),candidate.storyId()); // 判断候选的作品ID是否正确
        assertEquals(1,candidate.baseVersion()); // 判断候选的作品版本号是否正确
        assertEquals(CandidateStatus.PENDING,candidate.status()); // 判断候选的状态是否正确

        // 4.原稿与版本历史没有改变
        assertEquals(original,storyService.getById(original.id()));
        assertEquals(versions,storyService.getVersions(original.id()));
    }

    // 拒绝候选
    @Test
    void rejectingCandidateShouldNotChangeStory() throws Exception {
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story original = storyService.create("原标题", "原正文");

        List<StoryVersion> originalVersions =
                storyService.getVersions(original.id());

        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        StoryCandidate candidate = candidateService.create(
                original.id(), "候选标题", "候选正文"
        );

        // 执行拒绝
        StoryCandidate rejected =
                candidateService.reject(candidate.id());

        // 候选状态已更新，并保存到了候选 Map 中
        assertEquals(CandidateStatus.REJECTED, rejected.status());
        assertEquals(
                rejected,
                candidateService.getById(candidate.id())
        );

        // 原稿和历史保持不变
        assertEquals(original, storyService.getById(original.id()));
        assertEquals(
                originalVersions,
                storyService.getVersions(original.id())
        );
    }

    // 接受候选
    @Test
    void acceptingCandidateShouldAppendVersion() throws Exception {
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story original = storyService.create("原标题", "原正文");

        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        StoryCandidate candidate = candidateService.create(
                original.id(), "候选标题", "候选正文"
        );

        // 接受候选
        StoryCandidate accepted =
                candidateService.accept(candidate.id());

        // 候选状态已保存
        assertEquals(CandidateStatus.ACCEPTED, accepted.status());
        assertEquals(
                accepted,
                candidateService.getById(candidate.id())
        );

        // 当前作品采用了候选内容
        assertEquals(
                new Story(original.id(), "候选标题", "候选正文"),
                storyService.getById(original.id())
        );

        // 第一版保留，候选成为第二版
        assertEquals(2, storyService.getVersions(original.id()).size());
        assertEquals(
                new StoryVersion(1, "原标题", "原正文"),
                storyService.getVersion(original.id(), 1)
        );
        assertEquals(
                new StoryVersion(2, "候选标题", "候选正文"),
                storyService.getVersion(original.id(), 2)
        );

        // 再次接受同一个候选，应拒绝，不追加版本
        assertThrows(IllegalStateException.class, () -> {
            candidateService.accept(candidate.id());
        });

        assertEquals(2, storyService.getVersions(original.id()).size());
    }

    @Test
    void outdatedCandidateShouldRemainPending() throws Exception {
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story original = storyService.create("原标题", "第一版正文");

        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        // 候选基于第一版生成
        StoryCandidate candidate = candidateService.create(
                original.id(), "候选标题", "候选正文"
        );

        // 作者随后保存了第二版，候选的基稿已经过期
        Story latest = storyService.update(
                original.id(), "最新标题", "第二版正文"
        );

        // 接受旧候选，应发生版本冲突
        assertThrows(IllegalStateException.class, () -> {
            candidateService.accept(candidate.id());
        });

        // 当前作品仍然是作者保存的第二版
        assertEquals(
                latest,
                storyService.getById(original.id())
        );

        // 没有追加第三版
        assertEquals(2, storyService.getVersions(original.id()).size());
        assertNull(storyService.getVersion(original.id(), 3));

        // 候选保持原样，仍是待审阅状态
        assertEquals(
                candidate,
                candidateService.getById(candidate.id())
        );
        assertEquals(
                CandidateStatus.PENDING,
                candidateService.getById(candidate.id()).status()
        );
    }

    @Test
    void failedAcceptShouldKeepStoryAndCandidatePending()
            throws IOException {
        // 准备：存储中已有第一版作品，保存操作必定失败
        StoryService storyService = new StoryService(
                new FailingCandidateStore()
        );

        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        Story original = storyService.getById("story-1");
        List<StoryVersion> originalVersions =
                storyService.getVersions("story-1");

        StoryCandidate candidate = candidateService.create(
                "story-1", "候选标题", "候选正文"
        );

        // 接受时发生保存异常
        assertThrows(IOException.class, () -> {
            candidateService.accept(candidate.id());
        });

        // 原稿和历史都恢复
        assertEquals(original, storyService.getById("story-1"));
        assertEquals(
                originalVersions,
                storyService.getVersions("story-1")
        );

        // 候选没有被误标为已接受
        assertEquals(
                candidate,
                candidateService.getById(candidate.id())
        );
        assertEquals(
                CandidateStatus.PENDING,
                candidateService.getById(candidate.id()).status()
        );
    }

    // 模拟HTTP请求
    @Test
    void failedAcceptShouldReturnIoError() throws Exception{

        // 1.准备真实业务服务,只有存储被替换为故意失败的实现
        StoryService storyService = new StoryService(new FailingCandidateStore());
        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        Story original = storyService.getById("story-1");
        List<StoryVersion> originalVersions = storyService.getVersions("story-1");

        StoryCandidate candidate = candidateService.create("story-1","候选标题","候选正文");

        // 2.组装用于测试的MVC环境
        MockMvc mvc = standaloneSetup(new CandidateController(candidateService))
                .setControllerAdvice(new GlobalExceptionHandler()) // 显示注册异常处理器,因为独立测试不会加载完成Spring配置
                .build();

        // 3.模拟发送接受候选的POST请求
        var response = mvc.perform(post("/candidates/{id}/accept",candidate.id())).andReturn().getResponse();

        // 4.检查HTTP状态码和错误正文
        assertEquals(500,response.getStatus());

        ApiError error = new ObjectMapper().readValue(response.getContentAsByteArray(),ApiError.class);
        assertEquals("IO_FAILED",error.code());
        assertNotNull(error.message());
        assertFalse(error.message().isBlank());

        // 5.检查失败后业务数据保持原样
        assertEquals(originalVersions,storyService.getVersions("story-1"));
        assertEquals(original,storyService.getById("story-1"));
        assertEquals(candidate,candidateService.getById(candidate.id()));
    }


    // 测试过期
    @Test
    void reviewShouldIncludeBaseAndCurrentVersions() throws Exception {
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(
                new FileStoryStore(file.toString())
        );

        Story original = storyService.create(
                "原标题", "第一版正文"
        );

        CandidateService candidateService = new CandidateService(
                storyService,
                new FileCandidateStore(
                        tempDir.resolve("candidates.json").toString()
                )
        );

        StoryCandidate candidate = candidateService.create(
                original.id(), "候选标题", "候选正文"
        );

        // 作品尚未更新，候选没有过期
        CandidateReview before = candidateService.getReview(candidate.id());

        assertNotNull(before);
        assertEquals(candidate, before.candidate());
        assertEquals(
                new StoryVersion(1, "原标题", "第一版正文"),
                before.base()
        );
        assertEquals(before.base(), before.current());
        assertFalse(before.outdated());

        // 作者保存了第二版
        Story latest = storyService.update(
                original.id(), "最新标题", "第二版正文"
        );

        CandidateReview after = candidateService.getReview(candidate.id());

        // 基稿仍然是第一版，没有被替换成最新稿
        assertEquals(before.base(), after.base());

        // 当前稿是第二版
        assertEquals(
                new StoryVersion(2, "最新标题", "第二版正文"),
                after.current()
        );

        assertTrue(after.outdated());
        assertEquals(candidate, after.candidate());

        // 查询审阅数据没有修改作品，也没有新增版本
        assertEquals(latest, storyService.getById(original.id()));
        assertEquals(2, storyService.getVersions(original.id()).size());
    }

    // 合并结果保存为新候选,正式稿和旧候选都不变
    @Test
    void mergedCandidateShouldKeepStoryAndOriginalCandidate()
            throws Exception {
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(
                new FileStoryStore(file.toString())
        );

        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        // 1. 创建第一版，并基于它创建旧候选
        Story original = storyService.create(
                "原标题", "旧开头，旧结尾"
        );

        StoryCandidate oldCandidate = candidateService.create(
                original.id(), "候选标题", "旧开头，新结尾"
        );

        // 2. 作者修改开头，作品变为第二版
        Story latest = storyService.update(
                original.id(), "最新标题", "新开头，旧结尾"
        );

        List<StoryVersion> historyBefore =
                storyService.getVersions(original.id());

        // 3. 手动保留新开头和新结尾，创建合并候选
        StoryCandidate merged =
                candidateService.createMergedCandidate(
                        oldCandidate.id(),
                        2,
                        "合并标题",
                        "新开头，新结尾"
                );

        // 4. 新候选拥有独立 ID，基于第二版
        assertNotNull(merged);
        assertNotEquals(oldCandidate.id(), merged.id());
        assertEquals(original.id(), merged.storyId());
        assertEquals(2, merged.baseVersion());
        assertEquals("合并标题", merged.title());
        assertEquals("新开头，新结尾", merged.content());
        assertEquals(CandidateStatus.PENDING, merged.status());
        assertEquals(
                merged,
                candidateService.getById(merged.id())
        );

        // 5. 旧候选保留原样
        assertEquals(
                oldCandidate,
                candidateService.getById(oldCandidate.id())
        );

        // 6. 正式稿和历史没有被修改
        assertEquals(latest, storyService.getById(original.id()));
        assertEquals(
                historyBefore,
                storyService.getVersions(original.id())
        );
    }


    // 测试过期候选的合并
    @Test
    void mergingAgainstOldVersionShouldFail() throws Exception {
        Path file = tempDir.resolve("stories.json");

        StoryService storyService = new StoryService(
                new FileStoryStore(file.toString())
        );

        CandidateService candidateService =
                new CandidateService(
                        storyService,
                        new FileCandidateStore(
                                tempDir.resolve("candidates.json").toString()
                        )
                );

        // 第一版：创建旧候选
        Story original = storyService.create(
                "原标题", "旧开头，旧结尾"
        );

        StoryCandidate oldCandidate = candidateService.create(
                original.id(), "候选标题", "旧开头，新结尾"
        );

        // 第二版：作者看到这份稿件，开始手动合并
        storyService.update(
                original.id(), "第二版", "新开头，旧结尾"
        );

        // 第三版：合并结果提交前，正式稿再次更新
        Story latest = storyService.update(
                original.id(), "第三版", "更新后的开头，旧结尾"
        );

        List<StoryVersion> historyBefore =
                storyService.getVersions(original.id());

        // 提交的合并结果仍基于第二版，应被拒绝
        assertThrows(IllegalStateException.class, () -> {
            candidateService.createMergedCandidate(
                    oldCandidate.id(),
                    2,
                    "合并标题",
                    "新开头，新结尾"
            );
        });

        // 正式稿、历史、旧候选都保持原样
        assertEquals(latest, storyService.getById(original.id()));
        assertEquals(
                historyBefore,
                storyService.getVersions(original.id())
        );
        assertEquals(
                oldCandidate,
                candidateService.getById(oldCandidate.id())
        );
    }


    // 失败测试: 候选文件保存失败时,创建方法抛出异常,内存里也不能留下这个候选
    private static class FailingCandidateSaveStore
            implements CandidateStore {

        private String attemptedId;

        @Override
        public Map<String, StoryCandidate> load() {
            return Map.of();
        }

        @Override
        public void save(Map<String, StoryCandidate> candidates)
                throws IOException {

            // 记录本次尝试保存的候选编号，供测试查询
            attemptedId = candidates.keySet().iterator().next();

            throw new IOException("测试：候选保存失败");
        }
    }

    @Test
    void failedCreateShouldNotKeepCandidate() throws IOException {

        StoryService storyService = new StoryService(
                new FileStoryStore(
                        tempDir.resolve("stories.json").toString()
                )
        );

        Story story = storyService.create("原标题", "原正文");

        FailingCandidateSaveStore store =
                new FailingCandidateSaveStore();

        CandidateService service =
                new CandidateService(storyService, store);

        assertThrows(IOException.class, () -> {
            service.create(story.id(), "候选标题", "候选正文");
        });

        // 确认确实执行到了保存步骤
        assertNotNull(store.attemptedId);

        // 保存失败后，新候选不能留在内存里
        assertNull(service.getById(store.attemptedId));

        // 创建候选失败，也不能影响正式作品
        assertEquals(story, storyService.getById(story.id()));
    }

    @Test
    void acceptedCandidateShouldRemainAcceptedAfterReload() throws Exception {
        Path storyFile = tempDir.resolve("stories.json");
        Path candidateFile = tempDir.resolve("candidates.json");

        StoryService stories =
                new StoryService(new FileStoryStore(storyFile.toString()));

        CandidateService candidates = new CandidateService(
                stories,
                new FileCandidateStore(candidateFile.toString()));

        Story story = stories.create("原标题", "原正文");
        StoryCandidate candidate =
                candidates.create(story.id(), "候选标题", "候选正文");

        candidates.accept(candidate.id());

        // 使用相同文件创建新 Service，模拟重启后重新加载
        StoryService reloadedStories =
                new StoryService(new FileStoryStore(storyFile.toString()));

        CandidateService reloadedCandidates = new CandidateService(
                reloadedStories,
                new FileCandidateStore(candidateFile.toString()));

        assertEquals(
                "候选正文",
                reloadedStories.getById(story.id()).content());

        assertEquals(
                CandidateStatus.ACCEPTED,
                reloadedCandidates.getById(candidate.id()).status());
    }
}
