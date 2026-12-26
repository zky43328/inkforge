package com.shinianjava.writing.requirement.storage;
import com.shinianjava.writing.requirement.WorkRequirement;
import com.shinianjava.memory.DecisionTimeline;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface RequirementMapper {
    long version(@Param("work") String work);
    List<WorkRequirement> items(@Param("work") String work,@Param("version") long version);
    List<HistoryRow> history(@Param("work") String work, @Param("key") String key,
            @Param("throughVersion") long throughVersion, @Param("limit") int limit);

    record HistoryRow(long version, String previousValue, String value, String conversationId,
                      int confirmationIndex, String confirmationText, Integer proposalIndex, String proposalText) {
        DecisionTimeline.Change change() {
            var confirmation = new DecisionTimeline.Evidence(conversationId, confirmationIndex, confirmationText);
            var proposal = proposalIndex == null ? null : new DecisionTimeline.Evidence(conversationId, proposalIndex, proposalText);
            return new DecisionTimeline.Change(version, previousValue, value, proposal, confirmation);
        }
    }

    void snapshot(@Param("work") String work,@Param("version") long version);
    void item(@Param("version") long version,@Param("item") WorkRequirement item);
    void moveHead(@Param("work") String work,@Param("version") long version);
}
