package com.shinianjava.application.persistence;

import org.springframework.beans.factory.annotation.Value;

import java.util.*;
import java.util.function.*;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Durable identities and typed receipts; models run between short transactions. No automatic retries. */
@Service @Profile("mysql")
public class MySqlOperationJournal implements OperationJournal {
    private final OperationMapper mapper;private final MySqlCommitBoundary boundary;private final MySqlRuntimeLease lease;
    private final ObjectMapper json=new ObjectMapper();
    private final ThreadLocal<Deque<OperationMapper.Row>> active=ThreadLocal.withInitial(ArrayDeque::new);
    private final Object registrationLock=new Object();
    @Value("${storage.operations.max-keys-per-kind:1024}") private int maxKeys;
    @Value("${storage.operations.max-receipt-bytes:8388608}") private int maxReceiptBytes;
    public MySqlOperationJournal(OperationMapper mapper,MySqlCommitBoundary boundary,MySqlRuntimeLease lease){this.mapper=mapper;this.boundary=boundary;this.lease=lease;}
    @Override
    public <T>T execute(String kind,String work,String conversation,String id,Object payload,Integer source,Class<T> type,Supplier<T> action){
        return execute(kind,work,conversation,id,payload,source,type,value->false,action);
    }
    public <T>T execute(String kind,String work,String conversation,String id,Object payload,Integer source,Class<T> type,Predicate<T> releaseSource,Supplier<T> action){
        lease.requireAlive();
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("编排执行不能包在数据库事务中，模型必须在事务外运行");
        var tree=json.valueToTree(payload);if(tree instanceof ObjectNode object)object.remove("operationId");
        String encoded=json.writeValueAsString(tree);
        record Start(OperationMapper.Row row,boolean fresh){}
        Start start;
        synchronized(registrationLock){start=boundary.inWork(work,()->{
            var prior=mapper.find(work,conversation,kind,id);
            if(prior!=null){samePayload(prior,encoded);return new Start(prior,false);}
            if(mapper.keyCount(kind)>=maxKeys)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"OPERATION_CAPACITY：持久操作记录达到当前上限，历史结果仍可查询；未驱逐幂等依据");
            if(source!=null){
                prior=mapper.source(work,conversation,kind,source);
                if(prior!=null){samePayload(prior,encoded);mapper.key(prior,id);return new Start(prior,false);}
            }
            var row=new OperationMapper.Row(work,conversation,UUID.randomUUID().toString(),kind,encoded,"RUNNING",null,null,0,1);
            if(source!=null && !mapper.sourceIsAuthor(work,conversation,source))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"来源必须是当前会话作者消息");
            mapper.insert(row);mapper.key(row,id);if(source!=null)mapper.bindSource(row,source);return new Start(row,true);
        });}
        if(!start.fresh())return result(start.row(),type);
        var row=start.row();active.get().push(row);
        try{
            T value=action.get();
            boundary.inWork(work,()->{mapper.complete(row,receipt(value),terminalStatus(value));if(releaseSource.test(value))mapper.releaseSource(row);return null;});
            return value;
        }catch(RuntimeException failure){
            // A committed receipt wins over response preparation failure. Never overwrite an uncertain commit.
            var stored=mapper.byId(work,conversation,row.id());
            if(stored.result()!=null)return result(stored,type);
            boundary.inWork(work,()->{
                mapper.fail(row,failureStatus(failure));
                if(stored.effects()==0)mapper.releaseSource(row);return null;
            });
            throw failure;
        }finally{active.get().pop();if(active.get().isEmpty())active.remove();}
    }
    /** Called at the actual domain commit, so a crash cannot leave a saved draft without its receipt. */
    @Override
    public <T>T checkpoint(T result){
        return checkpoint(result,false);
    }
    public <T>T checkpoint(T result,boolean releaseSource){
        if(!active.get().isEmpty()){
            if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("操作回执必须与业务写入使用同一事务");
            mapper.complete(active.get().peek(),receipt(result),terminalStatus(result));
            if(releaseSource)mapper.releaseSource(active.get().peek());
        }
        return result;
    }
    /** Mark all enclosing commands when any SQL effect commits. Rolled back with that same transaction. */
    public void effect(){
        var stack=active.get();if(stack.isEmpty()){active.remove();return;}
        for(var row:stack)mapper.effect(row);
    }
    @jakarta.annotation.PostConstruct void validateLimits(){if(maxKeys<=0||maxReceiptBytes<=0)throw new IllegalArgumentException("操作保存上限必须大于0");}
    public <T>T read(String kind,String work,String conversation,String id,Class<T> type){
        var row=mapper.find(work,conversation,kind,id);
        if(row==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"OPERATION_NOT_FOUND：没有这次操作记录");
        return result(row,type);
    }
    private void samePayload(OperationMapper.Row row,String payload){
        if(!json.readTree(row.payload()).equals(json.readTree(payload)))throw conflict("OPERATION_PAYLOAD_MISMATCH：操作标识或消息来源已绑定其他请求");
    }
    private <T>T result(OperationMapper.Row row,Class<T> type){
        if(row.contractVersion()!=1)throw conflict("OPERATION_CONTRACT_UNSUPPORTED：历史回执契约需要迁移，不能按当前模型重新执行");
        if(row.result()!=null)return json.readValue(row.result(),type);
        if("RUNNING".equals(row.status()))throw conflict("OPERATION_IN_PROGRESS：操作正在执行，请稍后查询");
        if("INTERRUPTED".equals(row.status()))throw conflict(row.effects()>0?"OPERATION_INTERRUPTED_AFTER_COMMIT：执行曾中断且已有保存，请核对内容和待答问题，不能自动重复执行":"OPERATION_INTERRUPTED：执行已中断，可用新操作标识重试");
        throw new ResponseStatusException(HttpStatus.valueOf(row.failureStatus()==null?500:row.failureStatus()),"OPERATION_FAILED：原操作失败；原标识不会重新调用模型，请核对当前状态");
    }
    private static ResponseStatusException conflict(String text){return new ResponseStatusException(HttpStatus.CONFLICT,text);}
    private String receipt(Object value){
        String encoded=json.writeValueAsString(value);
        if(encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>maxReceiptBytes)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"OPERATION_RECEIPT_CAPACITY：结果超过当前保存上限，未丢弃幂等依据");
        return encoded;
    }
    private static String terminalStatus(Object value){
        if(value instanceof com.shinianjava.application.requirement.change.RequirementChangeAnswerResult answer && answer.continuationError()!=null)return "PARTIAL";
        String outcome=value instanceof com.shinianjava.application.studio.StudioTurnResult turn?turn.outcome()
                :value instanceof com.shinianjava.application.publication.PublicationResult publication?publication.outcome()
                :value instanceof com.shinianjava.application.outline.proposal.OutlineProposalResponse proposal?proposal.outcome():null;
        return "PARTIAL".equals(outcome)?"PARTIAL":"FAILED".equals(outcome)?"FAILED":"SUCCEEDED";
    }
    private static int failureStatus(RuntimeException failure){
        if(failure instanceof ResponseStatusException status)return status.getStatusCode().value();
        if(failure instanceof com.shinianjava.llm.ModelCallException)return 502;
        if(failure instanceof com.shinianjava.application.publication.PublicationFailure status)return status.status();
        if(failure instanceof com.shinianjava.agent.harness.ToolRunFailure status)return status.status();
        return 500;
    }
}
