package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/** One explicit crossing, with no block breaking or inventory manipulation. */
final class Passage implements RunStep {
    BlockPos door,exit;
    Direction forward;
    Block type;
    boolean wasOpen,issued,closing;
    int age;
    String message="核对门及出口";
    public String status(){return message;}
    public void cancel(Minecraft m){m.options.keyUp.setDown(false);m.options.keySprint.setDown(false);}
    BlockHitResult aim(Minecraft m){
        var eye=m.player.getEyePosition();
        for(int height=0;height<=(type instanceof DoorBlock?1:0);height++){
            var q=door.above(height);
            var s=m.level.getBlockState(q);
            if(s.getBlock()!=type)continue;
            for(var box:s.getShape(m.level,q).toAabbs()){
                var end=box.move(q).getCenter();
                if(eye.distanceTo(end)>m.player.blockInteractionRange())continue;
                var hit=m.level.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,m.player));
                if(hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(q))return hit;
            }
        }
        throw new IllegalStateException("无法触及门，请核对开关状态");
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>90||Combat.threat(m)||!p.onGround()||p.isShiftKeyDown())throw new IllegalStateException("穿门中断，请检查门状态");
        if(door==null){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请在门前一格对准门");
            door=h.getBlockPos().immutable();var s=m.level.getBlockState(door);type=s.getBlock();
            if(!(type instanceof DoorBlock block&&block.type().canOpenByHand()||type instanceof FenceGateBlock))
                throw new IllegalStateException("仅支持可手动开关的门和栅栏门");
            if(type instanceof DoorBlock&&s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)==DoubleBlockHalf.UPPER)door=door.below();
            forward=p.getDirection();exit=door.relative(forward);
            if(!p.blockPosition().relative(forward).equals(door)||s.getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis()!=forward.getAxis())
                throw new IllegalStateException("请站在门前一格，正对门再试");
            wasOpen=s.getValue(BlockStateProperties.OPEN);
        }
        var s=m.level.getBlockState(door);
        if(type!=s.getBlock()||s.getValue(BlockStateProperties.POWERED)||m.level.hasNeighborSignal(door)||m.level.hasNeighborSignal(door.above()))
            throw new IllegalStateException("门已变化或接入红石，请手动检查");
        if(!wasOpen&&!m.level.getEntitiesOfClass(Animal.class,new AABB(door).inflate(8)).isEmpty())
            throw new IllegalStateException("门附近有动物，请手动检查围栏");
        boolean open=s.getValue(BlockStateProperties.OPEN);
        if(closing){if(!open){message="已通过并恢复关门";return true;}return false;}
        if(!Recovery.safe(m,exit)||!m.level.getBlockState(door.below()).isFaceSturdy(m.level,door.below(),Direction.UP))
            throw new IllegalStateException("门下或出口不安全");
        if(!open){
            if(wasOpen)throw new IllegalStateException("门已由外部关闭");
            if(!issued){use(m,aim(m));issued=true;message="核对开门";}
            return false;
        }
        if(p.blockPosition().equals(exit)&&p.position().distanceToSqr(Vec3.atBottomCenterOf(exit))<.0324){
            cancel(m);
            if(wasOpen){message="已通过，保持原来开门状态";return true;}
            if(!m.level.getEntities(p,new AABB(door).expandTowards(0,1,0).inflate(.15),e->e.isAlive()).isEmpty())
                throw new IllegalStateException("门口有实体，暂不关门");
            use(m,aim(m));closing=true;message="核对关门";return false;
        }
        var delta=Vec3.atBottomCenterOf(exit).subtract(p.position());
        p.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
        p.setSprinting(false);m.options.keySprint.setDown(false);m.options.keyUp.setDown(true);message="步行通过门口";return false;
    }
}
