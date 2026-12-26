package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import com.google.gson.*;

/** A verified sequence of actions. A model answer alone never completes a skill. */
final class Mission {
    private static final Gson JSON=new Gson();
    final String goal,world;
    final Object level;
    private final float hp;
    private final BlockPos anchor;
    private final net.minecraft.core.Direction facing;
    private int index,age,next,epoch,repairs;
    private boolean designing,complete;
    private List<Directive> plan=List.of();
    private CompletableFuture<String> request;
    private RunStep active;
    private Site site;
    private String detail="正在制定计划";
    private BlockPos destination;
    private boolean usedMemory;
    record Save(String goal,List<Directive> plan,int index,int[] destination,String status,boolean complete){}
    Mission(Minecraft m,String g){
        goal=g;world=Journal.world(m);level=m.level;hp=m.player.getHealth();anchor=m.player.blockPosition().immutable();facing=m.player.getDirection();
    }
    private Path path(){return Journal.project(world).resolve("task.json");}
    static Mission resume(Minecraft m){
        try{
            Journal.flush();
            Path path=Journal.project(Journal.world(m)).resolve("task.json");
            if(!Files.isRegularFile(path))throw new IllegalStateException("此世界没有中断的任务");
            var save=JSON.fromJson(Files.readString(path),Save.class);
            if(save.complete || save.plan==null || save.plan.isEmpty() || save.index<0 || save.index>=save.plan.size())
                throw new IllegalStateException("此世界没有待续任务");
            var job=new Mission(m,save.goal);job.use(save.plan);job.index=save.index;
            if(save.destination!=null && save.destination.length==3){
                var v=save.destination;job.destination=new BlockPos(v[0],v[1],v[2]);
                if(job.destination.distSqr(m.player.blockPosition())>96*96)throw new IllegalStateException("请回到上次任务附近");
            }
            return job;
        }catch(IllegalStateException e){throw e;}catch(Exception e){throw new IllegalStateException("无法读取上次任务");}
    }
    void prepare(Minecraft m,boolean design,boolean ai){
        if(design || Directive.building(goal)){design();return;}
        var exact=Journal.exact(goal);
        if(!ai && exact!=null && Journal.feedback(world,goal).isEmpty()){use(exact.steps());usedMemory=true;detail="复用已验证技能";return;}
        var local=Directive.local(goal);
        if(!ai && !local.isEmpty()){use(local);return;}
        if(!ai || Pilot.brain==null)throw new IllegalStateException("需要有效的 AI 配置来理解此任务");
        JsonObject state=new JsonObject();
        Sense.enrich(m,state,false);
        request=Pilot.brain.ask(Directive.PROMPT,JSON.toJson(Map.of("task",goal,"inventory",state.get("inventoryTotals"),
            "previousSuccesses",Journal.related(goal),"recentFailures",Journal.feedback(world,goal))),600);
    }
    private void design(){
        if(Pilot.brain==null)throw new IllegalStateException("请先检查模型配置");
        designing=true;detail="AI 正在设计，完成后预览";
        request=Pilot.brain.ask(Design.prompt(),goal,1800);
    }
    void use(List<Directive> directives){
        if(directives==null||directives.isEmpty()||directives.size()>16)throw new IllegalStateException("没有可执行步骤");
        for(var d:directives){
            if(!d.valid())throw new IllegalStateException("不支持的技能参数");
            if(d.op().equals("waypoint") && !directives.equals(Directive.local(goal)))
                throw new IllegalStateException("绝对坐标与原指令不符");
            if(d.op().equals("gather") && !Directive.mayGather(goal))throw new IllegalStateException("需要明确要求采木或从零开始");
        }
        plan=List.copyOf(directives);
    }
    void construct(Minecraft m,Site site){
        if(!site.world.equals(world))throw new IllegalStateException("蓝图与当前世界不符");
        site.begin(m);this.site=site;
    }
    boolean mining(){return active!=null&&active.mining();}
    boolean ownsScreen(Minecraft m){return active!=null && active.ownsScreen(m);}
    void close(Minecraft m,String reason){
        if(request!=null)request.cancel(true);
        if(active!=null)active.cancel(m);
        if(site!=null)site.pause(reason);
        if(!plan.isEmpty()&&!designing&&site==null){
            checkpoint(reason);Journal.note(world,goal,plan,index,reason);
        }
    }
    void checkpoint(String status){
        int[] dest=destination==null?null:new int[]{destination.getX(),destination.getY(),destination.getZ()};
        Journal.save(path(),new Save(goal,plan,index,dest,status,complete));
    }
    String tick(Minecraft m){
        if(level!=m.level || !Sense.solo(m) || m.player.getHealth()<hp)throw new IllegalStateException("世界切换或受到伤害");
        if(++age>72000)throw new IllegalStateException("已运行一小时，进度已保存");
        if(site!=null){
            if(site.tick(m))return "复核完成 · "+site.design.title()+" · "+site.design.cells().size()+" 块";
            detail=site.progress();
        }else if(request!=null){
            if(request.isDone()){
                String raw;
                try{raw=request.join();}catch(Exception ex){throw new IllegalStateException(Brain.problem(ex));}
                request=null;
                try{
                    if(designing){
                        var d=Design.parse(raw);
                        Site.preview(m,goal,raw,d,anchor,facing);
                        return "方案已保存，按 K 查看蓝图";
                    }
                    var steps=Directive.parse(raw);
                    if(steps.getFirst().op().equals("design")){design();return null;}
                    use(steps);
                }catch(IllegalArgumentException | JsonParseException | NullPointerException bad){
                    if(repairs++>=1)throw new IllegalStateException("方案未通过校验，请缩小范围或换一种描述");
                    String prompt=designing?Design.prompt():Directive.PROMPT;
                    request=Pilot.brain.ask(prompt,goal+"\n上次格式不符合约束，请重新生成简洁且合法的 JSON。",designing?1800:600);
                    detail="方案不合规，正在重新规划";
                }
            }
        }else if(next>0)next--;
        else {
            if(index>=plan.size())throw new IllegalStateException("未找到下一步");
            var d=plan.get(index);
            if(active==null){
                switch(d.op()){
                    case "waypoint" -> {
                        destination=new BlockPos(d.x(),d.y(),d.z());
                        active=new Navigator(destination,0);
                    }
                    case "walk" -> {
                        if(destination==null)destination=m.player.blockPosition().offset(d.x(),d.y(),d.z());
                        active=new Navigator(destination,0);
                    }
                    case "gather" -> active=new Gather(d.n(),true);
                    case "craft" -> active=Supply.allowed(goal,d)
                        ?new Supply(d.item()):new Workshop(d.item(),d.n());
                    case "equip" -> active=Workshop.equip(d.item(),d.n());
                    default -> throw new IllegalStateException("不支持的计划步骤");
                }
                checkpoint("执行中");
            }
            boolean done=active.tick(m);
            detail=active.status();
            if(done){
                index++;destination=null;active=null;next=5;
                if(index>=plan.size()){
                    complete=true;Journal.learn(goal,plan);
                    return (usedMemory?"记忆复用成功 · ":"任务完成 · ")+detail;
                }
                checkpoint("上一步已验证");
            }
        }
        if(age==1 || ++epoch>=15){
            epoch=0;
            Pilot.notice(m,(plan.isEmpty()?"":(index+1)+"/"+plan.size()+"  ")+detail+"  ·  J 停止");
        }
        return null;
    }
}
