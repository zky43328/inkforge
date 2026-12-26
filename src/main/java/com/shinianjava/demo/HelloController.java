package com.shinianjava.demo;

import com.shinianjava.common.web.HelloResponse;
import com.shinianjava.conversation.dto.WritingRequest;
import org.springframework.web.bind.annotation.*;

// 最初的 HTTP 入门示例。
@RestController
public class HelloController {
    @GetMapping("/hello")
    public HelloResponse hello(@RequestParam("name") String name) {
        return new HelloResponse("你好" + name + "!");
    }

    @PostMapping("/writing")
    public HelloResponse writing(@RequestBody WritingRequest writingRequest) {
        return new HelloResponse("收到灵感: " + writingRequest.inspiration());
    }
}
