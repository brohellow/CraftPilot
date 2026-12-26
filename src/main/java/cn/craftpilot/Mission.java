package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import com.google.gson.*;

/** A verified sequence of actions. A model answer alone never completes a skill. */
final class Mission {
    static final Gson JSON=new Gson();
    final String goal,world;
    final Intent rules;
    private boolean returning,showPreview;
    List<Directive> remaining(){return plan.subList(index,plan.size());}
    void approve(List<Directive> replacement){
        if(replacement.isEmpty())throw new IllegalStateException("没有剩余步骤");
        if((transfer!=null||destination!=null)&&!replacement.getFirst().equals(remaining().getFirst()))
            throw new IllegalStateException("有未结算的移动或存取，请先完成第一步");
        boolean modified=!remaining().equals(replacement);
        use(replacement);
        if(modified){edited=true;more=false;}
        index=0;showPreview=false;pendingEdit=false;checkpoint("计划已确认");
    }
    final Object level;
    private final float hp;
    private final BlockPos anchor;
    private final net.minecraft.core.Direction facing;
    private int index,age,next,epoch,repairs;
    private boolean designing,complete,edited;
    boolean restoreHaul;
    private Map<String,Integer> orderStart;
    private static Map<String,Integer> inventory(Minecraft m){
        var bag=new TreeMap<String,Integer>();
        for(int i=0;i<36;i++){var s=m.player.getInventory().getItem(i);if(!s.isEmpty())bag.merge(SurvivalHands.item(s),s.getCount(),Integer::sum);}
        return bag;
    }
    private void orderReport(Minecraft m,String status){
        if(orderStart==null||m.player==null||m.level!=level)return;
        var actual=inventory(m);var delta=new TreeMap<>(actual);
        orderStart.forEach((k,v)->delta.merge(k,-v,Integer::sum));delta.entrySet().removeIf(e->e.getValue()==0);
        var products=new TreeMap<String,Integer>();
        for(var d:plan)if(d.op().equals("craft"))products.put(d.item(),Workshop.count(m,d.item()));
        var report=Map.of("status",status,"products",products,"inventoryDelta",delta,"completed",completed,"remaining",remaining());
        Journal.save(Journal.project(world).resolve("order-report.json"),report);event("orderReport",report);
    }
    private List<Directive> plan=List.of();
    private CompletableFuture<String> request;
    private Control.Guard guard;
    CompletableFuture<?> pending(){return request;}
    private RunStep active;
    private RunStep standalone;
    private RunStep point;
    private final TaskCondition condition;
    private boolean pendingEdit;
    void direct(RunStep step){standalone=step;}
    private Storage.Snapshot transfer;
    private int stage,requests;
    private void permit(){if(++requests>Control.cfg.limit())throw new IllegalStateException("达到本轮请求或费用上限");}
    private boolean more;
    private String authority="";
    String hud(){
        String amount="";
        if(index<plan.size()){
            var d=plan.get(index);var m=Minecraft.getInstance();
            if(m.player!=null&&Set.of("pickup","gather","mine","craft","smelt").contains(d.op()))
                amount=Workshop.count(m,d.item())+"/"+d.n()+" "+d.item()+" ";
        }
        return "阶段 "+(stage+1)+" · "+Math.min(index+1,plan.size())+"/"+plan.size()+"  "+amount+detail+" "+ModelTransport.status(request);
    }
    String upcoming(){return index+1<plan.size()?plan.get(index+1).op()+" "+plan.get(index+1).item():"等待后续计划或结束";}
    double progress(){return plan.isEmpty()?0:(double)index/plan.size();}
    boolean canEdit(){return site==null&&request==null&&index<plan.size()&&active==null;}
    private static List<Directive> savedQueue=List.of();
    private static String savedWorld="";
    static List<Directive> previous(Minecraft m){return savedWorld.equals(Journal.world(m))?savedQueue:List.of();}
    private Site site;
    private String detail="正在制定计划";
    private BlockPos destination;
    private boolean usedMemory;
    private Brain planner;
    private int replans;
    private int transportTries;
    private String lastPrompt,lastInput;
    private int lastLimit;
    private void send(Brain b,String prompt,String input,int limit){
        planner=b;lastPrompt=prompt;lastInput=input;lastLimit=limit;transportTries=0;
        permit();request=b.ask(prompt,input,limit);
    }
    private final List<String> completed=new ArrayList<>();
    private final Path record=Journal.HOME.resolve("records").resolve(System.currentTimeMillis()+"-"+UUID.randomUUID()+"-task.jsonl");
    void event(String type,Object detail){
        Journal.append(record,JSON.toJson(Map.of("time",java.time.Instant.now().toString(),"type",type,"detail",detail,
            "model",planner==null?"local":planner.model(),"step",index,"age",age)));
    }
    record Save(String goal,List<Directive> plan,int index,int[] destination,String status,boolean complete,Map<String,Integer> initial,Storage.Snapshot transfer,boolean more,int stage,String authority,List<String> completed,int requests,Map<String,Integer> bag,boolean edited){}
    Mission(Minecraft m,String g){
        goal=g;rules=new Intent(m,g);
        condition=TaskCondition.parse(rules.g);
        if((rules.g.startsWith("如果")||rules.g.startsWith("当")&&rules.g.contains("则"))&&condition==null)
            throw new IllegalStateException("条件无法核对，请使用“如果火把少于8支就合成16支火把”格式");
        var local=Directive.local(g);
        if(local.size()==1&&local.getFirst().op().equals("point"))point=local.getFirst().item().equals("elytra")?new ShipRecovery(m,g.contains("搜索末地船")):new PointAction(m,local.getFirst().item());
        for(var d:Directive.local(g))if(d.op().equals("pickup")||d.op().equals("gather"))rules.initial.put(d.item(),Workshop.count(m,d.item()));Atlas.load(m);world=Journal.world(m);level=m.level;hp=m.player.getHealth();anchor=m.player.blockPosition().immutable();facing=m.player.getDirection();
    }
    private Path path(){return Journal.project(world).resolve("task.json");}
    static Mission edit(Minecraft m,String command){
        if(command.startsWith("先回")){
            var step=new Mission(m,"回家");step.direct(new Atlas.Travel(Atlas.at(m,"家"),0));return step;
        }
        var old=resume(m);
        if(old.transfer!=null||old.destination!=null)throw new IllegalStateException("请先结算移动或搬运");
        var list=new ArrayList<>(old.remaining());boolean changed=false;
        if(command.startsWith("删除第")||command.startsWith("移到第")||command.startsWith("插入第")){
            var edit=java.util.regex.Pattern.compile("(删除|移到|插入)第([0-9]{1,2})步[：:]?(.*)").matcher(Intent.digits(command));
            if(!edit.matches())throw new IllegalStateException("请写明第几步");
            int pos=Integer.parseInt(edit.group(2))-1;
            if(pos<0||pos>list.size()||pos==list.size()&&!edit.group(1).equals("插入"))throw new IllegalStateException("超出剩余队列范围");
            String tail=edit.group(3);
            if(edit.group(1).equals("删除")&&tail.isEmpty())list.remove(pos);
            else if(edit.group(1).equals("移到")&&tail.isEmpty())list.add(pos,list.removeFirst());
            else if(edit.group(1).equals("插入")){
                var extra=Directive.local(tail);
                if(extra.isEmpty()||extra.stream().anyMatch(d->!Set.of("craft","equip","pickup","sort").contains(d.op())))throw new IllegalStateException("可插入制作、装备、拾取和整理步骤");
                list.addAll(pos,old.rules.normalize(m,extra));
            }else throw new IllegalStateException("请检查队列编辑格式");
            if(list.isEmpty())throw new IllegalStateException("不能删除最后一步，请直接取消任务");
            changed=true;
        }else if(command.startsWith("追加")){
            String added=command.substring(2).replaceFirst("^[：:]","");var extra=Directive.local(added);
            if(extra.isEmpty()||extra.stream().anyMatch(d->!Set.of("craft","equip","pickup","sort").contains(d.op())))
                throw new IllegalStateException("追加支持明确的制作、装备、拾取和整理指令");
            list.addAll(old.rules.normalize(m,extra));changed=true;
        }else for(int i=0;i<list.size();i++){
            var d=list.get(i);if(!Set.of("craft","mine","gather","pickup").contains(d.op()))continue;
            if(command.equals("只做一半")&&d.n()>1){
                int have=Workshop.count(m,d.item());if(have>=d.n())continue;
                list.set(i,Directive.make(d.op(),d.item(),have+(d.n()-have+1)/2));changed=true;
            }else if(command.equals("换成橡木")&&d.op().equals("craft")&&d.item().equals("planks")){
                list.set(i,Directive.make("craft","oak_planks",d.n()));changed=true;
            }else if(command.equals("换成橡木")&&d.op().equals("pickup")&&d.item().equals("log")){
                list.set(i,Directive.make("pickup","oak_log",d.n()));changed=true;
            }
        }
        if(!changed)throw new IllegalStateException("当前步骤无法按这条要求改口");
        old.use(list);old.index=0;old.showPreview=true;old.pendingEdit=true;old.more=false;old.edited=true;
        old.event("edit",command);return old;
    }
    static Mission resume(Minecraft m){
        try{
            Journal.flush();
            Path path=Journal.project(Journal.world(m)).resolve("task.json");
            if(!Files.isRegularFile(path))throw new IllegalStateException("此世界没有中断的任务");
            var save=JSON.fromJson(Files.readString(path),Save.class);
            if(save.complete || save.plan==null || save.plan.isEmpty() || save.index<0 || save.index>=save.plan.size())
                throw new IllegalStateException("此世界没有待续任务");
            if(save.plan.get(save.index).op().equals("target")||save.plan.get(save.index).item().equals("box_recover")||Set.of("point","feed","farm","fish","milk","shear","trade","fleet","supply","sortbox","station","care","gear","village","earn","rotation","machine").contains(save.plan.get(save.index).op())||
                save.transfer==null&&Set.of("deposit","take").contains(save.plan.get(save.index).op()))
                throw new IllegalStateException("请核对数量后重新发起该操作，避免重复执行");
            var job=new Mission(m,save.goal);
            job.edited=save.edited;job.restoreHaul=save.plan.get(save.index).op().equals("haul");
            if(save.bag!=null&&!inventory(m).equals(save.bag)){
                var diff=new TreeMap<>(inventory(m));save.bag.forEach((k,v)->diff.merge(k,-v,Integer::sum));diff.entrySet().removeIf(e->e.getValue()==0);
                job.event("resumeInventoryDelta",diff);
                Control.previewNext=true;
            }
            if(save.initial!=null)job.rules.initial.putAll(save.initial);job.use(save.plan);job.index=save.index;job.transfer=save.transfer;job.more=save.more;job.stage=save.stage;job.requests=save.requests;
            if(save.completed!=null)job.completed.addAll(save.completed);
            if(save.authority!=null&&!save.authority.isBlank()){
                if(Pilot.brain==null||!Pilot.brain.ready()||!save.authority.equals(Pilot.brain.endpoint()+"|"+Pilot.brain.model()))
                    throw new IllegalStateException("请恢复原模型及其密钥后续做");
                job.authority=save.authority;job.planner=Pilot.brain;
            }
            if(save.destination!=null && save.destination.length==3){
                var v=save.destination;job.destination=new BlockPos(v[0],v[1],v[2]);
                if(!save.plan.get(save.index).op().equals("waypoint")&&job.destination.distSqr(m.player.blockPosition())>96*96)throw new IllegalStateException("请回到上次任务附近");
            }
            return job;
        }catch(IllegalStateException e){throw e;}catch(Exception e){throw new IllegalStateException("无法读取上次任务");}
    }
    void prepare(Minecraft m,boolean design,boolean ai){
        if(ai){if(!RunAdvisor.available(Pilot.brain))throw new IllegalStateException("请先设置模型和密钥");planner=Pilot.brain;authority=planner.endpoint()+"|"+planner.model();}
        event("task",goal);
        if(design || ai&&Directive.building(goal)){design();return;}
        var exact=Journal.exact(goal);
        if(!ai && !goal.matches(".*(再|多|新增|额外|天黑|日落).*")&&exact!=null && exact.steps().equals(Directive.local(goal)) && Journal.feedback(world,goal).isEmpty()){use(exact.steps());usedMemory=true;detail="复用已验证技能";return;}
        var local=Directive.local(goal);
        if(!ai && !local.isEmpty()){use(rules.normalize(m,local));return;}
        if(!ai || Pilot.brain==null)throw new IllegalStateException("需要有效的 AI 配置来理解此任务");
        planNext(m,"");
    }
    static String redact(String s){
        return s.replaceAll("(?<![0-9])-?[0-9]{1,8}(?:[.,][0-9]+)?(?:[,，\\s]+-?[0-9]{1,8}){2}(?![0-9])","[位置]")
            .replaceAll("(?i)(?:bearer\\s+|sk-)[a-z0-9._-]{10,}","[凭据]");
    }
    Map<String,Object> context(Minecraft m,String issue){
        var state=new JsonObject();Sense.enrich(m,state,false);var p=m.player;
        state.addProperty("health",p.getHealth());state.addProperty("hunger",p.getFoodData().getFoodLevel());
        state.addProperty("light",MineLight.light(m));state.addProperty("furnace",Smelter.nearby(m));
        state.addProperty("table",Workshop.nearTable(m));state.addProperty("dimension",m.level.dimension().identifier().toString());
        if(m.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit&&hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK)
            state.addProperty("lookingAt",Pilot.block(m,hit.getBlockPos()));
        var ctx=new LinkedHashMap<String,Object>();
        String outgoing=redact(goal);
        var commands=Directive.local(goal);
        if(commands.size()==1&&commands.getFirst().op().equals("waypoint"))outgoing="前往用户指定坐标，请用 user_waypoint";
        if(commands.size()==1&&commands.getFirst().op().equals("ride"))outgoing="按用户指定的交通工具前往用户指定坐标，请用 user_ride";
        ctx.put("task",outgoing);ctx.put("reserved",rules.keep);ctx.put("noDig",rules.noDig);ctx.put("forbidden",rules.bans);ctx.put("state",state);
        ctx.put("vitals",Vitals.snapshot(m));
        Map<String,Integer> shortages=commands.stream().anyMatch(d->d.op().equals("craft"))?Workshop.order(m,commands):Map.of();
        if(!commands.isEmpty()&&commands.stream().allMatch(d->Set.of("walk","waypoint","home","craft","pickup","equip","point").contains(d.op()))){
            var bag=state.getAsJsonObject("inventoryTotals");
            int before=bag.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            var relevant=new HashSet<String>();commands.forEach(d->relevant.add(d.item()));relevant.addAll(shortages.keySet());
            boolean crafting=commands.stream().anyMatch(d->d.op().equals("craft"));
            if(!crafting)bag.keySet().removeIf(k->{
                var id=k.replaceFirst("^minecraft:","");
                return !relevant.contains(id)&&!relevant.contains(ProtectedStacks.group(id))&&!id.matches(".*(sword|pickaxe|boots|shield|bow|arrow|bucket|torch|bread|cooked_.*|apple|carrot|totem_of_undying)");
            });
            int after=bag.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            event("inventoryBytes",Map.of("before",before,"after",after,"saved",before-after));
        }
        if(!shortages.isEmpty()){
            ctx.put("missing",shortages);
            var stock=Atlas.load(m);var suggestions=new TreeMap<String,Integer>();
            stock.stock.forEach((name,items)->{
                var source=stock.places.get("出货箱");var pos=stock.places.get(name);
                if(source==null||pos==null||!source.pos().equals(pos.pos())||!m.level.isLoaded(pos.pos())||!Pilot.block(m,pos.pos()).equals(pos.block()))return;
                OrderSupply.allocation(shortages,items).forEach((id,n)->suggestions.merge(id,n,Math::max));
            });
            if(!suggestions.isEmpty())ctx.put("registeredSourceSnapshotNeedsRecheck",suggestions);
        }
        if(!issue.isEmpty()){ctx.put("completed",completed);ctx.put("error",redact(issue));ctx.put("instruction","仅重新规划剩余动作，避免重复已完成步骤。");}
        else if(Control.cfg.shareMemory){
            var related=Journal.related(goal);
            if(!related.isEmpty())ctx.put("example",related.getFirst().stream().filter(d->!Set.of("waypoint","ride").contains(d.op())).limit(5).toList());
            var feedback=Journal.feedback(world,goal);if(!feedback.isEmpty())ctx.put("recentFailure",feedback.getFirst().replaceAll("-?[0-9]+, *-?[0-9]+, *-?[0-9]+","[位置]"));
        }
        return ctx;
    }
    private void planNext(Minecraft m,String issue){
        var ctx=context(m,issue);
        guard=new Control.Guard(m);send(planner,Directive.prompt(goal,Navigator.enhanced()),JSON.toJson(ctx),600);
        event("request",issue);detail=issue.isEmpty()?"模型正在规划":"受阻，等待同一模型调整剩余步骤";
    }
    private void design(){
        if(Pilot.brain==null)throw new IllegalStateException("请先检查模型配置");
        designing=true;detail="AI 正在设计，完成后预览";
        send(planner==null?Pilot.brain:planner,Design.prompt(),redact(goal),1800);
    }
    void use(List<Directive> directives){
        if(directives==null||directives.isEmpty()||directives.size()>16)throw new IllegalStateException("没有可执行步骤");
        for(var d:directives){
            if(!rules.allowed(d)||!d.valid()||!FieldSkills.allowed(goal,d))throw new IllegalStateException("不支持的技能参数");
            if((d.op().equals("waypoint")||d.op().equals("ride")) && !directives.equals(Directive.local(goal)))
                throw new IllegalStateException("绝对坐标与原指令不符");
            if(d.op().equals("gather") && (!Directive.mayGather(goal)||goal.matches("(?s).*(拾取|捡起|捡地|掉落).*")&&!goal.matches("(?s).*(砍树|采木|伐木|砍木).*")))throw new IllegalStateException("需要明确要求采木或从零开始");
        }
        if(this.condition!=null&&!rules.normalize(Minecraft.getInstance(),this.condition.steps()).equals(directives))throw new IllegalStateException("不允许更改条件任务的动作");
        var condition=Intent.conditional(rules.g);
        if(!condition.isEmpty()&&!directives.equals(condition))throw new IllegalStateException("执行计划偏离了补给条件");
        var exact=Directive.local(goal);
        if(exact.size()==1&&exact.getFirst().op().equals("craft")&&exact.getFirst().item().matches("(diamond|golden|netherite)_.*")&&!exact.equals(directives))
            throw new IllegalStateException("贵重物品必须与原指令的种类和数量一致");
        if(exact.size()==1&&Set.of("point","station","target","gear","trade","haul","sortbox","care","ride","fleet","survey","home","offers","village","earn").contains(exact.getFirst().op())&&!exact.equals(directives))
            throw new IllegalStateException("模型计划与点名操作不一致");
        if((goal.startsWith("订单")||goal.startsWith("批量制作"))&&directives.stream().anyMatch(d->!d.op().equals("craft")||Directive.local(goal).stream().noneMatch(w->w.equals(d))))throw new IllegalStateException("订单内容已改变，请重新确认");
        if(directives.stream().filter(d->d.op().equals("craft")).count()>1){
            if(orderStart==null)orderStart=inventory(Minecraft.getInstance());
            event("order",Workshop.order(Minecraft.getInstance(),directives));
        }
        plan=List.copyOf(directives);showPreview=Control.takePreview()||Control.cfg.preview||directives.stream().anyMatch(d->
            d.op().equals("target")&&Set.of("box_recover","area_undo","area_end").contains(d.item())||d.op().equals("point")&&d.item().equals("elytra")||d.op().equals("survey")&&d.item().equals("seal")||
            d.op().equals("act")&&d.item().equals("sleep")||
            d.op().equals("craft")&&d.item().matches(".*(diamond|netherite|golden|ancient_debris).*")&&!goal.matches(".*(钻石|下界合金|金|diamond|netherite|golden).*"));event("plan",plan);
    }
    void construct(Minecraft m,Site site){
        if(!site.world.equals(world))throw new IllegalStateException("蓝图与当前世界不符");
        site.begin(m);this.site=site;
    }
    void undo(Minecraft m,Site s){s.undo(m);site=s;}
    boolean riding(){return active instanceof Ride||active instanceof VillagerTransport;}
    boolean mining(){return active!=null&&active.mining()||standalone!=null&&standalone.mining()||site!=null&&site.mining();}
    boolean ownsScreen(Minecraft m){return active!=null&&active.ownsScreen(m)||standalone!=null&&standalone.ownsScreen(m)||site!=null&&site.ownsScreen(m);}
    void close(Minecraft m,String reason){
        if(request!=null)request.cancel(true);
        if(pendingEdit){event("editCancelled",reason);return;}
        if(index<plan.size()){savedQueue=List.copyOf(remaining());savedWorld=world;}
        else if(complete)savedQueue=List.of();
        event("stop",reason);orderReport(m,reason);
        if(active!=null)active.cancel(m);
        if(standalone!=null)standalone.cancel(m);
        if(site!=null)site.pause(reason);
        if(!plan.isEmpty()&&!designing&&site==null){
            checkpoint(reason);Journal.note(world,goal,plan,index,reason);
        }
    }
    void checkpoint(String status){
        if(standalone!=null||pendingEdit||plan.isEmpty())return;
        int[] dest=destination==null?null:new int[]{destination.getX(),destination.getY(),destination.getZ()};
        Journal.save(path(),new Save(goal,plan,index,dest,status,complete,rules.initial,active instanceof Storage s?s.snapshot():transfer,more,stage,authority,completed,requests,Minecraft.getInstance().player==null?null:inventory(Minecraft.getInstance()),edited));
    }
    String tick(Minecraft m){
        if(level!=m.level || !Sense.solo(m) || m.player.getHealth()<hp)throw new IllegalStateException("世界切换或受到伤害");
        if(site==null&&standalone==null&&rules.sunset&&!returning&&Math.floorMod(m.level.getOverworldClockTime(),24000)>=10500){
            if(request!=null){request.cancel(true);request=null;}
            if(active!=null)active.cancel(m);
            returning=true;active=null;destination=null;index=0;use(List.of(Directive.make("home","base",1)));
        }
        if(showPreview&&active==null&&request==null&&site==null&&!plan.isEmpty()){
            m.gui.setScreen(new Dashboard(8));return null;
        }
        if(++age>72000)throw new IllegalStateException("已运行一小时，进度已保存");
        if(standalone!=null){
            if(standalone.tick(m))return "已执行 · "+standalone.status();detail=standalone.status();
        }else if(site!=null){
            if(site.tick(m))return site.outcome();
            detail=site.progress();
        }else if(request!=null){
            if(!designing&&guard!=null&&guard.stale(m))throw new IllegalStateException("现场变化，已废弃回复");
            if(request.isDone()){
                String raw;
                try{raw=request.join();}catch(Exception ex){
                    if(ModelTransport.retry(ex)&&transportTries<Control.cfg.retries&&requests<Control.cfg.limit()&&planner.equals(Pilot.brain)){
                        permit();transportTries++;event("retry",Map.of("attempt",transportTries,"reason",ModelTransport.reason(ex)));
                        request=planner.ask(lastPrompt,lastInput,lastLimit,designing?"建筑":"规划",transportTries);
                        detail="同一模型重试 "+transportTries;return null;
                    }
                    throw new IllegalStateException(Brain.problem(ex));
                }
                request=null;
                try{
                    if(designing){
                        var d=Design.parse(raw);
                        Site.preview(m,goal,raw,d,anchor,facing);
                        return "方案已保存，按 K 查看蓝图";
                    }
                    var steps=Directive.parse(raw,goal);
                    var obj=JsonParser.parseString(raw).getAsJsonObject();
                    more=obj.has("more")&&obj.get("more").isJsonPrimitive()&&obj.get("more").getAsBoolean()&&steps.size()>=8;
                    if(more&&stage>=5)throw new IllegalStateException("已到分段规划上限");
                    if(steps.getFirst().op().equals("design")){if(!Directive.building(goal))throw new IllegalArgumentException("未请求建筑");design();return null;}
                    use(rules.normalize(m,steps));
                }catch(IllegalArgumentException | JsonParseException | NullPointerException bad){
                    if(repairs++>=1)throw new IllegalStateException("方案未通过校验，请缩小范围或换一种描述");
                    if(designing){send(planner,Design.prompt(),redact(goal)+"\n请修正格式并精简 JSON。",1800);}
                    else planNext(m,"上次动作格式无效，请按允许的技能重写。");
                    detail="方案不合规，正在重新规划";
                }
            }
        }else if(next>0)next--;
        else {
            if(index>=plan.size())throw new IllegalStateException("未找到下一步");
            var d=plan.get(index);
            try{
            if(active==null){
                if(condition!=null&&!condition.test(m)){
                    complete=true;more=false;event("conditionSkipped",index);return "条件不满足，已跳过剩余步骤";
                }
                if(rules.threshold>0&&index==0&&Workshop.count(m,d.item())>=rules.threshold){
                    complete=true;event("result","库存已达到触发线，跳过补给");return "库存已达到触发线，无需补给";
                }
                if(Set.of("gather","mine","farm","hunt","ride").contains(d.op())&&(m.player.getHealth()<10||m.player.getFoodData().getFoodLevel()<=6))
                    throw new IllegalStateException("生命或饥饿状况不适合高风险操作，请先补给");
                int reserve=Combat.returnMeals(m);
                if(reserve>0&&Combat.availableFood(m)<=reserve&&Set.of("mine","ride","hunt").contains(d.op())&&!d.item().equals("food"))
                    throw new IllegalStateException("口粮已到返程线，请补给或在受阻与撤退中选路标");
                switch(d.op()){
                    case "point" -> active=Objects.requireNonNull(point);
                    case "ride" -> active=d.item().equals("glide")?new Glide(d):new Ride(d);
                    case "waypoint" -> {
                        destination=new BlockPos(d.x(),d.y(),d.z());
                        active=new Atlas.Travel(destination,0);
                    }
                    case "walk" -> {
                        if(destination==null)destination=m.player.blockPosition().offset(d.x(),d.y(),d.z());
                        active=new Atlas.Travel(destination,0);
                    }
                    case "deposit","take" -> active=new Storage(d.item(),d.n(),d.op().equals("deposit")).restore(transfer);
                    case "gather" -> active=new Gather(d.n(),true);
                    case "craft" -> active=Supply.allowed(goal,d)
                        ?new Supply(d.item()):new Workshop(d.item(),d.n());
                    case "equip" -> active=Workshop.equip(d.item(),d.n());
                    default -> active=FieldSkills.create(m,d);
                }
                checkpoint("执行中");event("start",d);
            }
            boolean done=active.tick(m);
            detail=active.status();
            if(done){
                if(d.op().equals("mine")&&Workshop.count(m,d.item())<d.n())
                    throw new IllegalStateException("采矿返程后材料仍不足，需检查工具与火把");
                if(d.op().equals("smelt")&&Workshop.count(m,Smelter.output(d.item()))<d.n())
                    throw new IllegalStateException("熔炼成品不足，需检查原料和燃料");
                active.cancel(m);completed.add(d.op()+" "+d.item()+" "+d.n());event("result",detail);
                index++;transfer=null;destination=null;active=null;next=3;
                if(index>=plan.size()&&more&&!returning&&planner!=null){
                    more=false;stage++;plan=List.of();index=0;planNext(m,"第 "+stage+" 阶段完成，继续原目标");return null;
                }
                if(index>=plan.size()){
                    if(returning){complete=true;return "已提前返家，原任务未全部完成";}
                    complete=true;if(!edited&&condition==null&&point==null&&replans==0)Journal.learn(goal,plan);
                    return (usedMemory?"记忆复用成功 · ":"任务完成 · ")+detail;
                }
                checkpoint("上一步已验证");
            }
            }catch(IllegalStateException failure){
                String cause=Objects.toString(failure.getMessage(),"动作受阻");
                event("failure",cause);Recovery.note(m,cause);
                if(condition!=null||edited||planner==null||replans>=2||!Set.of("craft","smelt","gather","mine","find","pickup","walk").contains(d.op())
                    ||cause.matches(".*(鼠标|已满|背包空间|容器|权限|危险|切换|暂停).*"))throw failure;
                if(active!=null)active.cancel(m);
                active=null;destination=null;replans++;
                checkpoint("等待模型重新规划");
                String issue=d.op()+" "+d.item()+" · "+cause;
                plan=List.of();index=0;planNext(m,issue);
            }
        }
        if(age==1 || ++epoch>=15){
            epoch=0;
            Pilot.notice(m,(plan.isEmpty()?"":(index+1)+"/"+plan.size()+"  ")+detail+" "+ModelTransport.status(request)+"  ·  J 停止");
        }
        return null;
    }
}
