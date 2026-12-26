package cn.craftpilot;

import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import static cn.craftpilot.Workshop.count;

/** Local model picks one currently legal objective. The client rechecks the choice before acting. */
final class RunAdvisor implements RunStep {
    static final String DEFAULT="progress";
    private static final String PROMPT="""
        你为 Minecraft 单人生存角色安排补给。最终目标是击败末影龙并返回。
        只输出一个 JSON 对象 {"goal":"选项中的英文代号"}。只能从 choices 里选一个。
        progress 表示继续正常进度。food 是获取食物，feather 是为弓箭收集羽毛，string 是用线做弓，
        ender_pearl 是末影珍珠，arrow 是收集箭，wood 是补木材。低饱食度优先食物。
        兼顾昼夜和可见生物。把握稀有、很快会消失的机会。不要重复最近失败的目标。
        如果所有机会都不合适，选 progress。不要返回坐标、命令、理由、完成判定或多个目标。
        """;
    private static final Gson JSON=new Gson();
    private final Brain brain;
    private final Journey j;
    private CompletableFuture<String> answer;
    private Set<String> options;
    private int ticks;
    private String result=DEFAULT, message="核对补给目标";
    private boolean accepted;
    RunAdvisor(Brain brain,Journey journey){this.brain=brain;this.j=journey;}
    static boolean local(Brain b){
        if(b==null)return false;
        try{
            var u=URI.create(b.endpoint());
            return "http".equals(u.getScheme())&&Set.of("127.0.0.1","localhost","[::1]").contains(u.getHost())
                &&"/api/chat".equals(u.getPath())&&u.getUserInfo()==null&&u.getQuery()==null&&u.getFragment()==null;
        }catch(Exception ignored){return false;}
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
    static Set<String> choices(Minecraft m,Map<String,Integer> seen){
        var p=m.player;var choices=new LinkedHashSet<String>();choices.add(DEFAULT);
        if(count(m,"planks")+4*count(m,"log")<12)choices.add("wood");
        if(seen.containsKey("food") && Combat.foodCount(m)<24)choices.add("food");
        if(seen.containsKey("feather") && count(m,"feather")*4+count(m,"arrow")<96)choices.add("feather");
        if(p.getHealth()<16||p.getFoodData().getFoodLevel()<14)return choices;
        if(seen.containsKey("string")&&count(m,"bow")==0&&count(m,"string")<3)choices.add("string");
        if(!p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()&&count(m,"iron_sword")+count(m,"diamond_sword")>0){
            if(seen.containsKey("ender_pearl")&&count(m,"ender_eye")+count(m,"ender_pearl")<20)choices.add("ender_pearl");
            if(seen.containsKey("arrow")&&count(m,"arrow")<96)choices.add("arrow");
        }
        return choices;
    }
    public String status(){return message;}
    String decision(){return result;}
    boolean accepted(){return accepted;}
    public void cancel(Minecraft m){if(answer!=null&&!answer.isDone())answer.cancel(true);}
    public boolean tick(Minecraft m){
        if(!local(brain))return true;
        if(answer==null){
            var seen=visible(m);
            options=choices(m,seen);
            if(options.size()<2)return true;
            var p=m.player;
            var context=new LinkedHashMap<String,Object>();
            context.put("choices",options);context.put("daylight",m.level.isBrightOutside());
            context.put("visibleSources",seen);context.put("health",p.getHealth());context.put("hunger",p.getFoodData().getFoodLevel());
            var bag=new TreeMap<String,Integer>();
            for(String id:List.of("log","planks","raw_iron","iron_ingot","iron_pickaxe","bow","arrow","feather","string","obsidian","ender_pearl","blaze_rod","ender_eye"))
                bag.put(id,count(m,id));
            bag.put("food",Combat.foodCount(m));context.put("inventory",bag);
            context.put("recent",j.events.reversed().stream().map(Journey.Event::detail)
                .filter(s->!s.contains("研判")&&!s.contains("思考")).limit(6).toList());
            message=brain.model()+" 正在选择补给任务";
            answer=brain.ask(PROMPT,JSON.toJson(context),48).orTimeout(16,TimeUnit.SECONDS);
            return false;
        }
        if(!answer.isDone()&&++ticks<320)return false;
        String choice=null;
        if(answer.isDone()&&!answer.isCompletedExceptionally())choice=parse(answer.getNow(null),options);
        if(choice!=null&&choices(m,visible(m)).contains(choice)){
            result=choice;accepted=true;j.aiDecisions++;
            j.event(m,"本地模型 "+brain.model()+" 选择 "+choice);
        }else{
            j.aiFallbacks++;j.event(m,"模型未能提供有效选择，按当前物资继续");
        }
        return true;
    }
}
