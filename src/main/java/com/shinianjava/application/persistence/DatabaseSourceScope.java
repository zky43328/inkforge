package com.shinianjava.application.persistence;
import java.util.function.Supplier;
/** Explicit provenance carried only across a short guarded commit, never inferred from latest conversation. */
public final class DatabaseSourceScope {
    public record Source(String work,String conversation){}
    private static final ThreadLocal<Source> CURRENT=new ThreadLocal<>();
    private DatabaseSourceScope(){}
    public static Source current(){return CURRENT.get();}
    public static <T>T with(String work,String conversation,Supplier<T> commit){
        Source previous=CURRENT.get();CURRENT.set(new Source(work,conversation));
        try{return commit.get();}finally{if(previous==null)CURRENT.remove();else CURRENT.set(previous);}
    }
}
