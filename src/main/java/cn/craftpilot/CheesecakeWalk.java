package cn.craftpilot;

import cheesecake.api.*;
import cheesecake.api.pathing.goals.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/** Loaded only when the optional Fabric module is present. No chat commands. */
final class CheesecakeWalk {
    private final ICheesecake bot;
    private final Goal goal;
    private final List<Runnable> restore=new ArrayList<>();
    private BlockPos last;
    private int idle,age;
    private boolean started,sprintOwner;

    CheesecakeWalk(BlockPos target,double radius) {
        bot=CheesecakeAPI.getProvider().getPrimaryCheesecake();
        goal=radius<1?new GoalBlock(target):new GoalNear(target,(int)radius);
    }

    private <T> void override(Settings.Setting<T> setting,T value) {
        T old=setting.value;
        restore.add(()->{if(Objects.equals(setting.value,value))setting.value=old;});
        setting.value=value;
    }

    void start(boolean sprint) {
        configure(sprint);
        bot.getCustomGoalProcess().setGoalAndPath(goal);
        Pilot.LOG.info("CraftPilot: Cheesecake walking");
    }
    private void configure(boolean sprint) {
        var path=bot.getPathingBehavior();
        if(path.hasPath() || path.getInProgress().isPresent() ||
            bot.getCustomGoalProcess().isActive() || bot.getMineProcess().isActive() ||
            bot.getBuilderProcess().isActive() || bot.getFollowProcess().isActive() ||
            bot.getExploreProcess().isActive() || bot.getFarmProcess().isActive() ||
            bot.getGetToBlockProcess().isActive() || bot.getElytraProcess().isActive())
            throw new IllegalStateException("Cheesecake 正在执行其他任务，请先停止它");
        var s=CheesecakeAPI.getSettings();
        override(s.allowBreak,false);
        override(s.allowBreakAnyway,List.of());
        override(s.allowPlace,false);
        override(s.allowInventory,false);
        override(s.allowParkour,false);
        override(s.allowParkourPlace,false);
        override(s.allowWaterBucketFall,false);
        override(s.maxFallHeightNoWater,2);
        boolean oldSprint=s.allowSprint.value;
        restore.add(()->{if(s.allowSprint.value==sprintOwner)s.allowSprint.value=oldSprint;});
        s.allowSprint.value=sprintOwner=sprint;
        override(s.sprintAscends,false);
        override(s.disconnectOnArrival,false);
        override(s.assumeWalkOnWater,false);
        override(s.assumeWalkOnLava,false);
        override(s.allowWalkOnMagmaBlocks,false);
        var avoid=new ArrayList<>(s.blocksToAvoid.value);
        avoid.addAll(List.of(Blocks.WATER,Blocks.LAVA,Blocks.POWDER_SNOW,Blocks.FIRE,Blocks.SOUL_FIRE,
            Blocks.SWEET_BERRY_BUSH,Blocks.WITHER_ROSE,Blocks.CAMPFIRE,Blocks.SOUL_CAMPFIRE,
            Blocks.NETHER_PORTAL,Blocks.END_PORTAL,Blocks.END_GATEWAY));
        override(s.blocksToAvoid,avoid);
        started=true;
    }
    static RunStep activity(String mode,String item,int amount){
        return new Activity(mode,item,amount);
    }
    // The same movement limits and reversible settings apply to the optional community processes.
    private static final class Activity implements RunStep {
        final String mode,item;
        final int amount;
        CheesecakeWalk session;
        cheesecake.api.process.ICheesecakeProcess process;
        net.minecraft.world.entity.Entity target;
        int ticks,initial,near,harvested;
        String message="检查社区模组";
        Activity(String mode,String item,int amount){this.mode=mode;this.item=item;this.amount=amount;}
        public String status(){return message;}
        public void cancel(net.minecraft.client.Minecraft m){
            if(session==null)return;
            var old=session;session=null;
            try{
                if(process!=null&&process.isActive()){
                    process.onLostControl();
                    try{old.bot.getPathingBehavior().forceCancel();}
                    finally{old.bot.getInputOverrideHandler().clearAllKeys();}
                }
            }finally{old.close();}
        }
        public boolean tick(net.minecraft.client.Minecraft m){
            if(++ticks>1800)throw new IllegalStateException("社区任务超时，已停止");
            var p=m.player;
            if(Atlas.restricted())throw new IllegalStateException("已设置禁区或活动范围，外部跟随和农场路线已停用");
            if(session==null){
                if(mode.equals("follow")){
                    target=m.level.getEntities(p,p.getBoundingBox().inflate(24),e->
                        e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive() && !e.isInvisibleTo(p)
                        && Combat.id(e).equals(item)&&p.hasLineOfSight(e)).stream()
                        .min(Comparator.comparingDouble(e->p.distanceToSqr(e))).orElseThrow(()->new IllegalStateException("附近没有可见的 "+item));
                }
                initial=Workshop.count(m,item);
                session=new CheesecakeWalk(p.blockPosition(),0);
                session.configure(SprintLine.canRun(m));
                var settings=CheesecakeAPI.getSettings();
                if(mode.equals("farm")){
                    session.override(settings.farmUsingSelection,false);
                    session.override(settings.replantCrops,true);
                    session.override(settings.replantNetherWart,true);
                    session.override(settings.allowInventory,true);
                    var farm=session.bot.getFarmProcess();process=farm;
                    farm.farm(12,p.blockPosition());
                }else{
                    session.override(settings.followRadius,3);
                    session.override(settings.followTargetMaxDistance,28);
                    var follow=session.bot.getFollowProcess();process=follow;
                    follow.follow(e->e==target);
                }
            }
            if(mode.equals("farm")){
                int delta=Workshop.count(m,item)-initial;
                message="农田收获与补种 · "+item+" +"+delta+"/"+amount;
                if(delta>=amount){
                    if(++harvested>=24||!process.isActive()){cancel(m);return true;}
                    message="已收获，等待补种";return false;
                }
            }else{
                if(!target.isAlive()||p.distanceToSqr(target)>28*28)throw new IllegalStateException("跟随目标已丢失");
                if(p.distanceToSqr(target)<=36)near++;
                message="跟随 "+item+" · "+near/20+"/"+amount+" 秒";
                if(near>=amount*20){cancel(m);return true;}
            }
            if(ticks>12&&!process.isActive())throw new IllegalStateException("附近任务结束，未达到目标数量或时长");
            return false;
        }
    }

    boolean running(BlockPos here,boolean sprint) {
        var settings=CheesecakeAPI.getSettings();
        if(settings.allowSprint.value!=sprintOwner||settings.allowBreak.value||settings.allowPlace.value||settings.allowParkour.value||
            bot.getMineProcess().isActive()||bot.getBuilderProcess().isActive()||bot.getFollowProcess().isActive()||bot.getFarmProcess().isActive()
            ||bot.getExploreProcess().isActive()||bot.getElytraProcess().isActive()||bot.getGetToBlockProcess().isActive())
            throw new IllegalStateException("检测到外部寻路或设置变更，方舟停止接管");
        settings.allowSprint.value=sprintOwner=sprint;
        var process=bot.getCustomGoalProcess();
        if(process.isActive() && process.getGoal()!=goal)
            throw new IllegalStateException("Cheesecake 已切换目标，方舟暂停");
        if(!here.equals(last)){last=here;idle=0;}
        return ++idle<120 && (++age<=10 || process.isActive() || bot.getPathingBehavior().isPathing());
    }

    void close() {
        try {
            if(!started)return;
            started=false;
            var process=bot.getCustomGoalProcess();
            if(process.getGoal()==goal || (!process.isActive() && bot.getPathingBehavior().getGoal()==goal)){
                try {bot.getPathingBehavior().forceCancel();}
                finally {bot.getInputOverrideHandler().clearAllKeys();}
            }
        } finally {
            restore.forEach(Runnable::run);
            restore.clear();
        }
    }
}
