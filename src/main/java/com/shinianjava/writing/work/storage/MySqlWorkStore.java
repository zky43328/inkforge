package com.shinianjava.writing.work.storage;
import com.shinianjava.writing.work.Work;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;
@Service @Profile("mysql")
public class MySqlWorkStore implements WorkRepository {
    private final WorkMapper mapper;
    public MySqlWorkStore(WorkMapper mapper){this.mapper=mapper;}
    public Work get(String id){return mapper.get(id);}
    public List<Work> list(){return mapper.list();}
    @Transactional(rollbackFor=Exception.class)
    public Work create(String idea){
        Work work=new Work(UUID.randomUUID().toString(),idea);
        mapper.insert(work);mapper.insertInitialRequirements(work.id());mapper.insertHead(work.id());
        return work;
    }
    public void delete(String id){ mapper.softDelete(id); }
}
