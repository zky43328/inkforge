package com.shinianjava.memory.chapter;
import java.util.List;
public interface MemoryCorrectionStore {
 MemoryCorrection pending(String work,String conversation);
 MemoryCorrection find(String work,String id);
 List<MemoryCorrection> list(String work,int offset,int limit);
 void insert(MemoryCorrection proposal);
 void decide(String work,String id,String state,int decisionSource);
 void supersedeNote(MemoryCorrection proposal);
 void invalidateFrom(String work,int position,String exceptId);
}
