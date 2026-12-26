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
    List<Point> netherTrail=new ArrayList<>();
    List<Point> fortressSites=new ArrayList<>();
    Point netherGate;
    transient Point departing;
    void rememberNether(Minecraft m){
        if(m.level.dimension()!=net.minecraft.world.level.Level.NETHER||!m.player.onGround()||m.player.isOnFire()||m.player.isInLava())return;
        var q=m.player.blockPosition();
        if(netherGate==null&&netherEntry!=null&&q.distSqr(netherEntry.pos())<=64){
            var portal=GateRoute.linkedPortal(m,netherEntry.pos());
            if(portal!=null){netherGate=new Point(portal);Atlas.mark(m,"返程门",portal,true);}
        }
        if(!netherTrail.isEmpty()&&netherTrail.getLast().pos().distSqr(q)<25)return;
        if(!Recovery.safe(m,q))return;
        for(int i=netherTrail.size()-1;i>=0;i--)if(netherTrail.get(i).pos().distSqr(q)<16){
            netherTrail.subList(i+1,netherTrail.size()).clear();return;
        }
        if(netherTrail.size()<512)netherTrail.add(new Point(q));
    }
    void fortress(Minecraft m,BlockPos q){
        if(q==null||fortressSites.stream().anyMatch(r->r.pos().equals(q)))return;
        if(fortressSites.size()>=64)fortressSites.removeFirst();
        fortressSites.add(new Point(q));Atlas.mark(m,"要塞线索"+fortressSites.size(),q,true);
        event(m,"记录要塞线索，已复核返程路标 "+netherTrail.size());
    }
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
    private static java.lang.ref.WeakReference<Object> lastServer=new java.lang.ref.WeakReference<>(null);
    private static UUID lastUser;
    private static Path lastPath;
    static Path path(Minecraft m){
        if(!Sense.solo(m) || m.player==null)throw new IllegalStateException("需要单人世界");
        if(lastServer.get()==m.getSingleplayerServer()&&m.player.getUUID().equals(lastUser)&&lastPath!=null)return lastPath;
        var root=m.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        String key=root+"|"+m.player.getUUID();
        try{key+="|"+Files.getAttribute(root,"creationTime");}catch(Exception ignored){}
        lastServer=new java.lang.ref.WeakReference<>(m.getSingleplayerServer());lastUser=m.player.getUUID();
        lastPath=Journal.HOME.resolve("runs").resolve(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8))+".json");return lastPath;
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
            if(j.netherTrail==null)j.netherTrail=new ArrayList<>();
            if(j.fortressSites==null)j.fortressSites=new ArrayList<>();
            if(j.crossings==null)j.crossings=new ArrayList<>();
            if(j.netherTrail.size()>512||j.fortressSites.size()>64||j.crossings.size()>64)throw new IllegalStateException("过多路线记录");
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
