package com.shinianjava.writing.story.storage;


import com.shinianjava.writing.story.Story;
import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.story.StoryVersion;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Deprecated(forRemoval = false)
public class FileStoryStore implements StoryStore{

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path historyFile;

    public FileStoryStore(@Value("${storage.stories-file:data/stories.json}")String file){
        this.historyFile = Path.of(file);
    }

    @Override
    public StoryDate load() throws IOException{
        if(!Files.exists(historyFile)){
            return new StoryDate(new HashMap<>(),new HashMap<>());
        }

        String json = Files.readString(historyFile);
        var root = mapper.readTree(json);

        if(root.has("stories")&&root.has("versions")){
            return mapper.readValue(json, StoryDate.class);
        }

        // 兼容以前只保存作品,没有版本记录的文件
        Map<String,Story> saved = mapper.readValue(json, new TypeReference<Map<String, Story>>() {
        });

        Map<String, List<StoryVersion>> versions = new HashMap<>();

        for(Story story : saved.values()){
            List<StoryVersion> history = new ArrayList<>();
            history.add(new StoryVersion(1,story.title(),story.content()));
            versions.put(story.id(),history);
        }
        return new StoryDate(saved,versions);
    }

    @Override
    public void save(StoryDate data) throws IOException {

        // 保存位置
        Path target = historyFile.toAbsolutePath();   // D:\shinian-java\data\stories.json
        Path directory = target.getParent(); // D:\shinian-java\data

        Files.createDirectories(directory); // 确认文件夹是否存在,存在则继续执行

        String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(data);

        Path temporary = Files.createTempFile(directory,"stories-",".tmp");

        try{
            // 先写临时文件
            Files.writeString(temporary, json);

            // 临时文件移动到正式文件
            Files.move(
                    temporary,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,  // ATOMIC_MOVE：要求文件系统以一次原子操作完成移动，避免出现替换到一半的状态。不支持时抛异常。
                    StandardCopyOption.REPLACE_EXISTING // REPLACE_EXISTING：指定替换已有目标；与原子移动一起使用时，实际能否替换还取决于文件系统实现。
            );
        }catch (IOException e){
            try{
                Files.deleteIfExists(temporary);  // 尝试删除没有用完的临时文件
            }catch(IOException cleanupError){
                e.addSuppressed(cleanupError);  // 如果连删除也失败，把清理错误附加到原来的错误上，保留两份信息。
            }
            throw e; //  把保存失败告诉调用者，也就是 StoryService
        }
    }
}
