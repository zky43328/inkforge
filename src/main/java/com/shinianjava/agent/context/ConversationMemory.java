package com.shinianjava.agent.context;

import com.shinianjava.conversation.model.ChatMessage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import com.shinianjava.memory.conversation.ConversationDigest;
import java.util.Comparator;

/** A derived view of immutable original messages, never a new source of execution authority. */
public final class ConversationMemory {
    public static final int MAX_RECENT_MESSAGES = 8;
    public static final int MAX_RECENT_BYTES = 24576;
    public static final int MAX_SUMMARY_BYTES = 12288;
    public record Entry(int messageIndex, ChatMessage message) {}
    /** Half-open original message indexes. */
    public record Range(int fromIndex,int throughIndex) {}
    public record Window(int currentAuthorMessageIndex, int totalMessages, int archivedBeforeIndex,
                         List<Entry> recent,List<ConversationDigest> summaries,List<Range> gaps,String summaryStatus) {
        public Window { recent=List.copyOf(recent);summaries=List.copyOf(summaries);gaps=List.copyOf(gaps); }
    }
    private ConversationMemory() {}

    public static Window window(List<ChatMessage> messages) {
        return window(messages,List.of(),"NOT_PREPARED");
    }
    public static Window window(List<ChatMessage> messages,List<ConversationDigest> digests,String status) {
        if(messages==null || messages.isEmpty() || !"user".equals(messages.get(messages.size()-1).role()))
            throw new IllegalArgumentException("记忆输入必须以本轮作者原话结束");
        int current=messages.size()-1, start=current, bytes=0;
        while(start>0 && current-start<MAX_RECENT_MESSAGES) {
            int next=messages.get(start-1).content().getBytes(StandardCharsets.UTF_8).length;
            if(next>MAX_RECENT_BYTES-bytes) break;
            bytes+=next; start--;
        }
        var recent=new ArrayList<Entry>();
        for(int i=start;i<current;i++) recent.add(new Entry(i,messages.get(i)));
        var summaries=new ArrayList<ConversationDigest>();
        int bytesUsed=0;
        var json=new tools.jackson.databind.ObjectMapper();
        // Keep recent segments when the summary budget is exceeded; missing older ranges remain explicit.
        for(var digest:digests.stream().sorted(Comparator.comparingInt(ConversationDigest::fromIndex).reversed()).toList()) {
            if(digest.throughIndex()>start || !digest.matches(messages))continue;
            if(summaries.stream().anyMatch(d->d.fromIndex()<digest.throughIndex() && digest.fromIndex()<d.throughIndex()))continue;
            int size=json.writeValueAsBytes(digest).length;
            if(size>MAX_SUMMARY_BYTES-bytesUsed)continue;
            bytesUsed+=size;summaries.add(digest);
        }
        summaries.sort(Comparator.comparingInt(ConversationDigest::fromIndex));
        var gaps=new ArrayList<Range>();int cursor=0;
        for(var digest:summaries) {
            if(digest.fromIndex()>cursor)gaps.add(new Range(cursor,digest.fromIndex()));
            cursor=digest.throughIndex();
        }
        if(cursor<start)gaps.add(new Range(cursor,start));
        return new Window(current,messages.size(),start,recent,summaries,gaps,status);
    }
}
