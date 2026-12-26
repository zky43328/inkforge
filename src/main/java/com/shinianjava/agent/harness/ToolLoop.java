package com.shinianjava.agent.harness;

import com.shinianjava.llm.ModelCallException;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.runtime.tool.ToolRunTrace;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.LongSupplier;

/** One bounded synchronous run. Writes require the explicit terminal-submission entry point. */
public final class ToolLoop {
    public static final String FINAL_ANSWER_INSTRUCTION = "\n\n本轮工具读取已结束。请直接回答作者的问题，使用上文已返回的资料；"
            + "资料不足时如实说明缺口。已读提示表示原文在此前的工具结果中，不能当作缺证。";
    public record Limits(int maxModelCalls,int maxToolAttempts,int maxCallsPerTurn,int maxOutputTokens,
                         long maxDurationMillis,int maxArgumentsBytes) {
        public Limits {
            if(maxModelCalls<=0||maxToolAttempts<=0||maxCallsPerTurn<=0||maxOutputTokens<=0
                    ||maxDurationMillis<=0||maxArgumentsBytes<=0)
                throw new IllegalArgumentException("只读运行所有预算必须为正数");
        }
    }
    public record Task(String runId, String workId, String conversationId, String question, String systemPrompt,
                       List<ToolMessage> messages, String requiredTool, String taskType, String promptVersion,
                       String toolVersion, Map<String, Long> basisVersions) {
        public Task {
            messages = List.copyOf(messages);
            basisVersions = Map.copyOf(basisVersions);
        }
    }
    public record Result(String text,String requiredToolStatus,ToolRunTrace trace,long startedNanos) {}
    private final ToolCallingModel model;
    private final Limits limits;
    private final LongSupplier clock;
    public ToolLoop(ToolCallingModel model,Limits limits,LongSupplier clock){this.model=model;this.limits=limits;this.clock=clock;}
    public Limits limits(){return limits;}

    public Result run(Task task,Map<String,ToolExecutor> allowed,Runnable basisCheck) {
        return run(task,allowed,basisCheck,false);
    }

    /** One successful submission ends this run; there is no provider call after persistence. */
    public Result runUntilSubmitted(Task task,ToolExecutor submitTool,Runnable basisCheck) {
        if(!submitTool.definition().name().equals(task.requiredTool()))
            throw new IllegalArgumentException("终止提交工具必须与任务要求一致");
        return run(task,Map.of(submitTool.definition().name(),submitTool),basisCheck,true);
    }

    private Result run(Task task,Map<String,ToolExecutor> allowed,Runnable basisCheck,boolean terminal) {
        var tools=Map.copyOf(allowed);
        for(var item:tools.entrySet())if(!item.getKey().equals(item.getValue().definition().name()))
            throw new IllegalArgumentException("工具注册名称与定义不一致");
        var state=new State(task,terminal);
        try {return execute(state,tools,basisCheck);}
        catch(ToolRunFailure e){throw e.withTrace(state.trace(e.code()));}
        catch(ResponseStatusException e){
            var failure=new ToolRunFailure(e.getStatusCode().value()==409?409:502,
                    e.getStatusCode().value()==409?"BASIS_CHANGED":"TOOL_FAILED",state.stage);
            throw failure.withTrace(state.trace(failure.code()));
        } catch(RuntimeException e){
            var failure=new ToolRunFailure(502,"TOOL_FAILED",state.stage);
            throw failure.withTrace(state.trace(failure.code()));
        }
    }

    private Result execute(State s,Map<String,ToolExecutor> tools,Runnable guard) {
        var messages = new ArrayList<>(s.task.messages());
        var seen=new HashSet<String>();String requiredStatus=null;
        boolean canFinalize = !s.terminal && s.task.requiredTool() == null;
        var definitions = tools.values().stream().map(ToolExecutor::definition).toList();
        String finalReason = null;
        while(true){
            s.stage="BASIS_CHECK";check(s,guard);
            if(s.models>=limits.maxModelCalls())throw fail(422,"MODEL_CALL_LIMIT",s);
            if (canFinalize && finalReason == null) {
                if (s.models == limits.maxModelCalls() - 1) finalReason = "FINAL_ANSWER_AT_MODEL_LIMIT";
                else if (s.attempts == limits.maxToolAttempts()) finalReason = "FINAL_ANSWER_AT_TOOL_LIMIT";
            }
            boolean finalOnly = finalReason != null;
            s.stage="MODEL";
            if (s.models == 0) {
                s.modelName = model.modelName();
                s.protocolVersion = model.toolProtocol();
            }
            long remaining=remaining(s.start);s.models++;
            long begin=clock.getAsLong();String status="MODEL_FAILED",output="";
            ToolModelCompletion response;
            try {
                String prompt = s.task.systemPrompt() + (finalOnly ? FINAL_ANSWER_INSTRUCTION : "");
                response=model.completeWithTools(prompt,List.copyOf(messages),
                        finalOnly ? List.of() : definitions,limits.maxOutputTokens(),remaining);
                if(response==null)throw new ToolRunFailure(502,"INVALID_PROVIDER_RESPONSE","MODEL");
                status=response.finishReason();output=response.assistantMessage().toString();
            } catch(ModelCallException e){
                status=e.failureCode().name();throw new ToolRunFailure(status.equals("MODEL_TIMEOUT")?504:502,status,"MODEL");
            } catch(InterruptedException e){
                Thread.currentThread().interrupt();status="MODEL_INTERRUPTED";throw new ToolRunFailure(502,status,"MODEL");
            } catch(IOException e){status="MODEL_TRANSPORT_FAILED";throw new ToolRunFailure(502,status,"MODEL");}
            finally{s.step("MODEL",null,null,status,begin,s.task.question(),output);}
            check(s,guard);
            var calls=response.assistantMessage().toolCalls();
            if(calls.isEmpty()){
                if(s.task.requiredTool()!=null&&requiredStatus==null)throw fail(502,"REQUIRED_TOOL_NOT_USED",s);
                return new Result(response.assistantMessage().content(),requiredStatus,
                        s.trace(finalOnly ? finalReason : "FINAL_ANSWER"),s.start);
            }
            s.stage="TOOL_CHECK";
            if (finalOnly) throw fail(502,"UNEXPECTED_TOOL_CALL",s);
            if(calls.size()>(s.terminal?1:limits.maxCallsPerTurn()))throw fail(422,"TOOL_BATCH_LIMIT",s);
            if (calls.size() > limits.maxToolAttempts() - s.attempts) {
                if (!canFinalize) throw fail(422,"TOOL_ATTEMPT_LIMIT",s);
                finalReason = "FINAL_ANSWER_AT_TOOL_LIMIT";
                continue;
            }
            for(var call:calls)if(!seen.add(call.id()))throw fail(502,"DUPLICATE_TOOL_CALL_ID",s);
            boolean terminalCandidate=s.terminal&&calls.size()==1&&calls.get(0).name().equals(s.task.requiredTool());
            if(s.models>=limits.maxModelCalls()&&!terminalCandidate)throw fail(422,"MODEL_CALL_LIMIT",s);
            messages.add(response.assistantMessage());
            boolean allAlreadyRead = true;
            for(var call:calls){
                check(s,guard);s.stage="TOOL";s.attempts++;long toolBegin=clock.getAsLong();
                ToolExecutor.Result result;String toolStatus="TOOL_FAILED",toolOutput="";
                try {
                    var executor=tools.get(call.name());
                    if(executor==null)result=new ToolExecutor.Result("UNKNOWN_TOOL","{\"status\":\"UNKNOWN_TOOL\"}");
                    else if(call.arguments().getBytes(StandardCharsets.UTF_8).length>limits.maxArgumentsBytes())
                        result=new ToolExecutor.Result("INVALID_TOOL_ARGUMENTS","{\"status\":\"INVALID_TOOL_ARGUMENTS\"}");
                    else result=executor.execute(call.arguments(),()->{
                        if(remaining(s.start)<=0)throw new ToolRunFailure(504,"RUN_DEADLINE","COMMIT");
                    });
                    toolStatus=result.status();toolOutput=result.content();
                } finally{s.step("TOOL",call.id(),shortName(call.name()),toolStatus,toolBegin,call.arguments(),toolOutput);}
                allAlreadyRead &= ToolExecutor.Result.ALREADY_READ.equals(result.status());
                boolean valid="OK".equals(result.status())||"NOT_FOUND".equals(result.status());
                // Count what actually ran even if a subsequent basis check invalidates the answer.
                if(valid)s.successes++;
                if(s.terminal&&"OK".equals(result.status())&&call.name().equals(s.task.requiredTool())){
                    String stop=remaining(s.start)<=0?"DEADLINE_EXCEEDED_AFTER_COMMIT":"TOOL_COMMITTED";
                    return new Result(result.content(),result.status(),s.trace(stop),s.start);
                }
                check(s,guard);
                if(valid&&call.name().equals(s.task.requiredTool()))requiredStatus=result.status();
                messages.add(ToolMessage.tool(call.id(),result.content()));
            }
            if (canFinalize && allAlreadyRead) finalReason = "FINAL_ANSWER_AFTER_REPEATED_READ";
        }
    }

    public void requireWithinDeadline(Result result){
        if(remaining(result.startedNanos())<=0)throw new ToolRunFailure(504,"RUN_DEADLINE","FINAL_VERIFY")
                .withTrace(result.trace().withStopReason("RUN_DEADLINE"));
    }
    private void check(State s,Runnable guard){
        if(remaining(s.start)<=0)throw fail(504,"RUN_DEADLINE",s);
        guard.run();
        if(remaining(s.start)<=0)throw fail(504,"RUN_DEADLINE",s);
    }
    private long remaining(long start){return limits.maxDurationMillis()-elapsed(start);}
    private long elapsed(long start){return Math.max(0,(clock.getAsLong()-start)/1_000_000);}
    private ToolRunFailure fail(int status,String code,State s){return new ToolRunFailure(status,code,s.stage);}
    private String shortName(String name){return name.substring(0,Math.min(128,name.length()));}
    private final class State {
        String modelName, protocolVersion;
        final Task task;final boolean terminal;final long start=clock.getAsLong();final String started=Instant.now().toString();
        final List<ToolRunTrace.Step> steps=new ArrayList<>();int models,attempts,successes;String stage="PREPARE";
        State(Task task,boolean terminal){this.task=task;this.terminal=terminal;}
        void step(String stage,String id,String name,String status,long begin,String input,String output){
            steps.add(new ToolRunTrace.Step(stage,id,name,status,elapsed(begin),input==null?0:input.length(),
                    ToolRunTrace.digest(input),output==null?0:output.length(),ToolRunTrace.digest(output)));
        }
        ToolRunTrace trace(String stop){return new ToolRunTrace(task.runId(),task.workId(),task.conversationId(),
                task.basisVersions(), task.taskType(), modelName, task.promptVersion(), protocolVersion, task.toolVersion(),
                started,Instant.now().toString(),elapsed(start),task.question().length(),ToolRunTrace.digest(task.question()),
                models,attempts,successes,stop,steps);}
    }
}
