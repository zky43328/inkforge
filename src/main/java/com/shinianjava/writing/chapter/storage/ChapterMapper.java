package com.shinianjava.writing.chapter.storage;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface ChapterMapper {
    record Head(String workId,String id,int position,Integer acceptedVersion,Integer pendingVersion) {}
    record Row(String workId,String chapterId,int version,String title,String content,String changeKind,
            Integer baseVersion,Integer restoredFromVersion,String sourceConversationId,int sourceMessageIndex,
            int outlineVersion,long requirementVersion,long selectionRevision,String precedingJson,String modelJson,String evidenceJson) {}
    long revision(@Param("work") String work);
    List<Head> heads(@Param("work") String work);
    List<Row> versions(@Param("work") String work);
    void insertHead(Head head);
    void insertVersion(Row version);
    void pending(@Param("work") String work,@Param("chapter") String chapter,@Param("version") int version);
    void adopt(@Param("work") String work,@Param("chapter") String chapter,@Param("version") int version);
    void increase(@Param("work") String work);
}
