package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Follow a trunk to its drops and require an inventory delta before counting success. */
final class Gather {
    private final int want;
    private int ticks, cooldown, digTicks, removed;
    private Navigator nav;
    private BlockPos trunk;
    private boolean picking;
    private String message="寻找原木";
    private final Set<BlockPos> blocked=new HashSet<>();
    Gather(int want){this.want=want;}
    String status(){return message;}
    boolean mining(){return digTicks>0;}
    void cancel(Minecraft m){
        if(nav!=null)nav.cancel(m);
        if(digTicks>0 && m.gameMode!=null)m.gameMode.stopDestroyBlock();
        digTicks=0;
    }
    private BlockPos nextTree(Minecraft m){
        BlockPos here=m.player.blockPosition(),best=null;
        double score=Double.MAX_VALUE;
        for(var q:BlockPos.betweenClosed(here.offset(-16,-2,-16),here.offset(16,4,16))){
            if(!m.level.isLoaded(q) || blocked.contains(q) || !Pilot.block(m,q).endsWith("_log"))continue;
            if(q.equals(here.below()) || !natural(m,q))continue;
            double cost=here.distSqr(q)+Math.abs(q.getY()-here.getY())*3;
            if(cost<score){score=cost;best=q.immutable();}
        }
        return best;
    }
    private boolean natural(Minecraft m,BlockPos q){
        // Reject decorative posts without a nearby canopy. This is a heuristic.
        for(int h=1;h<=8;h++){
            var b=q.above(h);
            if(Pilot.block(m,b).endsWith("_leaves"))return true;
            if(!Pilot.block(m,b).endsWith("_log"))break;
            for(var n:List.of(b.east(),b.west(),b.north(),b.south()))
                if(Pilot.block(m,n).endsWith("_leaves"))return true;
        }
        return false;
    }
    boolean tick(Minecraft m){
        var p=m.player;
        int count=Workshop.count(m,"log");
        if(count>=want){cancel(m);return true;}
        if(p.isCreative())throw new IllegalStateException("采木需要生存模式的方块掉落");
        if(p.getInventory().getFreeSlot()<0)throw new IllegalStateException("请留出背包空间");
        if(++ticks>6000 || removed>want+2)throw new IllegalStateException("没有拾取到足够原木，暂停采集");
        if(cooldown>0){cooldown--;return false;}
        if(nav!=null){
            try{
                if(!nav.tick(m)){message=(picking?"拾取 · ":"接近树干 · ")+nav.status();return false;}
                if(!picking && Sense.mineHit(m,trunk)==null){blocked.add(trunk);trunk=null;}
            }catch(IllegalStateException ex){
                nav.cancel(m);
                if(picking || blocked.size()>=5)throw ex;
                blocked.add(trunk);trunk=null;
            }
            nav=null;cooldown=6;picking=false;return false;
        }
        if(trunk==null){
            trunk=nextTree(m);
            if(trunk==null)throw new IllegalStateException("16 格范围内没有可达的带树冠原木");
            if(Sense.mineHit(m,trunk)==null){nav=new Navigator(trunk,2.25);return false;}
        }
        if(m.level.getBlockState(trunk).isAir()){
            m.gameMode.stopDestroyBlock();digTicks=0;removed++;
            var pos=trunk;trunk=null;
            var drops=m.level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(2,5,2),
                e->net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).getPath().endsWith("_log"));
            BlockPos dest=drops.isEmpty()?pos:drops.getFirst().blockPosition();
            while(dest.getY()>p.blockPosition().getY() && m.level.getBlockState(dest.below()).isAir())dest=dest.below();
            if(m.level.getBlockState(dest).isAir() && m.level.getBlockState(dest.above()).isAir()){
                nav=new Navigator(dest,0);picking=true;
            }else if(!p.blockPosition().closerThan(pos,1.8)){
                nav=new Navigator(dest,1.45);picking=true;
            }
            cooldown=12;return false;
        }
        var hit=Sense.mineHit(m,trunk);
        if(hit==null || !Pilot.block(m,trunk).endsWith("_log") || !p.onGround() || ++digTicks>160)
            throw new IllegalStateException("树干被遮挡或挖掘超时");
        var d=hit.getLocation().subtract(p.getEyePosition());
        p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
        if(digTicks==1)m.gameMode.startDestroyBlock(trunk,hit.getDirection());
        else m.gameMode.continueDestroyBlock(trunk,hit.getDirection());
        if(digTicks%5==1)p.swing(InteractionHand.MAIN_HAND);
        message="正在采集原木 "+count+" / "+want;
        return false;
    }
}

