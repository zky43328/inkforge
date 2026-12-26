package com.shinianjava.application.memory;
import com.shinianjava.memory.story.*;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
@RestController @Profile("mysql")
@RequestMapping("/works/{workId}/story-memory")
public final class StoryMemoryController {
 private final ChapterMemoryService memory;
 public StoryMemoryController(ChapterMemoryService memory){this.memory=memory;}
 @GetMapping public StoryProjection read(@PathVariable String workId){return memory.story(workId);}
 @GetMapping("/characters/{characterId}") public StoryProjection.CharacterView character(@PathVariable String workId,@PathVariable String characterId){
  try{StoryDelta.requireId(characterId);}catch(IllegalArgumentException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"人物ID无效");}
  var result=memory.story(workId).forCharacter(characterId);
  if(result.characterId()==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"当前有效记忆中没有该人物");
  return result;
 }
}
