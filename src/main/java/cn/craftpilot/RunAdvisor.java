package cn.craftpilot;

import java.util.*;
import java.util.concurrent.*;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import static cn.craftpilot.Workshop.count;

/** Configured model picks one currently legal objective. The client rechecks the choice before acting. */
final class RunAdvisor implements RunStep {
    private static final String PROMPT="""
        你是 Minecraft 生存角色的唯一决策者。每轮仅输出一个 JSON 对象 {"goal":"choices中的一个代号"}。
        不要代码块、解释、坐标或命令。按 recent 和当前背包判断上个动作的实际结果，动作结束不代表目标达成。
        常规目标是击败末影龙并经返回门回主世界。若有 test，只完成这个测试，依据本轮初始状态、当前状态、
        recent 中的实际数据和本轮放置计数判断。证据充分再选 pass 或 fail，无法验证选 inconclusive。
        遇险先自卫、上岸、进食。避免重复失败，必要时探索或暂停。优先取回中断的熔炼物与返回矿道。
        制作会自动处理工作台、木板和木棍等配方。先采木、木镐、挖石、石镐、石剑、食物和照明。
        inventoryChanges 为本轮背包增减，丢失不等于使用。torch 事件中 consumed、beforeLight 和 blockLight 为实际放置证据。
        备12支火把，低于4支补给。没有煤用熔炉、木板作燃料烧原木。主世界采矿途中暗处自动尝试插火把。
        铁镐、铁剑、穿铁甲，准备熟食、弓箭和建材。已有传送门可直接利用，否则用钻石镐挖10黑曜石，备打火石。
        从下界要塞取烈焰棒，回主世界配珍珠做眼，建议备20眼、96箭、水桶再进要塞。清水晶、击龙、返回。
        """;
    private static final Gson JSON=new Gson();
    private final Brain brain;
    private final Journey j;
    private final Map<String,String> options;
    private final String test;
    private CompletableFuture<String> answer;
    private String result;
    private long sent;
    RunAdvisor(Brain brain,Journey journey,Map<String,String> options,String test){
        this.brain=brain;j=journey;this.options=options;this.test=test;
    }
    static boolean local(Brain b){return b!=null && b.loopback();}
    static boolean available(Brain b){return b!=null && b.ready();}
    static boolean rawFood(Minecraft m){
        for(String food:List.of("beef","porkchop","chicken","mutton","rabbit","cod","salmon"))
            if(count(m,food)>0)return true;
        return false;
    }
    static String parse(String raw,Set<String> allowed){
        try{
            if(raw==null||raw.length()>128)return null;
            var o=JsonParser.parseString(raw).getAsJsonObject();
            if(o.size()!=1||!o.get("goal").getAsJsonPrimitive().isString())return null;
            String value=o.get("goal").getAsString();
            return allowed.contains(value)?value:null;
        }catch(RuntimeException e){return null;}
    }
    static Map<String,Integer> visible(Minecraft m){
        var p=m.player;Map<String,Integer> seen=new TreeMap<>();
        for(var e:m.level.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(44,18,44))){
            if(e==p||!e.isAlive()||e.hasCustomName()||e.isBaby()||e.isInvisibleTo(p)||!p.hasLineOfSight(e))continue;
            var resource=switch(Combat.id(e)){
                case "cow","sheep","pig"->"food";
                case "chicken"->"feather";
                case "spider","cave_spider"->"string";
                case "enderman"->"ender_pearl";
                case "skeleton","stray","bogged","parched"->"arrow";
                default->"";
            };
            if(!resource.isEmpty())seen.merge(resource,1,Integer::sum);
        }
        return seen;
    }
    public String status(){return brain.model()+" · 第 "+j.recorder.calls+" 次请求";}
    String decision(){return result;}
    public void cancel(Minecraft m){if(answer!=null&&!answer.isDone())answer.cancel(true);}
    public boolean tick(Minecraft m){
        if(!available(brain))throw new IllegalStateException("模型不可用，请检查设置");
        if(answer==null){
            var log=j.recorder;
            var context=log.snapshot(m,j);
            var stage=RunGuide.stage(m,j);
            context.put("stage",stage.title+"。"+stage.tip);context.put("route",RunGuide.route());
            context.put("daylight",m.level.isBrightOutside());context.put("visibleSources",visible(m));
            context.put("threat",Combat.threat(m));context.put("food",Combat.foodCount(m));
            context.put("logs",count(m,"log"));context.put("planks",count(m,"planks"));
            context.put("stone",count(m,"stone_material"));context.put("furnaceNearby",Smelter.nearby(m));
            context.put("tableNearby",Workshop.nearTable(m));context.put("recent",log.recent());
            context.put("choices",options);
            if(!test.isEmpty()){context.put("test",test);context.put("initial",log.baseline());context.put("inventoryChanges",log.changes());}
            log.calls++;log.write(m,j,"request",options.keySet());sent=System.nanoTime();
            answer=brain.ask(PROMPT,JSON.toJson(context),96).orTimeout(45,TimeUnit.SECONDS);
            return false;
        }
        if(!answer.isDone())return false;
        try{result=parse(answer.join(),options.keySet());}
        catch(RuntimeException ex){throw new IllegalStateException(Brain.problem(ex));}
        if(result==null)throw new IllegalStateException("模型未返回有效动作");
        j.aiDecisions++;j.lastAdvice=brain.model()+" → "+result;
        j.recorder.write(m,j,"decision",Map.of("goal",result,"ms",(System.nanoTime()-sent)/1000000));
        j.event(m,j.lastAdvice);return true;
    }
}
