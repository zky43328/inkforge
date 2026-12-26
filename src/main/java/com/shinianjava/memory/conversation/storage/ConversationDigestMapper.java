package com.shinianjava.memory.conversation.storage;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface ConversationDigestMapper {
 record Row(String work,String conversation,int from,int through,String hash,String protocol,String model,String items){}
 List<Row> list(@Param("work") String work,@Param("conversation") String conversation);
 void insert(Row row);
}
