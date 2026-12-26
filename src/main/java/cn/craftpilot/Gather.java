package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Follow a trunk to its drops and require an inventory delta before counting success. */
final class Gather implements RunStep {
    private final int want;
    private int ticks, cooldown, digTicks, removed;
    private Navigator nav;
    private BlockPos trunk;
    private boolean picking;
    private int before;
    private BlockPos approach;
    private String message="寻找原木";
    private final Set<BlockPos> blocked=new HashSet<>();
    private final boolean scout;
    private final Set<BlockPos> searched=new HashSet<>();
    private BlockPos origin;
    private boolean traveling;
    Gather(int want){this(want,false);}
    Gather(int want,boolean scout){this.want=want;this.scout=scout;}
    private boolean searchFurther(Minecraft m){
        if(!scout||searched.size()>=4)return false;
        var here=m.player.blockPosition();
        int minRange=Navigator.enhanced()?7:16;
        var next=GateRoute.nearest(m,b->b.is(net.minecraft.tags.BlockTags.LOGS),3,blocked,q->
            q.distSqr(origin)<=48*48 && q.distSqr(here)>minRange*minRange && Math.abs(q.getY()-here.getY())<=10
            && searched.stream().noneMatch(old->old.distSqr(q)<36)
            && Pilot.block(m,q).endsWith("_log") && natural(m,q));
        if(next==null)return false;
        searched.add(next);
        var grid=new Navigator.Terrain(m.level);
        BlockPos view=null;
        for(var q:BlockPos.withinManhattan(next,4,5,4)){
            if(q.distSqr(origin)>48*48 || q.getY()>next.getY()+1 || !grid.stand(q))continue;
            if(view==null || here.distSqr(q)<here.distSqr(view))view=q.immutable();
        }
        if(view!=null){
            nav=new Navigator(view,1.5);traveling=true;
            message="发现远处树冠，正在接近";
        }
        cooldown=3;
        return true;
    }
    public String status(){return message;}
    public boolean mining(){return digTicks>0;}
    public void cancel(Minecraft m){
        if(nav!=null)nav.cancel(m);
        if(digTicks>0 && m.gameMode!=null)m.gameMode.stopDestroyBlock();
        digTicks=0;
    }
    private BlockPos nextTree(Minecraft m){
        var p=m.player;
        BlockPos here=p.blockPosition();
        var grid=new Navigator.Terrain(m.level);
        List<BlockPos> logs=new ArrayList<>();
        for(var q:BlockPos.betweenClosed(here.offset(-16,-6,-16),here.offset(16,9,16))){
            if(!m.level.isLoaded(q)||blocked.contains(q)||!Pilot.block(m,q).endsWith("_log")||q.equals(here.below())||!natural(m,q))continue;
            if(Sense.mineHit(m,q)!=null){approach=here;return q.immutable();}
            logs.add(q.immutable());
        }
        if(logs.isEmpty())return null;
        // Choose a reachable viewpoint first. A log can be high above the ground or behind leaves.
        var todo=new ArrayDeque<BlockPos>();
        var visited=new HashSet<BlockPos>();
        todo.add(here);visited.add(here);
        var eyeHeight=p.getEyeY()-p.getY();
        while(!todo.isEmpty()&&visited.size()<2500){
            var feet=todo.remove();
            for(var q:logs){
                if(Math.abs(feet.getX()-q.getX())>2||Math.abs(feet.getZ()-q.getZ())>2
                    ||q.getY()<feet.getY()-1||q.getY()>feet.getY()+4||feet.equals(q.above()))continue;
                var eye=net.minecraft.world.phys.Vec3.atBottomCenterOf(feet).add(0,eyeHeight,0);
                var end=net.minecraft.world.phys.Vec3.atCenterOf(q);
                if(eye.distanceTo(end)>p.blockInteractionRange()-.2)continue;
                var hit=m.level.clip(new net.minecraft.world.level.ClipContext(eye,end,
                    net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
                if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK&&hit.getBlockPos().equals(q)){
                    approach=feet;return q;
                }
            }
            for(var d:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var n=feet.relative(d);
                if(!grid.stand(n))n=grid.stand(n.above())?n.above():n.below();
                if(visited.contains(n)||!grid.stand(n)||!grid.transition(feet,n))continue;
                visited.add(n);todo.add(n);
            }
        }
        return null;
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
    public boolean tick(Minecraft m){
        var p=m.player;
        if(origin==null)origin=p.blockPosition().immutable();
        int count=Workshop.count(m,"log");
        if(count>=want){cancel(m);return true;}
        if(p.isCreative())throw new IllegalStateException("采木需要生存模式的方块掉落");
        if(p.getInventory().getFreeSlot()<0)throw new IllegalStateException("请留出背包空间");
        if(++ticks>6000 || removed>want+2)throw new IllegalStateException("没有拾取到足够原木，暂停采集");
        if(cooldown>0){cooldown--;return false;}
        if(picking && count>before){
            if(nav!=null)nav.cancel(m);
            nav=null;picking=false;
        }
        if(nav!=null){
            try{
                if(!nav.tick(m)){message=(traveling?"前往林地 · ":picking?"拾取 · ":"接近树干 · ")+nav.status();return false;}
                if(!traveling && !picking && Sense.mineHit(m,trunk)==null){blocked.add(trunk);trunk=null;}
            }catch(IllegalStateException ex){
                nav.cancel(m);
                if(blocked.size()>=8)throw ex;
                if(trunk!=null)blocked.add(trunk);trunk=null;
            }
            nav=null;cooldown=6;picking=traveling=false;return false;
        }
        if(trunk==null){
            trunk=nextTree(m);
            if(trunk==null){
                if(searchFurther(m))return false;
                throw new IllegalStateException((scout?"附近已加载区域":"16 格范围内")+"没有可达的带树冠原木");
            }
            if(Sense.mineHit(m,trunk)==null){nav=new Navigator(approach,0);return false;}
        }
        if(digTicks==0)before=count;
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

