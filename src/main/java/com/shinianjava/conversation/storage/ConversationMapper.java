package com.shinianjava.conversation.storage;
import com.shinianjava.conversation.model.*;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;
@Mapper
public interface ConversationMapper {
    Conversation find(@Param("work") String work,@Param("conversation") String conversation);
    List<Conversation> list(@Param("work") String work);
    void insert(@Param("work") String work,@Param("conversation") String conversation);
    Integer lockCount(@Param("work") String work,@Param("conversation") String conversation);
    List<ChatMessage> messages(@Param("work") String work,@Param("conversation") String conversation);
    void append(@Param("work") String work,@Param("conversation") String conversation,@Param("index") int index,@Param("role") String role,@Param("content") String content);
    void increaseCount(@Param("work") String work,@Param("conversation") String conversation);
    void softDelete(@Param("work") String work,@Param("conversation") String conversation);
}
