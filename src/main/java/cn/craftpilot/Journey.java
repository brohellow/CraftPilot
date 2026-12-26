package cn.craftpilot;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.storage.LevelResource;

/** A run belongs to one local save and one player. No seed, chunk files or account tokens are read. */
final class Journey {
    record Point(int x,int y,int z){
        Point(BlockPos p){this(p.getX(),p.getY(),p.getZ());}
        BlockPos pos(){return new BlockPos(x,y,z);}
    }
    record Event(long tick,String dimension,Point where,String detail){}
    transient RunRecorder recorder;
    int torchesPlaced;
    String lastAdvice="";
    int version=1,deaths,heading,failures,aiDecisions,aiFallbacks;
    long ticks;
    boolean stronghold,baseline,dragon,exitStarted,credits,finished,emptyStart;
    Point netherEntry,portal,death;
    record Crossing(String from,Point departure,String to,Point arrival,long tick){}
    List<Crossing> crossings=new ArrayList<>();
    transient Point departing;
    transient String gateDimension;
    void enter(String dim,BlockPos pos){
        departing=new Point(pos);gateDimension=dim;
    }
    void arrived(Minecraft m){
        if(departing==null)return;
        var dim=m.level.dimension().identifier().toString();
        if(!dim.equals(gateDimension)){
            crossings.add(new Crossing(gateDimension,departing,dim,new Point(m.player.blockPosition()),ticks));
            while(crossings.size()>64)crossings.removeFirst();
        }
        departing=null;
    }
    String deathWorld="",phase="准备出发",last="",dimension="",updated="";
    List<Event> events=new ArrayList<>();
    private transient Path file;
    static Path path(Minecraft m){
        if(!Sense.solo(m) || m.player==null)throw new IllegalStateException("需要单人世界");
        var root=m.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        String key=root+"|"+m.player.getUUID();
        try{key+="|"+Files.getAttribute(root,"creationTime");}catch(Exception ignored){}
        return Journal.HOME.resolve("runs").resolve(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8))+".json");
    }
    static Journey load(Minecraft m){
        Path f=path(m);
        try{
            Journey j;
            if(Files.exists(f)){
                if(Files.size(f)>512000)throw new IllegalArgumentException();
                j=Journal.JSON.fromJson(Files.readString(f),Journey.class);
                if(j==null||j.version!=1||j.events==null||j.events.size()>120||j.phase==null||j.last==null||j.dimension==null)
                    throw new IllegalArgumentException();
            }else{j=new Journey();j.emptyStart=m.player.getInventory().isEmpty();}
            j.file=f;
            return j;
        }catch(Exception ex){throw new IllegalStateException("通关记录损坏，原文件已保留");}
    }
    void event(Minecraft m,String note){
        last=note;
        if(recorder!=null)recorder.write(m,this,"event",note);
        var pos=m.player==null?null:new Point(m.player.blockPosition());
        events.add(new Event(ticks,dimension,pos,note));
        while(events.size()>100)events.removeFirst();
        save();
    }
    void save(){updated=Instant.now().toString();Journal.save(file,this);}
}
