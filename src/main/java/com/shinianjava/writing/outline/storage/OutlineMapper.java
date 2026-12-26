package com.shinianjava.writing.outline.storage;
import com.shinianjava.writing.outline.OutlineVersion;
import org.apache.ibatis.annotations.*;
import java.util.List;
@Mapper
public interface OutlineMapper {
    List<OutlineVersion> history(@Param("work")String work);
    OutlineVersion accepted(@Param("work")String work);
    OutlineVersion pending(@Param("work")String work);
    void insert(@Param("outline")OutlineVersion outline,@Param("conversation")String conversation,@Param("requirements")long requirements,@Param("base")Integer base);
    void pendingHead(@Param("work")String work,@Param("version")int version);
    void supersede(@Param("work")String work);
    void accept(@Param("work")String work,@Param("version")int version);
    void acceptedHead(@Param("work")String work,@Param("version")int version);
}
