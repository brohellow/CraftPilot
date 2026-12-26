package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Blocks;

/**
 * One water crossing on the way to a longer-range goal. Plan both shores before
 * stepping in. Only calm, loaded surface cells with open air are traversable.
 */
final class WaterCrossing implements RunStep {
    private record Bank(BlockPos pos,int length){}
    private record Lane(BlockPos pos,Bank entry,Lane previous,int length){}
    private final BlockPos goal;
    private final Deque<Bank> dry=new ArrayDeque<>();
    private final Deque<Lane> wet=new ArrayDeque<>();
    private final Set<BlockPos> landSeen=new HashSet<>(),waterSeen=new HashSet<>();
    private final Deque<BlockPos> path=new ArrayDeque<>();
    private Navigator approach;
    private Navigator.Terrain memo;
    private BlockPos origin,exit;
    private Lane best;
    private double score;
    private int ticks,stalled,airTicks,replans,settled;
    private boolean keys,rescue,planned;
    private String message="核对入水点、畅通水面和上岸点";

    WaterCrossing(BlockPos goal){
        this.goal=Objects.requireNonNull(goal).immutable();
    }
    public String status(){return message;}
    private void input(Minecraft m,boolean up,boolean jump){
        if(up||jump||keys){m.options.keyUp.setDown(up);m.options.keyJump.setDown(jump);}
        keys=up||jump;
    }
    public void cancel(Minecraft m){
        if(approach!=null)approach.cancel(m);
        approach=null;input(m,false,false);
    }
    private static boolean surface(Minecraft m,BlockPos q){
        var world=m.level;
        if(!world.isLoaded(q)||!world.getWorldBorder().isWithinBounds(q)||Atlas.forbidden(q))return false;
        var s=world.getBlockState(q);
        if(!(s.is(Blocks.WATER)||s.is(Blocks.SEAGRASS)||s.is(Blocks.KELP)||s.is(Blocks.KELP_PLANT)
            ||s.is(Blocks.TALL_SEAGRASS))||!s.getFluidState().isSource())return false;
        for(int y=1;y<=3;y++)if(!world.getBlockState(q.above(y)).isAir())return false;
        return !world.getBlockState(q.below()).is(Blocks.MAGMA_BLOCK);
    }
    private static double distance(BlockPos p,BlockPos q){
        return Math.hypot(p.getX()-q.getX(),p.getZ()-q.getZ());
    }
    /** Sample a short strip so a failed path in a dry forest doesn't launch a river survey. */
    static boolean ahead(Minecraft m,BlockPos goal){
        var start=m.player.blockPosition();
        double d=distance(start,goal);
        if(d<4)return false;
        int found=0;
        for(int n=1;n<=Math.min(25,d);n++){
            var q=start.offset((int)Math.round(n*(goal.getX()-start.getX())/d),0,
                (int)Math.round(n*(goal.getZ()-start.getZ())/d));
            for(int y=1;y>=-7;y--){
                if(surface(m,q.above(y))){if(++found>=3)return true;break;}
            }
        }
        return false;
    }
    private void begin(Minecraft m){
        var p=m.player;origin=p.blockPosition().immutable();
        score=Double.POSITIVE_INFINITY;
        if(p.isInWater()){
            for(int y=-1;y<=3;y++){
                var q=origin.above(y);
                if(surface(m,q)){
                    wet.add(new Lane(q,null,null,0));waterSeen.add(q);return;
                }
            }
            origin=null;
            if(++airTicks>56)throw new IllegalStateException("不能安全浮出水面");
            input(m,false,true);return;
        }
        if(!new Navigator.Terrain(m.level).stand(origin))throw new IllegalStateException("渡水前没有安全落脚点");
        dry.add(new Bank(origin,0));landSeen.add(origin);
    }
    private void banks(Minecraft m,Navigator.Terrain grid,Bank bank){
        var q=bank.pos;
        for(var d:Direction.Plane.HORIZONTAL){
            var b=q.relative(d);
            BlockPos w=surface(m,b)?b:surface(m,b.below())?b.below():null;
            if(w!=null){
                if(waterSeen.add(w))wet.add(new Lane(w,bank,null,1));
                continue;
            }
            if(bank.length>=28)continue;
            if(!grid.stand(b)){
                if(grid.stand(b.above()))b=b.above();
                else if(grid.stand(b.below()))b=b.below();
                else continue;
            }
            if(grid.transition(q,b)&&landSeen.add(b))dry.add(new Bank(b,bank.length+1));
        }
    }
    private void survey(Minecraft m,Navigator.Terrain grid,Lane lane){
        for(var d:Direction.Plane.HORIZONTAL){
            var q=lane.pos.relative(d);
            if(surface(m,q)){
                if(lane.length<112&&waterSeen.add(q))wet.add(new Lane(q,lane.entry,lane,lane.length+1));
                continue;
            }
            var bank=grid.stand(q)?q:grid.stand(q.above())?q.above():null;
            if(bank==null||!grid.open(bank.above(2))||landSeen.contains(bank))continue;
            double remaining=distance(bank,goal);
            if(lane.entry!=null&&(distance(origin,goal)-remaining<3||distance(bank,lane.entry.pos)<2))continue;
            double cost=lane.length+(lane.entry==null?0:lane.entry.length*.7);
            double value=rescue?cost:remaining+cost*.24;
            if(value<score){best=lane;exit=bank;score=value;}
        }
    }
    private void plan(Minecraft m){
        if(memo==null||memo.world!=m.level)memo=new Navigator.Terrain(m.level);
        var grid=memo;
        if(m.player.isInWater())input(m,false,true);
        long deadline=Perf.slice();
        for(int i=0;i<112;i++){
            if(i>0&&(i&7)==0&&Perf.expired(deadline))break;
            if(!dry.isEmpty()){banks(m,grid,dry.remove());continue;}
            if(wet.isEmpty()||waterSeen.size()>14000||rescue&&best!=null){
                if(best==null)throw new IllegalStateException("未在已加载水面找到可安全到达的对岸");
                for(var node=best;node!=null;node=node.previous)path.addFirst(node.pos);
                if(best.entry!=null)approach=new Navigator(best.entry.pos,0);
                dry.clear();wet.clear();landSeen.clear();waterSeen.clear();planned=true;return;
            }
            survey(m,grid,wet.remove());
        }
        message="寻找河岸和安全水路 · 已检查 "+(landSeen.size()+waterSeen.size())+" 格";
    }
    private void retreat(Minecraft m){
        if(++replans>2)throw new IllegalStateException("水面环境已变化，无法安全靠岸");
        cancel(m);rescue=true;planned=false;exit=null;best=null;origin=null;path.clear();
        dry.clear();wet.clear();landSeen.clear();waterSeen.clear();stalled=0;
        input(m,false,true);message="路线受阻，优先返回附近的干岸";
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>5000||!p.isAlive()||p.isPassenger()||p.isInLava())
            throw new IllegalStateException("渡水被中断或超时");
        if(p.isUnderWater()&&p.getAirSupply()<100){
            if(approach!=null){approach.cancel(m);approach=null;}
            input(m,false,true);message="氧气不足，优先上浮";return false;
        }
        if(origin==null){
            if(!p.onGround()&&!p.isInWater())return false;
            begin(m);if(origin==null)return false;
        }
        if(!planned){
            long start=System.nanoTime();
            try{plan(m);}finally{Perf.record(m,"water",start,landSeen.size()+waterSeen.size());}
            return false;
        }
        if(approach!=null){
            if(!approach.tick(m)){message="步行至入水点 · "+approach.status();return false;}
            approach=null;
        }
        if(p.isUnderWater()){
            input(m,false,true);message="浮出水面换气";
            if(++airTicks>55)retreat(m);
            return false;
        }
        airTicks=0;
        if(++stalled>100){retreat(m);return false;}
        var grid=new Navigator.Terrain(m.level);
        if(ticks%4==0)Navigator.showPath(path);
        var q=path.isEmpty()?exit:path.getFirst();
        if(!grid.stand(exit)||!path.isEmpty()&&!surface(m,q)){retreat(m);return false;}
        double x=q.getX()+.5-p.getX(),z=q.getZ()+.5-p.getZ(),distance=Math.hypot(x,z);
        if(distance>2.5){retreat(m);return false;}
        if(!path.isEmpty()&&distance<.31){path.remove();stalled=0;return false;}
        if(path.isEmpty()&&p.onGround()&&!p.isInWater()&&p.blockPosition().equals(exit)){
            input(m,false,false);message="已上岸，等待站稳";
            if(p.getDeltaMovement().horizontalDistance()<.05&&++settled>=2)return true;
            return false;
        }
        p.setYRot((float)Math.toDegrees(Math.atan2(-x,z)));
        p.setXRot(-12);
        input(m,distance>.12,p.isInWater()||path.isEmpty()&&p.getY()<exit.getY());
        message=path.isEmpty()?"登上干岸":"沿水面前进 · 剩余 "+path.size()+" 格";
        return false;
    }
}
