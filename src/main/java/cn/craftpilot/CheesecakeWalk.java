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
    private boolean started;

    CheesecakeWalk(BlockPos target,double radius) {
        bot=CheesecakeAPI.getProvider().getPrimaryCheesecake();
        goal=radius<1?new GoalBlock(target):new GoalNear(target,(int)radius);
    }

    private <T> void override(Settings.Setting<T> setting,T value) {
        T old=setting.value;
        restore.add(()->setting.value=old);
        setting.value=value;
    }

    void start(boolean sprint) {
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
        override(s.allowSprint,sprint);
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
        bot.getCustomGoalProcess().setGoalAndPath(goal);
        Pilot.LOG.info("CraftPilot: Cheesecake walking");
    }

    boolean running(BlockPos here,boolean sprint) {
        CheesecakeAPI.getSettings().allowSprint.value=sprint;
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
