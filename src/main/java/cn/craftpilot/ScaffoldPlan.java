package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.InteractionHand;
import static cn.craftpilot.SurvivalHands.*;

/** A low, freestanding staircase. Build from the previous tread and descend before removing any support. */
final class ScaffoldPlan implements RunStep {
    private final List<BlockPos> feet;
    private final Site site;
    private final ConstructionLedger ledger;
    private int step,wait,ticks,breaking;
    private BlockPos pending;
    private int before;
    private boolean ascending=true,cleaning;
    private Navigator nav;
    private String message="准备临时支撑";
    private ScaffoldPlan(Minecraft m,Site site,List<BlockPos> feet){
        this.feet=feet;this.site=site;
        ledger=ConstructionLedger.of(m.getSingleplayerServer().getLevel(m.level.dimension()));
    }
    static ScaffoldPlan plan(Minecraft m,Site site,BlockPos goal){
        int rise=goal.getY()-site.origin.getY()-2;
        if(rise<1||rise>6)return null;
        var grid=new Navigator.Terrain(m.level);
        for(var direction:Direction.Plane.HORIZONTAL){
            var end=goal.relative(direction,2).below(2);
            var base=end.relative(direction,rise).below(rise);if(!grid.stand(base)||site.planned.contains(base))continue;
            var route=new ArrayList<BlockPos>();route.add(base);
            int need=0;
            for(int i=1;i<=rise;i++){
                var tread=base.relative(direction.getOpposite(),i).above(i);
                var bottom=tread.below(i);
                if(!grid.stand(bottom)||!m.level.getBlockState(bottom.below()).isFaceSturdy(m.level,bottom.below(),Direction.UP))break;
                boolean ok=true;
                for(int h=0;h<i+2;h++){
                    var q=bottom.above(h);
                    if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q)||!m.level.getBlockState(q).isAir()
                        ||site.planned.contains(q)||Atlas.forbidden(q)||!m.level.getEntities(m.player,new AABB(q),e->e.isAlive()).isEmpty()){ok=false;break;}
                }
                if(!ok)break;
                need+=i;route.add(tread);
            }
            if(route.size()==rise+1&&need<=Workshop.usable(m,"dirt"))return new ScaffoldPlan(m,site,route);
        }
        return null;
    }
    boolean ready(){return ascending&&step==feet.size()&&!cleaning;}
    void descend(){if(ready()){ascending=false;step=feet.size()-1;}}
    public boolean mining(){return breaking>0;}
    public String status(){return message+" · "+site.temporary.size()+" 块";}
    public void cancel(Minecraft m){
        if(nav!=null)nav.cancel(m);
        if(breaking>0&&m.gameMode!=null)m.gameMode.stopDestroyBlock();
        if(pending!=null&&!ledger.owns(site.data.id(),pending,Blocks.DIRT.defaultBlockState()))ledger.discard(site.data.id(),pending);
    }
    private boolean reach(Minecraft m,BlockPos q){
        if(nav==null)nav=new Navigator(q,0);
        if(!nav.tick(m))return false;
        nav.cancel(m);nav=null;return m.player.onGround()&&m.player.blockPosition().equals(q);
    }
    public boolean tick(Minecraft m){
        if(++ticks>2500||m.player.isCreative()||!Sense.solo(m)||m.player.isInWater()||Combat.threat(m))throw new IllegalStateException("临时阶梯暂停，保留现有支撑");
        if(wait-->0)return false;
        if(pending!=null){
            if(!ledger.owns(site.data.id(),pending,Blocks.DIRT.defaultBlockState())||!m.level.getBlockState(pending).is(Blocks.DIRT)||Workshop.count(m,"dirt")>=before)
                throw new IllegalStateException("临时支撑归属或材料消耗未确认，停止搭建");
            site.temporary.add(pending);pending=null;
        }
        if(ascending){
            if(ready())return true;
            if(step==0){if(reach(m,feet.getFirst()))step++;return false;}
            var point=feet.get(step);
            for(int j=step;j>0;j--){
                var v=point.below(j);var state=m.level.getBlockState(v);
                if(site.temporary.contains(v)&&ledger.owns(site.data.id(),v,state))continue;
                if(!state.isAir()||Atlas.forbidden(v)||site.planned.contains(v)||m.player.getBoundingBox().intersects(new AABB(v))
                    ||!m.level.getEntities(m.player,new AABB(v),e->e.isAlive()).isEmpty())throw new IllegalStateException("阶梯空间已被占用");
                if(Workshop.usable(m,"dirt")<1)throw new IllegalStateException("临时阶梯缺泥土");
                if(!SurvivalBuild.equip(m,"dirt"))return false;
                var hit=SurvivalBuild.support(m,v);if(hit==null)throw new IllegalStateException("临时支撑超出触及范围");
                before=Workshop.count(m,"dirt");ledger.arm(site.data.id(),v,Blocks.DIRT.defaultBlockState());pending=v;
                use(m,hit);message="核对临时支撑";wait=6;return false;
            }
            message="沿临时阶梯上行";
            if(reach(m,point))step++;return false;
        }
        if(step==0)return true;
        if(!cleaning){
            message="下到前一阶再回收";
            if(reach(m,feet.get(step-1)))cleaning=true;
            return false;
        }
        var tread=feet.get(step);
        for(int j=1;j<=step;j++){
            var v=tread.below(j);if(!site.temporary.contains(v))continue;
            var state=m.level.getBlockState(v);
            if(state.isAir()){site.temporary.remove(v);m.gameMode.stopDestroyBlock();breaking=0;continue;}
            if(!m.player.onGround()||!m.player.blockPosition().equals(feet.get(step-1))||m.player.blockPosition().below().equals(v)
                ||Atlas.forbidden(v)||!state.is(Blocks.DIRT)||!ledger.owns(site.data.id(),v,state)
                ||!m.level.getBlockState(v.above()).isAir()||!m.level.getEntities(m.player,new AABB(v.above()),e->e.isAlive()&&e.isPickable()).isEmpty())
                throw new IllegalStateException("支撑已变化或有人站立，保留临时阶梯");
            for(Direction side:Direction.Plane.HORIZONTAL){
                var near=v.relative(side);var block=m.level.getBlockState(near);
                if(!block.isAir()&&!block.isCollisionShapeFullBlock(m.level,near)||block.hasBlockEntity()||!block.getFluidState().isEmpty())
                    throw new IllegalStateException("支撑附近有设施或液体，停止回拆");
            }
            var h=trace(m,v,false);
            if(h==null||++breaking>90)throw new IllegalStateException("未能安全触及临时支撑，已保留");
            if(m.player.getMainHandItem().isDamageableItem()||ProtectedStacks.locked(m.player.getMainHandItem()))
                throw new IllegalStateException("请换普通方块再回收阶梯");
            face(m,h);message="回收本次临时支撑";
            if(breaking==1)m.gameMode.startDestroyBlock(v,h.getDirection());else m.gameMode.continueDestroyBlock(v,h.getDirection());
            if(breaking%5==1)m.player.swing(InteractionHand.MAIN_HAND);return false;
        }
        cleaning=false;step--;return false;
    }
}
