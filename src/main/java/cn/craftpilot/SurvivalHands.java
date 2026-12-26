package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** Ray tests and ordinary right clicks shared by excavation and furnace placement. */
final class SurvivalHands {
    private SurvivalHands() {}
    static String item(ItemStack stack) {
        if(stack.isEmpty())return "";
        var id=BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
    }
    static BlockHitResult trace(Minecraft m,BlockPos q,boolean top) {
        Vec3 eye=m.player.getEyePosition();
        Vec3 end=Vec3.atCenterOf(q).add(0,top?.499:0,0);
        if(!m.level.isLoaded(q) || eye.distanceTo(end)>m.player.blockInteractionRange())return null;
        var hit=m.level.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,m.player));
        return hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(q)
            && (!top || hit.getDirection()==Direction.UP) ? hit : null;
    }
    static BlockHitResult freeSpot(Minecraft m,int radius) {
        var p=m.player;
        for(var q:BlockPos.withinManhattan(p.blockPosition(),radius,0,radius)) {
            var ground=q.below();
            var floor=m.level.getBlockState(ground);
            if(!m.level.getWorldBorder().isWithinBounds(q) || !m.level.getBlockState(q).isAir()
                || !m.level.getBlockState(q.above()).isAir() || !floor.isFaceSturdy(m.level,ground,Direction.UP)
                || floor.hasBlockEntity() || !floor.getFluidState().isEmpty()
                || p.getBoundingBox().intersects(new AABB(q)) || !m.level.getEntities(p,new AABB(q),e->e.isAlive()).isEmpty())continue;
            var hit=trace(m,ground,true);
            if(hit!=null)return hit;
        }
        throw new IllegalStateException("附近没有可见且平整的放置位置");
    }
    static void face(Minecraft m,BlockHitResult hit) {
        var p=m.player;
        Vec3 d=hit.getLocation().subtract(p.getEyePosition());
        p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
    }
    static void use(Minecraft m,BlockHitResult hit) {
        if(!m.player.onGround() || m.player.isShiftKeyDown())throw new IllegalStateException("需要站稳并松开潜行键");
        face(m,hit);
        if(!m.gameMode.useItemOn(m.player,InteractionHand.MAIN_HAND,hit).consumesAction())
            throw new IllegalStateException("方块交互被拒绝");
        m.player.swing(InteractionHand.MAIN_HAND);
    }
}
