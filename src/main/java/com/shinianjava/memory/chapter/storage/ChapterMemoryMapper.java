package com.shinianjava.memory.chapter.storage;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface ChapterMemoryMapper {
 record Row(String work,String chapter,int version,String protocol,int position,String hash,String state,int attempts,String token,String digest,String failure){}
 List<Row> list(@Param("work") String work);
 void enqueue(Row row);
 void invalidateTasks(@Param("work") String work,@Param("position") int position,@Param("structuredOnly") boolean structuredOnly);
 int correctNote(@Param("task") Row task,@Param("digest") String digest);
 int correct(@Param("task") Row task,@Param("digest") String digest);
 void invalidateAttempts(@Param("work") String work,@Param("position") int position,@Param("structuredOnly") boolean structuredOnly);
 int hasOperation(@Param("task") Row task,@Param("operation") String operation);
 int claim(@Param("task") Row task,@Param("token") String token,@Param("retry") boolean retry);
 void attempt(@Param("task") Row task,@Param("operation") String operation,@Param("token") String token);
 int finish(@Param("task") Row task,@Param("state") String state,@Param("digest") String digest,@Param("failure") String failure);
 void finishAttempt(@Param("task") Row task,@Param("state") String state,@Param("failure") String failure);
 void recoverTasks();
 void recoverAttempts();
}
