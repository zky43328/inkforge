package com.shinianjava.application.outline.question;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.agent.harness.*;
import com.shinianjava.application.outline.OutlineToolTrace;
import com.shinianjava.llm.toolcalling.ToolMessage;
import org.springframework.beans.factory.annotation.Value;
import java.util.List;
import com.shinianjava.agent.tool.outline.AcceptedOutlineTool;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.runtime.tool.ToolRunTrace;
import com.shinianjava.writing.outline.OutlineVersionService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class OutlineQuestionService {
    private static final String PROMPT = BuiltinPrompt.OUTLINE_QUESTION.text();
    private final WorkConversationService conversations;
    private final OutlineVersionService outlines;
    private final ToolLoop loop;
    private final int maxOutlineChars;
    public OutlineQuestionService(WorkConversationService conversations,OutlineVersionService outlines,ToolLoop loop,
                                  @Value("${agent.readonly.max-outline-chars:16000}") int maxOutlineChars){
        if (maxOutlineChars <= 0) throw new IllegalArgumentException("大纲读取预算必须为正数");
        this.maxOutlineChars = maxOutlineChars;
        this.conversations=conversations;this.outlines=outlines;this.loop=loop;
    }
    public record Question(String question,Integer expectedAcceptedVersion){}
    public record Basis(Integer acceptedVersion,boolean toolRead){}
    public record Usage(int modelCalls,int toolAttempts,int toolSuccesses){}
    public record Error(int status,String code,String stage,String message){}
    public record Response(String runId,String outcome,String answer,Basis basis,Usage usage,
                           String stopReason,OutlineToolTrace trace,Error error){}

    public Response ask(String workId,String conversationId,Question request){
        if(request==null||request.question()==null||request.question().isBlank()||request.question().length()>2000
                ||(request.expectedAcceptedVersion()!=null&&request.expectedAcceptedVersion()<=0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"问题或采用版本无效");
        conversations.getForWork(workId,conversationId);
        var basis=outlines.freezeReview(workId);var accepted=AcceptedOutlineTool.accepted(basis);
        Integer actual=accepted==null?null:accepted.version();
        if(!Objects.equals(actual,request.expectedAcceptedVersion()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"参考的已采用大纲版本已变化");
        String id=UUID.randomUUID().toString();
        var task=new ToolLoop.Task(id,workId,conversationId,request.question(),PROMPT,
                List.of(ToolMessage.user(request.question())), AcceptedOutlineTool.NAME, "outline-question",
                BuiltinPrompt.OUTLINE_QUESTION.version(), "accepted-outline-v1", OutlineToolTrace.basisVersions(request.expectedAcceptedVersion(), actual));
        var tool=new AcceptedOutlineTool(outlines,basis,maxOutlineChars,loop.limits().maxArgumentsBytes());
        var result=loop.run(task,Map.of(AcceptedOutlineTool.NAME,tool),()->outlines.requireUnchanged(basis));
        try {
            loop.requireWithinDeadline(result);
            return outlines.commitIfUnchanged(basis,()->{
                loop.requireWithinDeadline(result);
                boolean absent="NOT_FOUND".equals(result.requiredToolStatus());
                return new Response(id,absent?"NO_ACCEPTED_OUTLINE":"ANSWERED",
                        absent?"当前尚无已采用大纲，请先审阅并采用一版大纲后再提问":result.text(),
                        new Basis(actual,true),usage(result.trace()),"FINAL_ANSWER",OutlineToolTrace.from(result.trace()),null);
            });
        } catch(ResponseStatusException e){
            throw new ToolRunFailure(409,"BASIS_CHANGED","FINAL_VERIFY").withTrace(result.trace().withStopReason("BASIS_CHANGED"));
        }
    }
    public static Response failure(ToolRunFailure e){
        var trace=e.trace();
        return new Response(trace==null?null:trace.runId(),"FAILED",null,null,trace==null?null:usage(trace),
                e.code(),OutlineToolTrace.from(trace),new Error(e.status(),e.code(),e.stage(),e.getMessage()));
    }
    private static Usage usage(ToolRunTrace trace){return new Usage(trace.modelCalls(),trace.toolAttempts(),trace.toolSuccesses());}
}
