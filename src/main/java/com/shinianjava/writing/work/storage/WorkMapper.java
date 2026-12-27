package com.shinianjava.writing.work.storage;

import com.shinianjava.writing.work.Work;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface WorkMapper {
    Work get(@Param("id") String id);
    List<Work> list();
    void insert(Work work);
    void insertInitialRequirements(@Param("id") String id);
    void insertHead(@Param("id") String id);
    String lock(@Param("id") String id);
    void touch(@Param("id") String id);
    void softDelete(@Param("id") String id);
}
