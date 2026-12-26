package com.shinianjava.application.requirement.change;

import java.util.List;
import com.shinianjava.application.discussion.creation.CreativeTurnDecision.Evidence;

public record RequirementAnswerDecision(Action action,String reason,String reply,List<Evidence> evidence){
    public enum Action{CONFIRM,DECLINE,CLARIFY}
    public RequirementAnswerDecision{evidence=List.copyOf(evidence);}
}
