package com.shinianjava.application.persistence;
import org.apache.ibatis.annotations.*;
@Mapper
public interface OperationMapper {
    record Row(String work,String conversation,String id,String kind,String payload,String status,String result,Integer failureStatus,int effects,int contractVersion){}
    Row find(@Param("work")String work,@Param("conversation")String conversation,@Param("kind")String kind,@Param("client")String client);
    Row source(@Param("work")String work,@Param("conversation")String conversation,@Param("kind")String kind,@Param("source")int source);
    Row byId(@Param("work")String work,@Param("conversation")String conversation,@Param("id")String id);
    boolean sourceIsAuthor(@Param("work")String work,@Param("conversation")String conversation,@Param("source")int source);
    long keyCount(@Param("kind")String kind);
    void insert(Row row);
    void key(@Param("row")Row row,@Param("client")String client);
    void bindSource(@Param("row")Row row,@Param("source")int source);
    void complete(@Param("row")Row row,@Param("result")String result,@Param("status")String status);
    void fail(@Param("row")Row row,@Param("status")int status);
    void releaseSource(Row row);
    void effect(Row row);
    void recover();
    void releaseInterruptedSources();
}
