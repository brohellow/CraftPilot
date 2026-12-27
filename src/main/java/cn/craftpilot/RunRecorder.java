package cn.craftpilot;

import com.google.gson.Gson;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import net.minecraft.client.Minecraft;

/** One append-only file per session. No transport configuration or raw message bodies. */
final class RunRecorder {
    private static final Gson JSON=new Gson();
    private final Path file=Journal.HOME.resolve("records").resolve(System.currentTimeMillis()+"-"+UUID.randomUUID()+".jsonl");
    private final String model;
    static boolean progression(Minecraft m){
        return Boolean.getBoolean("pilot.sandbox")&&"progression-v1".equals(System.getProperty("pilot.naturalPolicy"))
            &&System.getProperty("pilot.naturalSeed")!=null
            &&m.gameDirectory.getName().startsWith("pilot-sandbox-lab-natural-");
    }
    private Map<String,Object> lastOutcome=Map.of(),actualActionStart=Map.of();
    private String nextProgressionAction="";
    void progressionActionCode(String action){nextProgressionAction=action;}
    Map<String,Object> progressionOutcome(){return lastOutcome;}
    private String lastStage="";
    private final List<String> stages=new ArrayList<>();
    private final List<Object> milestones=new ArrayList<>();
    void stage(Minecraft m,Journey j,String name){
        if(name.equals(lastStage))return;
        lastStage=name;stages.add(name);if(stages.size()>40)stages.remove(1);
        var evidence=Map.of("name",name,"baseline",milestones.isEmpty(),"tick",j.ticks,"dimension",m.level==null?"unknown":m.level.dimension().identifier().toString(),"inventory",snapshot(m,j).getOrDefault("inventory",Map.of()));
        if(milestones.size()>=32)milestones.remove(1);
        milestones.add(evidence);
        write(m,j,"stage",evidence);
    }
    Object stages(){return milestones.size()<2?List.copyOf(milestones):List.of(milestones.getFirst(),milestones.getLast());}
    private final int initialTorches;
    private final Deque<Map<String,Object>> history=new ArrayDeque<>();
    private final Map<String,Object> initial;
    private Map<String,Integer> previousBag=Map.of();
    private final Map<String,Integer> gained=new TreeMap<>(),spent=new TreeMap<>();
    int calls,tries,got,stuck,nodes;
    private final String scene,objective;
    private final long start=System.nanoTime();
    private String verdict="unjudged";
    private final List<Object> evidence=new ArrayList<>();
    private boolean torchEvent;
    boolean hasTorchEvent(){return torchEvent;}
    Object evidence(){return evidence;}
    private final List<Object> lightEvents=new ArrayList<>();
    Object lightEvidence(){return List.copyOf(lightEvents);}
    RunRecorder(Minecraft m,Journey j,Brain brain,String test){
        Perf.resetFrames();
        model=brain==null?"offline":brain.model();
        initialTorches=j.torchesPlaced;
        initial=snapshot(m,j);
        objective=test;scene=test.isEmpty()?"":Reports.scene(m,initial,test);
        stage(m,j,RunGuide.stage(m,j).name());
        write(m,j,"start",test.isEmpty()?Map.of("mode","survival"):Map.of("mode","test","objective",test));
    }
    Map<String,Object> snapshot(Minecraft m,Journey j){
        var data=new LinkedHashMap<String,Object>();
        data.put("tick",j.ticks);data.put("placedThisSession",j.torchesPlaced-initialTorches);
        data.put("dragon",j.dragon);data.put("returned",j.finished);data.put("deaths",j.deaths);
        if(m.player!=null&&m.level!=null){
            var p=m.player;
            data.put("dimension",m.level.dimension().identifier().toString());
            data.put("health",p.getHealth());data.put("hunger",p.getFoodData().getFoodLevel());
            data.put("light",MineLight.light(m));data.put("openSky",m.level.canSeeSky(p.blockPosition()));
            var bag=new TreeMap<String,Integer>();
            for(int i=0;i<36;i++){
                var stack=p.getInventory().getItem(i);
                if(!stack.isEmpty())bag.merge(SurvivalHands.item(stack),stack.getCount(),Integer::sum);
            }
            data.put("inventory",bag);data.put("emptyArmorSlots",RunGuide.armorGap(m));
            if(progression(m)){
                var q=p.blockPosition();
                data.put("position",List.of(q.getX(),q.getY(),q.getZ()));
                data.put("daylight",m.level.isBrightOutside());
                data.put("biome",m.level.getBiome(q).unwrapKey().map(key->key.identifier().toString()).orElse("unknown"));
                data.put("onGround",p.onGround());data.put("inWater",p.isInWater());
                if(m.level.isLoaded(q.below()))data.put("groundBlock",Pilot.block(m,q.below()));
                var held=p.getMainHandItem();
                data.put("heldItem",SurvivalHands.item(held));
                if(held.isDamageableItem())data.put("heldRemaining",held.getMaxDamage()-held.getDamageValue());
            }
        }
        return data;
    }
    @SuppressWarnings("unchecked")
    void write(Minecraft m,Journey j,String type,Object detail){
        var row=snapshot(m,j);
        if(type.equals("stop")&&j.finished&&!"DONE".equals(lastStage))stage(m,j,"DONE");
        if(type.equals("stop")&&!objective.isEmpty()&&verdict.equals("unjudged"))row.put("verdict","unjudged");
        if(row.containsKey("inventory")&&Set.of("start","action","result","failure","interrupted","stop","transition").contains(type)){
            var bag=(Map<String,Integer>)row.get("inventory");
            if(!type.equals("start")){
                var changes=new TreeMap<String,Integer>();
                var ids=new TreeSet<>(previousBag.keySet());ids.addAll(bag.keySet());
                for(String id:ids){
                    int delta=bag.getOrDefault(id,0)-previousBag.getOrDefault(id,0);
                    if(delta!=0){
                        changes.put(id,delta);
                        (delta>0?gained:spent).merge(id,Math.abs(delta),Integer::sum);
                    }
                }
                if(!changes.isEmpty())row.put("inventoryDelta",changes);
            }
            previousBag=bag;
        }
        row.put("version",Control.VERSION);
        if(type.equals("pickup")&&detail instanceof Map<?,?> d){
            tries++;if(d.get("inventoryDelta") instanceof Number n&&n.intValue()>0)got++;
            if(d.get("nodes") instanceof Number n)nodes+=n.intValue();
        }
        if(type.equals("stuck"))stuck++;
        if(type.equals("felled")&&objective.startsWith("A09 ")&&lightEvents.size()<32)lightEvents.add(detail);
        if((objective.startsWith("A09 ")||objective.equals(Reports.LIGHT))&&Set.of("result","interrupted","failure").contains(type)&&lightEvents.size()<16)
            lightEvents.add(Map.of("action",detail,"change",row.getOrDefault("inventoryDelta",Map.of())));
        if(type.equals("verdict"))verdict=detail.toString();
        if(!objective.isEmpty()&&(type.equals("pickup")||type.equals("torch"))){
            if(type.equals("torch")){torchEvent=true;lightEvents.add(detail);}
            evidence.add(detail);if(evidence.size()>16)evidence.removeFirst();
        }
        if(type.equals("stop")&&!objective.isEmpty()){
            var summary=new LinkedHashMap<String,Object>();
            summary.put("scene",scene);summary.put("case",objective.split(" ")[0].matches("[A-T][0-9]{2}")?objective.split(" ")[0]:"自定");
            summary.put("time",Instant.now().toString());summary.put("model",model);summary.put("version",Control.VERSION);summary.put("verdict",verdict);
            summary.put("elapsedMs",(System.nanoTime()-start)/1000000);summary.put("calls",calls);summary.put("tries",tries);
            summary.put("initialStage",stages.isEmpty()?"":stages.getFirst());summary.put("stageCount",milestones.size());summary.put("assistantTicks",Perf.frames());summary.put("got",got);summary.put("nodes",nodes);summary.put("stuck",stuck);summary.put("file",file.getFileName().toString());
            Journal.append(Reports.dir.resolve("comparisons.jsonl"),JSON.toJson(summary));
        }
        row.put("type",type);row.put("detail",detail);row.put("phase",j.phase);
        row.put("time",Instant.now().toString());row.put("model",model);row.put("request",calls);
        if(progression(m)&&type.equals("action")){
            row.put("actionCode",nextProgressionAction);
            var begun=new LinkedHashMap<String,Object>();
            begun.put("request",calls);begun.put("tick",j.ticks);begun.put("actionCode",nextProgressionAction);
            for(String k:List.of("position","inventory","health","hunger"))if(row.containsKey(k))begun.put(k,row.get(k));
            actualActionStart=Map.copyOf(begun);
        }
        Journal.append(file,JSON.toJson(row));
        if(progression(m)&&Set.of("result","failure","interrupted").contains(type)){
            var out=new LinkedHashMap<String,Object>();
            out.put("request",calls);out.put("tick",j.ticks);out.put("type",type);out.put("detail",String.valueOf(detail));
            for(String k:List.of("position","inventory","inventoryDelta","health","hunger"))if(row.containsKey(k))out.put(k,row.get(k));
            boolean executed=Objects.equals(actualActionStart.get("request"),calls);
            out.put("actionStarted",executed);
            if(executed)out.put("actionStart",actualActionStart);
            lastOutcome=Map.copyOf(out);
        }
        if(Set.of("torch","pickup","result","failure","interrupted","transition").contains(type)){
            var sample=new LinkedHashMap<String,Object>();
            for(String k:List.of("type","detail","tick","inventoryDelta","light","openSky","placedThisSession","health","hunger","dimension"))
                if(row.containsKey(k))sample.put(k,row.get(k));
            history.addLast(sample);
            if(history.size()>8)history.removeFirst();
        }
    }
    Object recent(boolean brief){
        if(!brief)return history;
        return history.stream().skip(Math.max(0,history.size()-3)).map(entry->List.of(entry.get("type"),entry.get("detail"))).toList();
    }
    Object changes(){return Map.of("increases",gained,"decreases",spent);}
    Object baseline(){return initial;}
}
