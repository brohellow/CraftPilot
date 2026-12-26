package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/** A minimum-size survival portal. The six-block staircase gives a real line of sight to both caps. */
final class PortalBuild implements RunStep {
    private record Place(BlockPos feet, BlockPos target, Direction face, String id) {}
    private record Site(BlockPos origin, Direction across, Direction back) {
        BlockPos at(int x,int y,int z){return origin.relative(across,x).relative(back,z).above(y);}
    }
    private final Deque<Place> plan=new ArrayDeque<>();
    private Navigator nav;
    private Workshop equip;
    private BlockPos portal;
    private String message="寻找搭建地狱门的空地";
    private int wait,delay;
    private boolean sent;
    public String status(){return message;}
    public void cancel(Minecraft m){
        if(nav!=null)nav.cancel(m);
        if(equip!=null)equip.cancel(m);
        nav=null;equip=null;
    }
    BlockPos result(){return portal;}
    private static boolean clear(Minecraft m,Site s){
        for(int z=0;z<=4;z++)for(int x=z==0?0:1;x<=(z==0?3:2);x++){
            BlockPos q=s.at(x,0,z);
            if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q))return false;
            var floor=m.level.getBlockState(q.below());
            if(!floor.isCollisionShapeFullBlock(m.level,q.below())||floor.hasBlockEntity()
                ||floor.is(Blocks.MAGMA_BLOCK)||floor.is(Blocks.POWDER_SNOW)||!floor.getFluidState().isEmpty())return false;
            for(int y=0;y<6;y++){
                var pos=q.above(y);
                if(!m.level.isInWorldBounds(pos)||!m.level.getBlockState(pos).isAir())return false;
            }
        }
        return true;
    }
    private void prepare(Minecraft m){
        if(Workshop.count(m,"obsidian")<10 || Workshop.count(m,"flint_and_steel")==0)
            throw new IllegalStateException("搭建地狱门需要 10 个黑曜石和打火石");
        List<String> fill=new ArrayList<>();
        for(String id:List.of("cobblestone","cobbled_deepslate","blackstone","stone","dirt","netherrack")){
            int n=Workshop.count(m,id);
            for(int j=0;j<n&&fill.size()<10;j++)fill.add(id);
        }
        if(fill.size()<10)throw new IllegalStateException("还需 10 个圆石、深板岩圆石、黑石、石头、泥土或下界岩作门角和台阶");
        for(var feet:BlockPos.withinManhattan(m.player.blockPosition(),7,1,7)){
            for(var back:Direction.Plane.HORIZONTAL){
                Direction side=back.getClockWise();
                Site s=new Site(feet.immutable().relative(side,-1).relative(back,-2),side,back);
                if(!clear(m,s))continue;
                BlockPos low=s.at(1,0,2),near=s.at(2,0,3),high=s.at(1,3,2);
                for(int x:new int[]{0,3,1,2})plan.add(new Place(low,s.at(x,0,0),Direction.UP,
                    x==0||x==3?fill.removeFirst():"obsidian"));
                for(int x:new int[]{0,3})plan.add(new Place(low,s.at(x,1,0),Direction.UP,"obsidian"));
                // Both diagonals must be in place before the middle block can obscure them.
                for(int z:new int[]{4,2,3})
                    plan.add(new Place(near,s.at(1,0,z),Direction.UP,fill.removeFirst()));
                for(int z:new int[]{2,3})
                    plan.add(new Place(near,s.at(1,1,z),Direction.UP,fill.removeFirst()));
                plan.add(new Place(s.at(1,2,3),s.at(1,2,2),Direction.UP,fill.removeFirst()));
                for(int y=2;y<=4;y++)for(int x:new int[]{0,3})
                    plan.add(new Place(high,s.at(x,y,0),Direction.UP,y==4?fill.removeFirst():"obsidian"));
                plan.add(new Place(high,s.at(1,4,0),side,"obsidian"));
                plan.add(new Place(high,s.at(2,4,0),side.getOpposite(),"obsidian"));
                portal=s.at(2,1,0);
                plan.add(new Place(s.at(2,0,1),portal,Direction.UP,"flint_and_steel"));
                return;
            }
        }
        throw new IllegalStateException("附近没有可搭门的平地，需至少 4×5 格、净高 6 格");
    }
    private static BlockHitResult faceHit(Minecraft m,Place step){
        BlockPos q=step.target.relative(step.face.getOpposite());
        var state=m.level.getBlockState(q);
        if(state.hasBlockEntity()||!state.isFaceSturdy(m.level,q,step.face))return null;
        var eye=m.player.getEyePosition();
        Vec3 point=Vec3.atCenterOf(q).relative(step.face,.499);
        if(eye.distanceTo(point)>m.player.blockInteractionRange())return null;
        var hit=m.level.clip(new ClipContext(eye,point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,m.player));
        return hit.getType()==HitResult.Type.BLOCK&&hit.getDirection()==step.face&&hit.getBlockPos().equals(q)?hit:null;
    }
    public boolean tick(Minecraft m){
        if(portal==null)prepare(m);
        if(delay>0){delay--;return false;}
        if(plan.isEmpty())return true;
        Place step=plan.getFirst();
        boolean ignite=step.id.equals("flint_and_steel");
        message=ignite?"点燃地狱门":"搭建地狱门和台阶 · "+(21-plan.size())+"/20";
        if(sent){
            boolean done=ignite?m.level.getBlockState(portal).is(Blocks.NETHER_PORTAL)
                :Pilot.block(m,step.target).equals("minecraft:"+step.id);
            if(!done){
                if(++wait>45)throw new IllegalStateException(ignite?"点火后没有激活地狱门":"搭门时方块放置未生效");
                return false;
            }
            plan.removeFirst();sent=false;wait=0;
            return plan.isEmpty();
        }
        if(nav!=null||!m.player.blockPosition().equals(step.feet)){
            if(nav==null)nav=new Navigator(step.feet,0);
            if(!nav.tick(m)){message+=" · "+nav.status();return false;}
            nav=null;
        }
        if(!m.player.onGround())return false;
        if(equip!=null||!item(m.player.getMainHandItem()).equals(step.id)){
            if(equip==null)equip=Workshop.equip(step.id,7);
            if(!equip.tick(m))return false;
            equip=null;
        }
        var hit=faceHit(m,step);
        if(hit==null||!m.level.getBlockState(step.target).isAir()||m.player.getBoundingBox().intersects(new AABB(step.target))
            ||!m.level.getEntities(m.player,new AABB(step.target),e->e.isAlive()).isEmpty())
            throw new IllegalStateException("搭门位置被占用或支撑面不可见 "+step.target.toShortString());
        use(m,hit);
        sent=true;delay=5;return false;
    }
}
