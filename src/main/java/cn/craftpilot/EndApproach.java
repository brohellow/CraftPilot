package cn.craftpilot;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

/** End arrival may be underground or over the void. Bridge one verified face at a time. */
final class EndApproach implements RunStep {
    private static final List<String> BLOCKS=List.of("cobblestone","cobbled_deepslate","stone","end_stone","dirt","netherrack");
    private static final List<String> PICKS=List.of("netherite_pickaxe","diamond_pickaxe","iron_pickaxe","stone_pickaxe");
    private Navigator path;
    private Direction dir;
    private BlockPos support,dig;
    private boolean shift,walking,placed,detouring,triedDryPath;
    private int ticks,age,blocks,dug;
    private String message="确认末地出生平台";
    public String status(){return message;}
    boolean onBridge(){return support!=null;}
    public boolean mining(){return dig!=null;}
    private void walk(Minecraft m,boolean down){
        if(walking || down)m.options.keyUp.setDown(down);
        walking=down;
    }
    private void crouch(Minecraft m,boolean down){
        var key=m.options.keyShift;
        if(down && !key.isDown()){key.setDown(true);shift=true;}
        if(!down && shift){
            key.setDown(false);
            if(key.isDown())key.setDown(true); // toggle-sneak mode
            shift=false;
        }
    }
    public void cancel(Minecraft m){
        if(path!=null)path.cancel(m);
        if(dig!=null && m.gameMode!=null)m.gameMode.stopDestroyBlock();
        walk(m,false);crouch(m,false);
        path=null;support=dig=null;placed=false;detouring=false;age=0;
    }
    private void tunnel(Minecraft m){
        if(m.level.getBlockState(dig).isAir()){
            m.gameMode.stopDestroyBlock();dig=null;age=0;return;
        }
        if(!m.level.getBlockState(dig).is(Blocks.END_STONE) || ++age>180)
            throw new IllegalStateException("末地登岛通道受阻，只允许开采挡路的末地石");
        String pick=Combat.first(m,PICKS);
        if(pick==null)throw new IllegalStateException("出生平台埋在末地石中，需要石镐或更好的镐");
        if(!Combat.equip(m,pick)){age=0;return;}
        var hit=SurvivalHands.trace(m,dig,false);
        if(hit==null)throw new IllegalStateException("末地石台阶不在视线内");
        SurvivalHands.face(m,hit);
        if(age==1)m.gameMode.startDestroyBlock(dig,hit.getDirection());
        else m.gameMode.continueDestroyBlock(dig,hit.getDirection());
        if(age%5==1)m.player.swing(InteractionHand.MAIN_HAND);
        message="沿末地石开上行台阶 · "+dug;
    }
    private void bridge(Minecraft m){
        var p=m.player;
        walk(m,false);crouch(m,true);
        if(++age>140 || !p.onGround() || !m.level.getBlockState(support).isCollisionShapeFullBlock(m.level,support))
            throw new IllegalStateException("末地搭桥支点或站姿发生变化，停止向前");
        if(!p.isShiftKeyDown() || !p.isCrouching())return;
        BlockPos next=support.relative(dir);
        Vec3 mid=Vec3.atBottomCenterOf(support.above()), fwd=dir.getUnitVec3();
        double along=p.position().subtract(mid).dot(fwd);
        double side=p.position().subtract(mid).dot(dir.getClockWise().getUnitVec3());
        if(Math.abs(side)>.38 || along<-.45 || along>1.35)
            throw new IllegalStateException("搭桥时偏离中心线，已停步");
        if(placed){
            if(!Combat.floor(m,next.above()))return;
            if(along<.86){
                Combat.face(m,mid.add(fwd).subtract(p.position()));walk(m,true);return;
            }
            if(p.getDeltaMovement().horizontalDistance()>.025)return;
            support=null;age=0;blocks++;placed=false;crouch(m,false);return;
        }
        if(!m.level.isLoaded(next) || !m.level.getBlockState(next).isAir()
            || !m.level.getBlockState(next.above()).isAir() || !m.level.getBlockState(next.above(2)).isAir())
            throw new IllegalStateException("搭桥路线被占用或尚未加载");
        String block=Combat.first(m,BLOCKS);
        if(block==null)throw new IllegalStateException("末地搭桥用的圆石已耗尽");
        if(!Combat.equip(m,block))return;
        if(along<.58){
            Combat.face(m,mid.add(fwd.scale(.7)).subtract(p.position()));walk(m,true);return;
        }
        if(p.getDeltaMovement().horizontalDistance()>.025)return;
        Vec3 eye=p.getEyePosition(),aim=Vec3.atCenterOf(support).relative(dir,.499);
        var hit=m.level.clip(new ClipContext(eye,aim,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(support) || hit.getDirection()!=dir
            || !m.level.getEntities(p,new AABB(next),e->e.isAlive()).isEmpty())return;
        SurvivalHands.face(m,hit);
        if(!m.gameMode.useItemOn(p,InteractionHand.MAIN_HAND,hit).consumesAction())
            throw new IllegalStateException("末地搭桥放置未获接受");
        p.swing(InteractionHand.MAIN_HAND);placed=true;
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>7200 || blocks>=96 || dug>120)throw new IllegalStateException("未能在预留的方块和时间内到达末地主岛");
        if(support!=null){message="潜行搭桥 · 已核实 "+blocks+" 格";bridge(m);return false;}
        if(dig!=null){tunnel(m);return false;}
        if(path!=null){
            try{
                if(path.tick(m)){path=null;detouring=false;}
                else message="向末地主岛行进 · "+path.status();
            }catch(IllegalStateException ex){
                path.cancel(m);path=null;
                if(!detouring)throw ex;
                detouring=false;
            }
            return false;
        }
        if(!p.onGround() || p.getDeltaMovement().horizontalDistance()>.04)return false;
        BlockPos here=p.blockPosition();
        if(!Combat.floor(m,here))throw new IllegalStateException("末地出生点没有可承重的落脚处");
        if(Math.hypot(p.getX(),p.getZ())<=53 && m.level.getBlockState(here.below()).is(Blocks.END_STONE)
            && m.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,here)<=here.getY()){
            cancel(m);return true;
        }
        // Try walking around surface fissures before putting the player on a one-block bridge.
        if(!triedDryPath && m.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,here)<=here.getY()
                && Math.hypot(p.getX(),p.getZ())<89){
            triedDryPath=true;
            Vec3 target=p.position().multiply(1,0,1).normalize().scale(44);
            BlockPos col=BlockPos.containing(target);
            var q=m.level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,col);
            if(q.getY()>40&&q.getY()<75&&Combat.floor(m,q)){
                path=new Navigator(q,2);detouring=true;return false;
            }
        }
        dir=Math.abs(p.getX())>Math.abs(p.getZ())?(p.getX()>0?Direction.WEST:Direction.EAST)
            :(p.getZ()>0?Direction.NORTH:Direction.SOUTH);
        BlockPos next=here.relative(dir);
        if(!m.level.isLoaded(next))return false;
        if(Combat.floor(m,next)){
            for(int i=1;i<8 && Math.hypot(next.getX(),next.getZ())>51 && Combat.floor(m,next.relative(dir));i++)
                next=next.relative(dir);
            path=new Navigator(next,0);return false;
        }
        if(Combat.floor(m,next.below())){path=new Navigator(next.below(),0);return false;}
        if(m.level.getBlockState(next).isCollisionShapeFullBlock(m.level,next)){
            for(BlockPos q:List.of(here.above(2),here.above(3),next.above(),next.above(2),next.above(3))){
                if(m.level.getBlockState(q).isAir())continue;
                dig=q;age=0;dug++;return false;
            }
            path=new Navigator(next.above(),0);return false;
        }
        if(!m.level.getBlockState(next.above()).isAir()){
            dig=next.above();age=0;dug++;return false;
        }
        support=here.below();age=0;placed=false;
        return false;
    }
}
