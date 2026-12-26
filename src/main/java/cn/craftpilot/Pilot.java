package cn.craftpilot;

import com.google.gson.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.*;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

public final class Pilot {
    static Brain brain;
    static Experience memory;
    static final String EXPLORE="自主探索。先看 mineable，有原木时优先用 mine 采集一块原木，然后结束。没有原木时尝试安全移动寻找，不破坏其他方块，不建房。";
    static String status="待命";
    static final Logger LOG=Logger.getLogger("CraftPilot");
    private static boolean k,j;
    private static LocalPlayer last;
    private static Task task;
    static CompletableFuture<?> pending(){return run!=null?run.pending():job!=null?job.pending():task!=null?task.pending:null;}
    static Mission job;
    static SurvivalRun run;
    static Crew crew;
    private static final Gson JSON=new Gson();
    public static boolean mining(){return (run!=null && run.mining())||(task!=null && task.mining!=null)||(job!=null&&job.mining());}
    static boolean active(){return task!=null||job!=null||run!=null||crew!=null;}
    public static void tick(Minecraft m) {
        PlayerDemo.tick(m);
        if(!active()){advanceTick(m);return;}
        long begin=System.nanoTime();
        try{advanceTick(m);}finally{Perf.frame(begin);}
    }
    private static void advanceTick(Minecraft m) {
        try {
            var future=pending();
            if(Control.intercept(m,future))return;
            if(crew!=null){String end=crew.advance(m);if(end!=null)stop(m,end);return;}
            if(m.player!=null&&m.level!=null&&Sense.solo(m)&&m.gui.screen()==null&&!m.isPaused()){
                if(active()||Control.cfg.mapIdle)Atlas.observe(m);
                if(active()){
                      Atlas.dangers(m);
                      if(Atlas.restricted()&&Atlas.crossing(m)){stop(m,"前方进入禁区或超出边界，已停止移动");return;}
                  }
            }
            if(run!=null){
                last=m.player;
                boolean open=InputConstants.isKeyDown(m.getWindow(),75),brake=InputConstants.isKeyDown(m.getWindow(),74);
                boolean pressed=open&&!k,halt=brake&&!j;k=open;j=brake;
                if(halt||!m.isWindowActive()&&!Control.lab(m)){stop(m,halt?"已急停":"窗口已切出，通关暂停");return;}
                if(pressed && m.player!=null && (m.gui.screen()==null || run.ownsScreen(m))){
                    stop(m,"打开面板，已保存通关进度");Journal.flush();m.gui.setScreen(new RunScreen());return;
                }
                String result=run.tick(m);
                if(result!=null)stop(m,result);
                return;
            }
            if(last!=m.player){
                stop(m,"已切换角色");
                last=m.player;
                if(last!=null){load();String components=Integration.checkComponents();
                    notice(m,"K 打开方舟助手，J 急停"+(components.isEmpty()?"":" · "+components));}
            }
            if(m.player==null || m.level==null || m.gameMode==null){stop(m,"已离开世界");return;}
            boolean open=InputConstants.isKeyDown(m.getWindow(),75), brake=InputConstants.isKeyDown(m.getWindow(),74);
            boolean pressed=open&&!k,halt=brake&&!j;k=open;j=brake;
            if(halt || (m.gui.screen()!=null && (job==null||!job.ownsScreen(m))) || m.gui.overlay()!=null || !m.isWindowActive() || m.isPaused()
                || !m.player.isAlive() || m.player.isSpectator() || m.player.isPassenger()&&(job==null||!job.riding()) || m.player.isOnFire()
                || m.player.isInLava() || m.player.getHealth()<=6 || (task!=null && (task.world!=m.level || m.player.getHealth()<task.hp))){
                stop(m,halt?"已急停":!m.isWindowActive()?"游戏窗口已切出，任务暂停":m.gui.screen()!=null?"打开界面，任务暂停":m.isPaused()?"游戏已暂停":"角色状态变化，任务暂停");return;
            }
            if(pressed){
                stop(m,"已停止");load();m.gui.setScreen(new Panel());return;
            }
            if(job!=null){
                String done=job.tick(m);
                if(done!=null)stop(m,done);
            }else if(task!=null)task.advance(m);
        } catch(Exception ex) {
            String msg=ex instanceof IllegalStateException&&ex.getMessage()!=null ? ex.getMessage():"操作失败，已停机";
            Recovery.note(m,msg);stop(m,msg);LOG.warning("tick: "+ex.getClass().getSimpleName()+" / "+msg);
        }
    }
    static void load(){
        try{
            var dir=FabricLoader.getInstance().getConfigDir();
            brain=Brain.load(dir.resolve("craftpilot.json"));
            Journal.init();
            if(memory==null)memory=new Experience(Journal.HOME.resolve("observations.json"));
        }
        catch(Exception e){brain=null;}
    }
    static void start(Minecraft m,String goal,boolean ai) {
        stop(m,"更换任务");
        if(SurvivalRun.matches(goal)){m.gui.setScreen(new RunScreen());return;}
        if(m.player==null || m.level==null || goal.isBlank() || (ai && brain==null))return;
        boolean control=Action.local(goal)!=null||goal.matches("(?is).*(左转|右转|转身|后退|前进|左移|右移|跳一下|跳跃|看向|往前走|向前走|向后走|朝向|放置方块|转视角|jump|turn left|turn right|move forward).*");
        if(goal.matches("(?is).*(捡|拾取|掉落|采集|砍树|钓鱼|喂|收割|存入|取出|pickup|collect|harvest).*"))control=false;
        if(!Directive.local(goal).isEmpty() || (ai&&Sense.solo(m)&&!goal.equals(EXPLORE)&&!control)){
            mission(m,goal,ai,false);return;
        }
        task=new Task(m,goal,ai);
        if(!ai) {
            Action a=Action.local(goal);
            if(a==null){stop(m,"未知口令");return;}
            task.begin(m,a);
        }
    }
    static void mission(Minecraft m,String goal,boolean ai,boolean design){
        stop(m,"更换任务");
        try{
            var j=new Mission(m,goal);j.prepare(m,design,ai);job=j;
        }catch(Exception ex){notice(m,ex instanceof IllegalStateException?ex.getMessage():"任务启动失败");}
    }
    static void resume(Minecraft m){
        stop(m,"切换任务");
        try{job=Mission.resume(m);}catch(Exception ex){Control.previewNext=false;notice(m,ex.getMessage());}
    }
    static void construct(Minecraft m,Site site){
        stop(m,"启动建筑");
        try{var j=new Mission(m,site.data.request());j.construct(m,site);job=j;}
        catch(Exception e){notice(m,e.getMessage());}
    }
    static void notice(Minecraft m,String s){
        status=s;
        if(active()&&Control.cfg.speech)Control.speak(m,s);
        if(m.player!=null)m.player.sendOverlayMessage(Component.literal("方舟  ·  "+s));
    }
    static void survive(Minecraft m){survive(m,false);}
    static void survive(Minecraft m,boolean advise){survive(m,advise,"");}
    static void survive(Minecraft m,boolean advise,String test){
        stop(m,"切换任务");
        try{run=new SurvivalRun(m,advise,test);notice(m,"生存挑战已启动 · J 急停");}
        catch(IllegalStateException ex){notice(m,ex.getMessage());}
    }
    static void stop(Minecraft m,String s){
        boolean active=active();
        try{finish(m,s);}finally{if(active)Control.release(m);}
    }
    private static void finish(Minecraft m,String s){
        if(crew!=null){var old=crew;crew=null;old.release(m);notice(m,s);}
        if(run!=null){
            var old=run;
            try{old.close(m,s);}finally{run=null;notice(m,s);}
        }
        if(job!=null){
            Mission old=job;
            try{old.close(m,s);}finally{job=null;notice(m,s);}
        }
        if(task==null)return;
        Task old=task;task=null;old.release();
        if(old.mining!=null && m.gameMode!=null)m.gameMode.stopDestroyBlock();
        if(old.pending!=null)old.pending.cancel(true);
        notice(m,s);
    }
    static String block(Minecraft m,BlockPos pos){
        return BuiltInRegistries.BLOCK.getKey(m.level.getBlockState(pos).getBlock()).toString();
    }
    static JsonObject observe(Minecraft m) {
        LocalPlayer p=m.player;
        JsonObject o=new JsonObject();
        o.addProperty("health",p.getHealth());o.addProperty("hunger",p.getFoodData().getFoodLevel());
        o.addProperty("creative",p.isCreative());o.addProperty("grounded",p.onGround());
        o.addProperty("yaw",Math.round(net.minecraft.util.Mth.wrapDegrees(p.getYRot())));
        o.addProperty("pitch",Math.round(p.getXRot()));o.addProperty("slot",p.getInventory().getSelectedSlot()+1);
        List<String> bar=new ArrayList<>();
        for(int i=0;i<9;i++){
            ItemStack s=p.getInventory().getItem(i);
            bar.add(s.isEmpty()?"empty":BuiltInRegistries.ITEM.getKey(s.getItem())+" x"+s.getCount());
        }
        o.add("hotbar",JSON.toJsonTree(bar));
        List<String> palette=new ArrayList<>();
        for(int y=-1;y<=3;y++){
            int[][] rows=new int[7][7];
            for(int z=-3;z<=3;z++)for(int x=-3;x<=3;x++){
                String name=block(m,p.blockPosition().offset(x,y,z));
                if(!palette.contains(name))palette.add(name);
                rows[z+3][x+3]=palette.indexOf(name);
            }
            int uniform=rows[0][0];
            for(var row:rows)for(int id:row)if(id!=uniform)uniform=-1;
            if(uniform>=0)o.addProperty("y"+y,uniform);else o.add("y"+y,JSON.toJsonTree(rows));
        }
        o.add("palette",JSON.toJsonTree(palette));
        return o;
    }

    private static final class Task {
        final String goal;
        final Brain model;
        final Object world;
        final float hp;
        final List<String> history=new ArrayList<>();
        final Deque<BlockPos> plan=new ArrayDeque<>();
        final Vec3 origin;
        Action action;
        CompletableFuture<Action> pending;Control.Guard guard;
        KeyMapping key;
        int duration,cooldown,steps,age,attempts,placed,waited,transportTries;
        Block material;
        BlockPos verify;
        boolean hut,allowMining;
        String previousOp="";
        int repeated;
        final boolean single;
        BlockPos mining;
        int digTicks,failed;
        Vec3 before;
        String context,dug;
        String context(Minecraft m){
            var p=m.player;
            return (p.isCreative()?"creative":"survival")+"/"+block(m,p.blockPosition().below())+"/"+p.getDirection()+"/"+block(m,p.blockPosition().relative(p.getDirection()));
        }
        void record(Minecraft m,String outcome){
            if(action==null || model==null)return;
            history.add(JSON.toJson(action)+" "+outcome);
            if(memory!=null && Sense.solo(m))memory.add(context,action,outcome);
        }
        void failed(Minecraft m,String why){
            record(m,"failed: "+why);release();
            if(mining!=null)m.gameMode.stopDestroyBlock();
            mining=null;action=null;plan.clear();duration=0;verify=null;
            if(model==null || hut || ++failed>=3)stop(m,why);
            else{notice(m,why+"，尝试调整");cooldown=4;}
        }
        Task(Minecraft m,String goal,boolean ai){
            this.goal=goal;model=ai?brain:null;world=m.level;hp=m.player.getHealth();origin=m.player.position();
            single=!goal.equals(EXPLORE) && goal.matches("(?is).*(一次|一下|一格|一块|一棵|仅做一步|once|one step).*") && !goal.matches("(?is).*(然后|接着|之后|再|then).*");
            allowMining=Sense.solo(m) && (goal.equals(EXPLORE) || goal.matches("(?is).*(挖|采集|砍树|伐木|mine|chop|harvest).*"))
                && !goal.matches("(?is).*(不许|不要采集|禁止|不要挖|别挖|do not|don't).*");
        }
        void release(){if(key!=null){key.setDown(false);key=null;}}
        void begin(Minecraft m,Action a){
            action=a;LocalPlayer p=m.player;before=p.position();context=context(m);dug=null;
            switch(a.op()){
                case "done" -> stop(m,"模型报告完成");
                case "stop" -> stop(m,"已停止");
                case "turn" -> {p.setYRot(p.getYRot()+a.a());p.setXRot(a.b());cooldown=3;}
                case "slot" -> {p.getInventory().setSelectedSlot(a.a()-1);cooldown=3;}
                case "jump" -> {if(!p.onGround()){stop(m,"请先落地");return;}key=m.options.keyJump;duration=2;cooldown=14;}
                case "wait" -> cooldown=a.a();
                case "forward","left","right","back" -> {
                    duration=a.a();
                    key=switch(a.op()){
                        case "forward" -> m.options.keyUp;case "back" -> m.options.keyDown;
                        case "left" -> m.options.keyLeft;default -> m.options.keyRight;
                    };
                    cooldown=5;
                }
                case "mine" -> {
                    BlockPos q=p.blockPosition().offset(a.a(),a.b(),a.c());
                    if(!allowMining || !Sense.solo(m) || Sense.mineHit(m,q)==null || (goal.equals(EXPLORE) && !block(m,q).endsWith("_log"))){
                        failed(m,"此处不允许采集");return;
                    }
                    mining=q;digTicks=0;dug=block(m,q);
                }
                case "hut","place" -> {
                    if(model!=null && (goal.equals(EXPLORE) || !goal.matches("(?is).*(放|搭|建|盖|造|屋|房|place|build|hut|house).*"))){
                        failed(m,"此任务不放置方块");return;
                    }
                    hut=a.op().equals("hut");
                    if(hut && model!=null && !goal.matches("(?is).*(房|屋|庇护|house|hut|shelter).*")){stop(m,"未明确要求建屋");return;}
                    if(!p.onGround()){stop(m,"请站在平地上");return;}
                    if(!(p.getMainHandItem().getItem() instanceof BlockItem item) || !safeMaterial(item)){
                        stop(m,"请手持木板、圆石、石头等普通建筑方块");return;
                    }
                    material=item.getBlock();
                    BlockPos base=p.blockPosition();
                    if(hut){
                        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                            BlockPos q=base.offset(x,-1,z);
                            if(!m.level.getBlockState(q).isFaceSturdy(m.level,q,Direction.UP)){
                                stop(m,"周围 5×5 地面不平");return;
                            }
                            for(int y=0;y<3;y++)if(!m.level.getBlockState(base.offset(x,y,z)).isAir()){
                                stop(m,"需要 5×5、净高 3 格的空地");return;
                            }
                        }
                        int count=0;
                        for(int i=0;i<9;i++){var s=p.getInventory().getItem(i);if(s.getItem()==item)count+=s.getCount();}
                        if(!p.isCreative() && count<55){stop(m,"快捷栏需 55 个同类方块，现有 "+count);return;}
                        for(Action b:Action.hut())plan.add(base.offset(b.a(),b.b(),b.c()));
                    }else plan.add(base.offset(a.a(),a.b(),a.c()));
                    placed=0;attempts=0;
                }
                default -> stop(m,"动作不受支持");
            }
        }
        static boolean safeMaterial(BlockItem item){
            String id=BuiltInRegistries.ITEM.getKey(item).toString();
            return id.matches("minecraft:([a-z_]+_planks|[a-z_]+_log|[a-z_]+_wool|[a-z_]+_concrete|[a-z_]+_terracotta|[a-z_]+_stained_glass|stone|smooth_stone|dirt|cobblestone|cobbled_deepslate|stone_bricks|bricks|glass|terracotta|deepslate_tiles|deepslate_bricks|sandstone|quartz_block)");
        }
        boolean walkable(Minecraft m){
            LocalPlayer p=m.player;
            double angle=Math.toRadians(p.getYRot()+switch(action.op()){
                case "back" -> 180;case "left" -> -90;case "right" -> 90;default -> 0;
            });
            BlockPos b=BlockPos.containing(p.getX()-Math.sin(angle)*0.85,p.getY(),p.getZ()+Math.cos(angle)*0.85);
            var floor=m.level.getBlockState(b.below());
            return p.onGround() && floor.isFaceSturdy(m.level,b.below(),Direction.UP)
                && !block(m,b.below()).matches(".*(magma_block|cactus|campfire|powder_snow)")
                && m.level.getBlockState(b).isAir() && m.level.getBlockState(b.above()).isAir();
        }
        void advance(Minecraft m){
            LocalPlayer p=m.player;
            if(++age>6000){stop(m,"任务超过 5 分钟");return;}
            if(mining!=null){
                if(!Sense.solo(m)){stop(m,"多人环境停用采集");return;}
                if(m.level.getBlockState(mining).isAir()){
                    m.gameMode.stopDestroyBlock();mining=null;cooldown=5;return;
                }
                var hit=Sense.mineHit(m,mining);
                if(hit==null || !block(m,mining).equals(dug) || ++digTicks>200 || !p.onGround()){
                    failed(m,"目标变化或采集超时");return;
                }
                var d=hit.getLocation().subtract(p.getEyePosition());
                p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
                p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
                if(digTicks==1)m.gameMode.startDestroyBlock(mining,hit.getDirection());
                else m.gameMode.continueDestroyBlock(mining,hit.getDirection());
                if(digTicks%5==1)p.swing(InteractionHand.MAIN_HAND);
                return;
            }
            if(duration>0){
                if(key!=m.options.keyJump && !walkable(m)){failed(m,"前方有障碍或落差");return;}
                key.setDown(true);duration--;return;
            }
            release();
            if(cooldown>0){cooldown--;return;}
            if(verify!=null){
                if(m.level.getBlockState(verify).getBlock()!=material){
                    if(++waited<12)return;
                    stop(m,"放置未生效，请检查材料或权限");return;
                }
                verify=null;placed++;attempts=0;
                if(hut)notice(m,"小屋 "+placed+" / 55  ·  J 停止");
            }
            if(!plan.isEmpty()){place(m);return;}
            if(action!=null){
                Vec3 delta=p.position().subtract(before);
                String result=String.format(Locale.ROOT,"delta=%.2f,%.2f,%.2f yaw=%.1f placed=%d",delta.x,delta.y,delta.z,p.getYRot(),placed);
                if(dug!=null)result+=" removed="+dug;
                record(m,result);
                if(goal.equals(EXPLORE) && dug!=null){stop(m,"探索完成，已挖下一块原木");return;}
                if(hut || model==null || single){stop(m,hut?"已放置 55 块，小屋完工":"动作已执行");return;}
                action=null;placed=0;
            }
            if(pending==null){
                if(++steps>Math.min(model.maxSteps(),Control.cfg.limit())){stop(m,"已到 AI 步数上限");return;}
                JsonObject o=observe(m);
                Sense.enrich(m,o,allowMining);
                if(goal.equals(EXPLORE))o.getAsJsonArray("mineable").asList().removeIf(e->!e.getAsJsonArray().get(3).getAsString().endsWith("_log"));
                if(memory!=null && Sense.solo(m))o.add("pastExamples",memory.recall(context(m)));
                Vec3 d=p.position().subtract(origin);
                o.add("displacement",JSON.toJsonTree(new double[]{d.x,d.y,d.z}));
                guard=new Control.Guard(m);pending=model.next(goal,o,history,transportTries);
            }
            if(guard.stale(m)){stop(m,"现场变化，已废弃回复");return;}
            if(!pending.isDone()){if(age%20==1)notice(m,"AI 思考中  "+steps+" / "+model.maxSteps()+"    J 停止");return;}
            try{
                Action a=pending.join();pending=null;transportTries=0;
                repeated=a.op().equals(previousOp)?repeated+1:1;previousOp=a.op();
                if(repeated>3){stop(m,"模型重复动作，已停止");return;}
                notice(m,"AI  ·  "+a.op());begin(m,a);
            }catch(CompletionException ex){
                if(ModelTransport.retry(ex)&&transportTries<Control.cfg.retries&&steps<Math.min(model.maxSteps(),Control.cfg.limit())&&model.equals(Pilot.brain)){
                    transportTries++;pending=null;notice(m,"原模型重试 "+transportTries);return;
                }
                stop(m,Brain.problem(ex));
            }
        }
        void place(Minecraft m){
            LocalPlayer p=m.player;
            BlockPos target=plan.peek();
            if(!m.level.getBlockState(target).isAir() || p.getBoundingBox().intersects(new AABB(target))){
                stop(m,"目标格被占用，已停工");return;
            }
            if(p.getMainHandItem().getItem()!=material.asItem()){
                for(int i=0;i<9;i++)if(p.getInventory().getItem(i).getItem()==material.asItem()){
                    p.getInventory().setSelectedSlot(i);cooldown=2;return;
                }
                stop(m,"快捷栏材料用完");return;
            }
            Vec3 eye=p.getEyePosition();
            for(Direction face:Direction.values()){
                BlockPos support=target.relative(face.getOpposite());
                var s=m.level.getBlockState(support);
                if(s.isAir() || s.hasBlockEntity() || !s.isFaceSturdy(m.level,support,face))continue;
                Vec3 inside=Vec3.atCenterOf(support).relative(face,0.499);
                if(eye.distanceTo(inside)>p.blockInteractionRange())continue;
                BlockHitResult hit=m.level.clip(new ClipContext(eye,inside,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
                if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(support) || hit.getDirection()!=face)continue;
                Vec3 d=inside.subtract(eye);
                p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
                p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
                var result=m.gameMode.useItemOn(p,InteractionHand.MAIN_HAND,hit);
                if(!result.consumesAction()){stop(m,"无法在此放置");return;}
                p.swing(InteractionHand.MAIN_HAND);
                verify=plan.remove();waited=0;cooldown=5;return;
            }
            if(hut && ++attempts<45){
                if(p.onGround() && target.getY()>=p.blockPosition().getY()+2){key=m.options.keyJump;duration=1;}
                return;
            }
            failed(m,"看不到可放置的支撑面，已放 "+placed+" 块");
        }
    }
}
