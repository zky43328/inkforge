package com.shinianjava.writing.story;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

// 接收和检查创建请求
@RestController
public class StoryController {

    private final StoryService storyService;
    public StoryController(StoryService storyService) {
        this.storyService = storyService;
    }

    @PostMapping("/stories")
    @ResponseStatus(HttpStatus.CREATED)
    public Story create(@RequestBody CreateStoryRequest request) throws IOException {
        String title = request.title();
        String content = request.content();
        if(title == null || title.isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "作品标题不能为空");
        }

        if(content == null || content.isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "作品正文不能为空");
        }

        return storyService.create(title, content);
    }

    @GetMapping("/stories/{id}")
    public Story getById(@PathVariable("id") String id) {
        Story story = storyService.getById(id);

        if(story == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        }

        return story;
    }

    @GetMapping("/stories/{id}/versions")
    public List<StoryVersion> getVersions(@PathVariable("id") String id) {

        if(storyService.getById(id) == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        }
        return storyService.getVersions(id);
    }

    @PutMapping("/stories/{id}")
    public Story update(@PathVariable("id") String id, @RequestBody UpdateStoryRequest request) throws IOException {
        String title = request.title();
        String content = request.content();

        if(title == null || title.isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"作品标题不能为空");
        }

        if(content == null || content.isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"作品正文不能为空");
        }

        Story updated = storyService.update(id,title,content);

        if(updated == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        }
        return updated;
    }

    @GetMapping("/stories/{id}/versions/{version}")
    public StoryVersion getStoryByVersion(@PathVariable("id") String id, @PathVariable("version") int version) {
        if(storyService.getById(id) == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        }
        StoryVersion story = storyService.getVersion(id,version);

        if(story==null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"版本不存在");
        }
        return story;
    }

    @PostMapping("/stories/{id}/versions/{version}/restore")
    public Story restore(@PathVariable("id") String id, @PathVariable("version") int version) throws IOException {

        if(storyService.getById(id) == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        }

        Story restored =  storyService.restore(id,version);
        if(restored == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"版本不存在");
        }

        return restored;
    }

    // 查询作品列表
    @GetMapping("/stories")
    public List<Story> getStories() {
        return storyService.getStories();
    }
}
