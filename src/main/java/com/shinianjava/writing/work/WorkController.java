package com.shinianjava.writing.work;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;


@RestController
public class WorkController {

    private final WorkService workService;

    public WorkController(WorkService workService) {
        this.workService = workService;
    }

    @GetMapping("/works")
    public java.util.List<Work> list() { return workService.list(); }

    @PostMapping("/works")
    @ResponseStatus(HttpStatus.CREATED)
    public Work creat(@RequestBody CreateWorkRequest request){
        String idea = request.idea();

        if(idea == null||idea.isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"创作灵感不能为空");
        }
        return workService.create(idea);
    }

    @GetMapping("/works/{id}")
    public Work getById(@PathVariable("id") String id) {
        Work work = workService.getById(id);

        if (work == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
        }

        return work;
    }

    @DeleteMapping("/works/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("id") String id) {
        workService.delete(id);
    }
}
