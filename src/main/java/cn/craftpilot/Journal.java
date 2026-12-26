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
    private static java.lang.ref.WeakReference<Object> lastLevel=new java.lang.ref.WeakReference<>(null);
    private static String lastId,lastSave;
    static String saveId(Minecraft m){world(m);return lastSave;}
    static String world(Minecraft m){
        if(!Sense.solo(m))throw new IllegalStateException("长任务仅用于未开放局域网的单人世界");
        if(m.level==null)throw new IllegalStateException("等待世界载入");
        if(lastLevel.get()==m.level&&lastId!=null)return lastId;
        var server=m.getSingleplayerServer();
        String local=server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().toString()
            +"|"+m.level.dimension().identifier()+"|"+server.overworld().getSeed();
        lastSave=UUID.nameUUIDFromBytes((server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()+"|"+server.overworld().getSeed()).getBytes(StandardCharsets.UTF_8)).toString();
        lastId=UUID.nameUUIDFromBytes(local.getBytes(StandardCharsets.UTF_8)).toString();
        lastLevel=new java.lang.ref.WeakReference<>(m.level);return lastId;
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
        if(steps.isEmpty()||steps.stream().anyMatch(s->Set.of("station","trade","earn","care","village","haul","target","machine","supply","ride","gear","waypoint").contains(s.op())))return;
        var old=exact(goal);
        if(old==null||!old.steps.equals(steps)){
            var existing=candidates().stream().filter(s->s.goal.equals(goal)&&s.steps.equals(steps)).findFirst().orElse(null);
            proposals.removeIf(s->s.goal.equals(goal));proposals.add(new Skill(goal,List.copyOf(steps),existing==null?1:existing.runs+1,Instant.now().toString()));
            while(proposals.size()>100)proposals.removeFirst();save(CANDIDATES,proposals);return;
        }
        skills.removeIf(s->s.goal.equals(goal));
        skills.add(new Skill(goal,List.copyOf(steps),old==null?1:old.runs+1,Instant.now().toString()));
        while(skills.size()>100)skills.removeFirst();
        save(SKILLS,skills);
    }
    private static final List<Skill> proposals=new ArrayList<>();
    private static final Path CANDIDATES=HOME.resolve("skill-proposals.json");
    private static boolean loadedProposals;
    static List<Skill> candidates(){
        if(!loadedProposals){
            if(Files.isRegularFile(CANDIDATES))try{
                if(Files.size(CANDIDATES)>2_000_000)throw new IOException();
                for(var s:JSON.fromJson(Files.readString(CANDIDATES),Skill[].class))if(s!=null&&s.goal!=null&&s.steps!=null&&!s.steps.isEmpty()
                    &&s.steps.size()<=16&&s.steps.stream().allMatch(Directive::valid)&&proposals.size()<100)proposals.add(s);
            }catch(Exception e){throw new IllegalStateException("候选技能文件无法读取");}
            loadedProposals=true;
        }
        return List.copyOf(proposals.reversed());
    }
    static void review(Skill candidate,boolean approve){
        if(!candidates().contains(candidate))throw new IllegalStateException("候选已更新");
        if(approve){
            if(candidate.runs<2)throw new IllegalStateException("同方案至少完成两次后开放保存");
            var old=exact(candidate.goal);if(old!=null)archive(old);
            skills.removeIf(s->s.goal.equals(candidate.goal));skills.add(candidate);
            while(skills.size()>100)skills.removeFirst();save(SKILLS,skills);
        }
        proposals.remove(candidate);save(CANDIDATES,proposals);
    }
    private static final List<Skill> versions=new ArrayList<>();
    private static final Path HISTORY=HOME.resolve("skills-versions.json");
    private static boolean loadedVersions;
    static List<Skill> versions(){
        if(!loadedVersions){
            if(Files.isRegularFile(HISTORY))try{
                if(Files.size(HISTORY)>2_000_000)throw new IOException();
                for(var s:JSON.fromJson(Files.readString(HISTORY),Skill[].class))
                    if(s!=null&&s.goal!=null&&s.steps!=null&&!s.steps.isEmpty()&&s.steps.size()<=16&&s.steps.stream().allMatch(Directive::valid)&&versions.size()<100)versions.add(s);
            }catch(Exception e){throw new IllegalStateException("技能历史无法读取，已保留原件");}
            loadedVersions=true;
        }
        return List.copyOf(versions.reversed());
    }
    static void archive(Skill s){
        versions();versions.remove(s);versions.add(s);while(versions.size()>100)versions.removeFirst();save(HISTORY,versions);
    }
    static void restore(Skill s){
        if(!versions().contains(s))throw new IllegalStateException("历史版本已变化");
        var current=exact(s.goal);if(current!=null)archive(current);
        skills.removeIf(v->v.goal.equals(s.goal));skills.add(s);while(skills.size()>100)skills.removeFirst();save(SKILLS,skills);
    }
    static List<Skill> library(){return List.copyOf(skills.reversed());}
    static void disable(Skill s){archive(s);skills.remove(s);save(SKILLS,skills);}
    static void restore(){if(!versions().isEmpty())restore(versions().getFirst());}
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
