package com.shinianjava.agent.context;

import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChapterMemoryTest {
    WritingContext context(long requirementVersion) {
        var selection=mock(PlatformSelection.class);when(selection.revision()).thenReturn(1L);
        return new WritingContext("PREPARED",new Work("w","灵感"),new OutlineVersion("w",1,"采用大纲",OutlineVersionStatus.ACCEPTED,0),
                new WorkRequirementSnapshot("w",requirementVersion,List.of()),selection,null,
                new WritingContext.Basis("w",1,requirementVersion,1,null));
    }
    Version version(int n,String text) {
        return new Version("w","c",n,"标题",text,"GENERATE",null,null,"conversation",2,new Basis(1,0,1,List.of()),null);
    }
    @Test void onlyAdoptedReferencesEnterFormalMemoryAndSourcesSurviveReconstruction() {
        var library=new Library(3,List.of(new Document("w","c",1,2,3,List.of(version(1,"旧稿"),version(2,"采用稿"),version(3,"待审建议")))));
        var memory=ChapterMemory.from(context(0),library);
        assertEquals(1,memory.adoptedChapters().size());assertEquals(2,memory.adoptedChapters().get(0).version());
        assertTrue(memory.adoptedChapters().get(0).currentBasis());
        assertEquals("conversation",memory.adoptedChapters().get(0).sourceConversationId());
        assertEquals(2,memory.adoptedChapters().get(0).sourceMessageIndex());
        assertEquals(memory,ChapterMemory.from(context(0),library));
        assertFalse(new ObjectMapper().writeValueAsString(memory).contains("待审建议"));
    }
    @Test void changedFormalRequirementsInvalidateOldChapterMemory() {
        var library=new Library(2,List.of(new Document("w","c",1,2,null,List.of(version(2,"采用稿")))));
        assertFalse(ChapterMemory.from(context(1),library).adoptedChapters().get(0).currentBasis());
    }
    @Test void pendingOnlyChapterIsNeverPromotedToFormalMemory() {
        assertTrue(ChapterMemory.from(context(0),new Library(1,List.of(new Document("w","c",1,null,1,List.of(version(1,"待审")))))).adoptedChapters().isEmpty());
    }
    @Test void anotherWorksChaptersAreRejected() {
        assertThrows(IllegalArgumentException.class,()->ChapterMemory.from(context(0),new Library(1,List.of(new Document("other","c",1,null,1,List.of())))));
    }
}
