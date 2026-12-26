package com.shinianjava.memory.chapter.storage;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface MemoryCorrectionMapper {
 record Row(String work,String id,String conversation,String operation,String chapter,int version,int position,String sourceHash,
 long revision,String memoryHash,int source,int review,String note,String reviewText,String beforeJson,String afterJson,String state,Integer decision){}
 Row pending(@Param("work") String work,@Param("conversation") String conversation);
 Row find(@Param("work") String work,@Param("id") String id);
 List<Row> list(@Param("work") String work,@Param("offset") int offset,@Param("limit") int limit);
 void insert(Row row);
 int decide(@Param("work") String work,@Param("id") String id,@Param("state") String state,@Param("source") int source);
 void supersedeNote(com.shinianjava.memory.chapter.MemoryCorrection proposal);
 void invalidateFrom(@Param("work") String work,@Param("position") int position,@Param("exceptId") String exceptId);
}
