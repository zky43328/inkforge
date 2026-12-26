package com.shinianjava.memory.conversation;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository @Profile("!mysql")
public class InMemoryConversationDigestStore implements ConversationDigestStore {
    private record Key(String work,String conversation,int from,int through,String protocol){}
    private final Map<Key,ConversationDigest> data=new LinkedHashMap<>();
    public synchronized List<ConversationDigest> list(String work,String conversation) {
        return data.values().stream().filter(d->d.workId().equals(work)&&d.conversationId().equals(conversation))
                .sorted(Comparator.comparingInt(ConversationDigest::fromIndex)).toList();
    }
    public synchronized ConversationDigest append(ConversationDigest digest) {
        var key=new Key(digest.workId(),digest.conversationId(),digest.fromIndex(),digest.throughIndex(),digest.promptVersion());
        var old=data.get(key);
        if(old!=null) {
            if(!old.sourceHash().equals(digest.sourceHash()))throw new IllegalStateException("摘要来源已变化");
            return old;
        }
        data.put(key,digest);return digest;
    }
}
