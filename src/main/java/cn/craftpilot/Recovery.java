package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;

/** Suggestions stay local and require an explicit click. No interrupted operation is silently reissued. */
final class Recovery {
    private static java.lang.ref.WeakReference<Object> level=new java.lang.ref.WeakReference<>(null);
    private static String reason="";
    static void note(Minecraft m,String text){
        if(m.level==null||text==null||text.isBlank())return;
        level=new java.lang.ref.WeakReference<>(m.level);reason=text;
    }
    static String last(Minecraft m){return level.get()==m.level&&!reason.isEmpty()?reason:"本次进入世界后暂无失败记录";}
    static boolean safe(Minecraft m,BlockPos p){
        if(!m.level.isLoaded(p)||!m.level.getWorldBorder().isWithinBounds(p)||Atlas.forbidden(p)
            ||!new Navigator.Terrain(m.level).stand(p))return false;
        for(var q:BlockPos.betweenClosed(p.offset(-1,-1,-1),p.offset(1,1,1))){
            var b=m.level.getBlockState(q);
            if(!b.getFluidState().isEmpty()||b.is(net.minecraft.world.level.block.Blocks.FIRE)
                ||b.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)||b.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW))return false;
        }
        return m.level.getEntities(m.player,new AABB(p).inflate(6),e->e.isAlive()&&e instanceof Enemy).isEmpty();
    }
    static List<BlockPos> exits(Minecraft m){
        var data=Atlas.load(m);var here=m.player.blockPosition();var result=new ArrayList<BlockPos>();
        var ordered=new ArrayList<BlockPos>();
        for(var q:data.trail.reversed())ordered.add(q.pos());
        for(String name:List.of("矿口","家"))if(data.places.containsKey(name))ordered.add(data.places.get(name).pos());
        for(var q:ordered){
            if(q.distSqr(here)<4||q.distSqr(here)>96*96||!result.isEmpty()&&q.distSqr(result.getFirst())<36)continue;
            if(safe(m,q))result.add(q);
            if(result.size()==2)break;
        }
        return result;
    }
    static void retrace(Minecraft m){
        var path=new ArrayDeque<BlockPos>();
        var here=m.player.blockPosition();
        for(var point:Atlas.load(m).trail.reversed()){
            var q=point.pos();
            if(q.distSqr(here)<4)continue;
            if(q.distSqr(here)>32*32||!safe(m,q)||path.size()>=12)break;
            path.add(q);here=q;
        }
        if(path.isEmpty())throw new IllegalStateException("没有连续且可复核的返程路标");
        var job=new Mission(m,"沿原路退回");
        job.direct(new RunStep(){
            Atlas.Travel leg;
            public String status(){return "按原路退回 · 剩余 "+path.size()+" 个落脚点";}
            public void cancel(Minecraft client){if(leg!=null)leg.cancel(client);}
            public boolean tick(Minecraft client){
                if(path.isEmpty())return true;
                if(leg==null){
                    if(!safe(client,path.getFirst()))throw new IllegalStateException("原路已变化，请重选备用出口");
                    leg=new Atlas.Travel(path.getFirst(),0);
                }
                if(!leg.tick(client))return false;
                leg.cancel(client);leg=null;path.removeFirst();return path.isEmpty();
            }
        });
        m.gui.setScreen(null);Pilot.job=job;
    }
    static void retreat(Minecraft m,BlockPos p){
        if(!safe(m,p))throw new IllegalStateException("落脚点已变化，请刷新后重选");
        var job=new Mission(m,"返回已复核的路标");
        job.direct(new Atlas.Travel(p,0));m.gui.setScreen(null);Pilot.job=job;
    }
}
