package com.shinianjava.application.persistence;
import javax.sql.DataSource;
import java.sql.Connection;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import jakarta.annotation.PreDestroy;

/** One backend owns this database runtime. MySQL releases the session lock on process death. */
@EnableScheduling
@Component @Profile("mysql")
public class MySqlRuntimeLease {
    private final Connection connection;
    public MySqlRuntimeLease(DataSource dataSource,OperationMapper mapper,com.shinianjava.memory.chapter.storage.ChapterMemoryMapper chapterMemory) throws Exception {
        connection=dataSource.getConnection();
        try(var statement=connection.prepareStatement("SELECT GET_LOCK(CONCAT(DATABASE(),':shinian-runtime'),0)")){
            try(var result=statement.executeQuery()){
                if(!result.next()||result.getInt(1)!=1)throw new IllegalStateException("此数据库已有拾念后端运行，不能同时接管恢复状态");
            }
            mapper.recover();mapper.releaseInterruptedSources();
            chapterMemory.recoverAttempts();chapterMemory.recoverTasks();
        }catch(Exception failure){connection.close();throw failure;}
    }
    // This connection stays checked out for the life of the process, so pool keepalive cannot reach it.
    // Check ownership on the same session even when no author is writing. Never reacquire a lost lease here.
    @Scheduled(fixedDelayString = "${storage.runtime-lease.check-interval-ms:60000}")
    public synchronized void requireAlive(){
        try(var statement=connection.prepareStatement("SELECT IS_USED_LOCK(CONCAT(DATABASE(),':shinian-runtime'))=CONNECTION_ID()")){
            try(var result=statement.executeQuery()){
                if(!result.next()||!result.getBoolean(1))throw new IllegalStateException("数据库运行权已丢失，请停止当前请求并核对操作记录");
            }
        }catch(java.sql.SQLException failure){throw new IllegalStateException("无法确认数据库运行权",failure);}
    }
    @PreDestroy public void close() throws Exception {
        try(var statement=connection.prepareStatement("SELECT RELEASE_LOCK(CONCAT(DATABASE(),':shinian-runtime'))")){statement.execute();}
        finally{connection.close();}
    }
}
