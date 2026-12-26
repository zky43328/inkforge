package com.shinianjava.application.memory;
import com.shinianjava.llm.ModelCompletion;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
/** Migrates fixed test responses to the new wire contract; never used in production. */
final class EvidenceWireFixtures {
 static final JsonMapper JSON=new JsonMapper();
 static ModelCompletion completion(Version source,String legacy){return new ModelCompletion(currentWire(source,legacy),"stop",false);}
 static String currentWire(Version source,String legacy){
  var root=(ObjectNode)JSON.readTree(wire(source,legacy));root.put("schemaVersion","chapter-digest-evidence-v2");((ObjectNode)root.path("story")).putArray("retractions");
  return JSON.writeValueAsString(root);
 }
 static String wire(Version source,String legacy){
  var root=(ObjectNode)JSON.readTree(legacy);root.put("schemaVersion","chapter-digest-evidence-v1");
  var anchors=new ChapterEvidenceCatalog(source).segments();
  for(JsonNode rows:List.of(root.path("items"),root.path("story").path("characters"),root.path("story").path("facts")))for(var row:rows){
   var obj=(ObjectNode)row;var quotes=obj.remove("quotes");var ids=obj.putArray("evidenceIds");var selected=new LinkedHashSet<String>();
   for(var quote:quotes){String text=quote.asString();int start=source.content().indexOf(text);if(start<0)throw new IllegalArgumentException("Bad fixed quote");
    for(var a:anchors)if(a.start()<start+text.length()&&a.end()>start)selected.add(a.id());}
   selected.forEach(ids::add);
  }
  return JSON.writeValueAsString(root);
 }
 static String example(Version source,JsonNode sample){return JSON.writeValueAsString(sample.path("output")).replace("example:1",new ChapterEvidenceCatalog(source).segments().get(0).id());}
}
