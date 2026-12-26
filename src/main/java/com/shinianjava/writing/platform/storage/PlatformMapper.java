package com.shinianjava.writing.platform.storage;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface PlatformMapper {
    record Row(String workId,long revision,String platformId,String profileId,int outlineVersion,long requirementVersion,String mode,String conversation,Integer source,String operation,String skillJson){}
    List<Row> history(@Param("work")String work);
    void insert(Row row);
    void moveHead(@Param("work")String work,@Param("revision")long revision);
}
