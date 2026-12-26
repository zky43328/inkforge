package com.shinianjava.memory.conversation;

import com.shinianjava.conversation.model.ChatMessage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** Derived discussion notes. Neither a formal requirement nor evidence authorizing a new operation. */
public record ConversationDigest(String workId, String conversationId, int fromIndex, int throughIndex,
        String sourceHash, String promptVersion, String model, List<Item> items) {
    public enum Kind { AUTHOR_INTENT, AUTHOR_FEEDBACK, ASSISTANT_SUGGESTION, OPEN_QUESTION, PAUSE }
    public record Evidence(int messageIndex, String quote) {
        public Evidence {
            if(messageIndex<0 || quote==null || quote.isBlank() || quote.length()>1000)
                throw new IllegalArgumentException("摘要来源无效");
        }
    }
    public record Item(Kind kind, String text, List<Evidence> evidence) {
        public Item {
            evidence=List.copyOf(evidence);
            if(kind==null || text==null || text.isBlank() || text.length()>1000 || evidence.isEmpty() || evidence.size()>3)
                throw new IllegalArgumentException("摘要条目无效");
        }
    }
    public ConversationDigest {
        items=List.copyOf(items);
        if(workId==null || workId.isBlank() || conversationId==null || conversationId.isBlank()
                || fromIndex<0 || throughIndex<=fromIndex || sourceHash==null || !sourceHash.matches("[0-9a-f]{64}")
                || promptVersion==null || !promptVersion.matches("[A-Za-z0-9._+-]{1,96}")
                || model==null || model.isBlank() || model.length()>200 || items.size()>12)
            throw new IllegalArgumentException("摘要范围或元数据无效");
        for(var item:items)for(var source:item.evidence())
            if(source.messageIndex()<fromIndex || source.messageIndex()>=throughIndex)
                throw new IllegalArgumentException("摘要引用越过覆盖范围");
    }
    public boolean matches(List<ChatMessage> originals) {
        if(throughIndex>originals.size() || !sourceHash.equals(hash(originals,fromIndex,throughIndex)))return false;
        for(var item:items)for(var source:item.evidence()) {
            var message=originals.get(source.messageIndex());
            if(!message.content().contains(source.quote()))return false;
            if(Set.of(Kind.AUTHOR_INTENT,Kind.AUTHOR_FEEDBACK,Kind.PAUSE).contains(item.kind()) && !"user".equals(message.role()))return false;
            if(item.kind()==Kind.ASSISTANT_SUGGESTION && !"assistant".equals(message.role()))return false;
        }
        return true;
    }
    public static String hash(List<ChatMessage> originals,int from,int through) {
        if(from<0 || through<from || through>originals.size())throw new IllegalArgumentException("消息范围无效");
        try {
            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
            out.writeInt(from);out.writeInt(through);
            for(var message:originals.subList(from,through))for(String value:List.of(message.role(),message.content())) {
                byte[] raw=value.getBytes(StandardCharsets.UTF_8);out.writeInt(raw.length);out.write(raw);
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch(java.io.IOException | java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
}
