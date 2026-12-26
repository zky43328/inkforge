package com.shinianjava.application.persistence;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface WorkflowMapper {
    record RequirementRow(String work,String conversation,String id,long version,int source,int questionIndex,boolean closed,String status,int expectedCount,Integer target,Long confirmedVersion,Integer confirmedSource,String state){}
    record ClarificationRow(String work,String conversation,String id,int version,String status,long requirementVersion,int expectedCount,int source,int original,Integer answer,String state){}
    void requirement(RequirementRow row);
    String requirementState(@Param("work")String work,@Param("conversation")String conversation,@Param("id")String id);
    List<String> openRequirements(@Param("work")String work,@Param("conversation")String conversation);
    void clarification(ClarificationRow row);
    String clarificationState(@Param("work")String work,@Param("conversation")String conversation,@Param("id")String id);
    List<String> waitingClarifications(@Param("work")String work,@Param("conversation")String conversation);
    void workflow(@Param("work")String work,@Param("conversation")String conversation,@Param("state")String state,@Param("question")String question,@Param("clarification")String clarification,@Param("continuation")String continuation);
    void requirementPointer(@Param("row")RequirementRow row,@Param("question")String question,@Param("continuation")String continuation);
    void clearRequirementPointer(RequirementRow row);
    void clarificationPointer(ClarificationRow row);
    void clearClarificationPointer(ClarificationRow row);
    String workflowState(@Param("work")String work,@Param("conversation")String conversation);
}
