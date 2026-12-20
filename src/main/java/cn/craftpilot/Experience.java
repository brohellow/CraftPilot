package cn.craftpilot;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

// Local rolling memory of measured outcomes. No usernames, world identifiers, prompts or chat.
final class Experience {
    private static final Gson JSON=new Gson();
    private static final ExecutorService WRITER=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
    private final Path file;
    private final List<Entry> recent=new ArrayList<>();
    record Entry(String context,Action action,String outcome){}
    Experience(Path path){
        file=path;
        try{
            if(Files.isRegularFile(path) && Files.size(path)<131072){
                var data=JSON.fromJson(Files.readString(path),Entry[].class);
                for(var e:data)if(e!=null && e.context()!=null && e.outcome()!=null && e.action()!=null)recent.add(e);
            }
        }catch(Exception ignored){}
    }
    void add(String context,Action a,String outcome){
        recent.add(new Entry(context,a,outcome));
        while(recent.size()>96)recent.removeFirst();
        String content=JSON.toJson(recent);
        WRITER.execute(()->{
            try{
                Path tmp=Files.createTempFile(file.getParent(),"pilot-",".tmp");
                Files.writeString(tmp,content);Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);
            }catch(Exception e){Pilot.LOG.warning("Unable to save CraftPilot memory");}
        });
    }
    JsonElement recall(String context){
        var result=new ArrayList<Entry>();
        for(var e:recent.reversed()){
            if(!context.equals(e.context()))continue;
            if(result.stream().noneMatch(x->x.action().op().equals(e.action().op())))result.add(e);
            if(result.size()>=3)break;
        }
        return JSON.toJsonTree(result);
    }
}
