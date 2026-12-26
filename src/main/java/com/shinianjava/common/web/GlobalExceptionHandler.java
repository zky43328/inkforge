package com.shinianjava.common.web;

import com.shinianjava.llm.ModelCallException;
import com.shinianjava.agent.routing.outline.classification.OutlineModelOutputException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;

@RestControllerAdvice // 集中处理Controller调用过程中向外抛出的异常,并返回响应正文
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(OutlineModelOutputException.class)
    public ResponseEntity<ApiError> handleInvalidOutlineOutput(OutlineModelOutputException exception) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(new ApiError("MODEL_OUTPUT_INVALID", exception.getMessage()));
    }

    @ExceptionHandler(ModelCallException.class)
    public ResponseEntity<ApiError> handleModelCall(ModelCallException exception){
        ApiError error = new ApiError(
                "MODEL_CALL_FAILED",
                exception.getMessage()
        );

        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error);
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<ApiError> handleIO(IOException exception){
        log.error("数据读写失败",exception);

        ApiError error = new ApiError("IO_FAILED","数据读写失败, 请稍后重试");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
    }
}
