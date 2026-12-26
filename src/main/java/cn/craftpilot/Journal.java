package cn.craftpilot;

import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Local, bounded skill library and world-specific project checkpoints. */
final class Journal {
    static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final Path HOME=FabricLoader.getInstance().getGameDir().resolve("CraftPilotMemory");
    static final Path SKILLS=HOME.resolve("skills.json");
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("CraftPilot-memory").factory());
    private static final List<Skill> skills=new ArrayList<>();
    private static boolean loaded;
    private static volatile boolean error;
    record Skill(String goal,List<Directive> steps,int runs,String time){}
    static boolean unhealthy(){return error;}
    static void init() throws IOException {
        if(loaded)return;
        Files.createDirectories(HOME.resolve("projects"));
        Files.createDirectories(HOME.resolve("lessons"));
        Path old=FabricLoader.getInstance().getConfigDir().resolve("craftpilot-memory.json");
        Path moves=HOME.resolve("observations.json");
        if(!Files.exists(moves)&&Files.isRegularFile(old))Files.copy(old,moves);
        if(Files.isRegularFile(SKILLS)){
            try{
                if(Files.size(SKILLS)>1_000_000)throw new IOException();
                for(var s:JSON.fromJson(Files.readString(SKILLS),Skill[].class)){
                    if(s!=null&&s.goal!=null&&s.steps!=null&&s.steps.size()<=16&&s.steps.stream().allMatch(Directive::valid))skills.add(s);
                }
            }catch(Exception ex){
                Files.copy(SKILLS,HOME.resolve("skills-unreadable-"+System.currentTimeMillis()+".json"));
            }
        }
        loaded=true;
    }
    static String world(Minecraft m){
        if(!Sense.solo(m))throw new IllegalStateException("长任务仅用于未开放局域网的单人世界");
        var server=m.getSingleplayerServer();
        String local=server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().toString()
            +"|"+m.level.dimension().identifier()+"|"+server.overworld().getSeed();
        return UUID.nameUUIDFromBytes(local.getBytes(StandardCharsets.UTF_8)).toString();
    }
    static Path project(String id){return HOME.resolve("projects").resolve(id);}
    static void save(Path file,Object data){
        String json=JSON.toJson(data);
        IO.execute(()->{
            try{
                Files.createDirectories(file.getParent());
                Path tmp=Files.createTempFile(file.getParent(),"writing-",".tmp");
                Files.writeString(tmp,json);
                try{Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
                catch(AtomicMoveNotSupportedException e){Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);}
            }catch(IOException e){error=true;Pilot.LOG.warning("无法保存本地记忆 "+file.getFileName());}
        });
    }
    static void append(Path file,String line){
        IO.execute(()->{
            try{
                Files.createDirectories(file.getParent());
                if(Files.isRegularFile(file)&&Files.size(file)>16L*1024*1024&&file.getFileName().toString().matches("[0-9]+-.*[.]jsonl")){
                    var segment=file.resolveSibling(file.getFileName().toString().replace(".jsonl","-part-"+System.nanoTime()+".jsonl"));
                    Files.move(file,segment);
                }
                Files.writeString(file,line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            }catch(IOException e){error=true;Pilot.LOG.warning("无法保存挑战记录");}
        });
    }
    static void flush(){try{IO.submit(()->{}).get(3,TimeUnit.SECONDS);}catch(Exception ex){error=true;}}
    static void learn(String goal,List<Directive> steps) {
        if(steps.isEmpty()||steps.stream().anyMatch(s->Set.of("station","trade","earn","care","village","haul","target","machine","ride","gear","waypoint").contains(s.op())))return;
        var old=exact(goal);
        skills.removeIf(s->s.goal.equals(goal));
        skills.add(new Skill(goal,List.copyOf(steps),old==null?1:old.runs+1,Instant.now().toString()));
        while(skills.size()>100)skills.removeFirst();
        save(SKILLS,skills);
    }
    private static Skill disabled;
    static List<Skill> library(){return List.copyOf(skills.reversed());}
    static void disable(Skill s){disabled=s;skills.remove(s);save(SKILLS,skills);}
    static void restore(){if(disabled!=null&&exact(disabled.goal)==null){skills.add(disabled);disabled=null;save(SKILLS,skills);}}
    static Skill exact(String goal){return skills.stream().filter(s->s.goal.equals(goal)).findFirst().orElse(null);}
    static List<List<Directive>> related(String goal){
        return skills.reversed().stream().filter(s->s.steps.stream().anyMatch(d->d.relevant(goal))).limit(2).map(Skill::steps).toList();
    }
    record Lesson(String task,List<Directive> plan,int verifiedSteps,String result,String updated){}
    private static final Map<String,List<Lesson>> cases=new HashMap<>();
    private static List<Lesson> lessons(String world){
        return cases.computeIfAbsent(world,k->{
            Path file=HOME.resolve("lessons").resolve(k+".json");
            var out=new ArrayList<Lesson>();
            try{
                if(Files.isRegularFile(file)&&Files.size(file)<500000){
                    var arr=JSON.fromJson(Files.readString(file),Lesson[].class);
                    for(var entry:arr)if(entry!=null&&entry.task!=null&&entry.result!=null)out.add(entry);
                }
            }catch(Exception ignored){}
            return out;
        });
    }
    static List<String> feedback(String world,String goal){
        return lessons(world).reversed().stream().filter(l->goal.equals(l.task)&&l.plan!=null&&l.verifiedSteps<l.plan.size())
            .limit(2).map(l->"failed after "+l.verifiedSteps+" steps: "+l.result).toList();
    }
    static void note(String world,String goal,List<Directive> steps,int finished,String reason){
        var recent=lessons(world);
        recent.add(new Lesson(goal,List.copyOf(steps),finished,reason,Instant.now().toString()));
        while(recent.size()>64)recent.removeFirst();
        save(HOME.resolve("lessons").resolve(world+".json"),recent);
    }
}
