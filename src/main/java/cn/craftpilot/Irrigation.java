package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.minecraft.world.InteractionHand;
import static cn.craftpilot.SurvivalHands.*;

/** Flood only a bounded, pre-dug level furrow; leave its banks and outside water untouched. */
final class Irrigation implements RunStep{
    BlockPos first,last;Direction dir;
    int length,ticks;boolean sent;
    public String status(){return sent?"核实水流到达渠尾":"核对灌溉沟槽与田埂";}
    public boolean tick(Minecraft m){
        if(++ticks>170||m.level.dimension()==Level.NETHER||m.player.isCreative()||!m.player.onGround())throw new IllegalStateException("需要主世界或末地的安全灌溉站位");
        if(first==null){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK||h.getDirection()!=Direction.UP)
                throw new IllegalStateException("请顺着沟槽对准第一格的槽底");
            first=h.getBlockPos().above();dir=m.player.getDirection();
            if(!bank(m,first.relative(dir.getOpposite()),dir))throw new IllegalStateException("沟渠起点未封闭");
            for(int i=0;i<=8;i++){
                var pos=first.relative(dir,i);
                if(bank(m,pos,dir.getOpposite()))break;
                if(i==8||!m.level.getBlockState(pos).isAir()||!m.level.getBlockState(pos.above()).isAir()||Atlas.forbidden(pos)
                    ||!bank(m,pos.below(),Direction.UP)||!bank(m,pos.relative(dir.getClockWise()),dir.getCounterClockWise())
                    ||!bank(m,pos.relative(dir.getCounterClockWise()),dir.getClockWise())||m.player.getBoundingBox().intersects(new AABB(pos)))
                    throw new IllegalStateException("请准备两侧封闭、无外接水流的 1 到 8 格平底沟渠");
                length++;last=pos;
            }
            if(length==0||!bank(m,last.relative(dir),dir.getOpposite()))throw new IllegalStateException("末端没有封闭田埂");
        }
        if(sent){
            if(!m.level.getBlockState(first).is(Blocks.WATER)||!m.level.getFluidState(first).isSource()||!m.level.getBlockState(last).is(Blocks.WATER))return false;
            Atlas.mark(m,"灌溉水源",first,true);return true;
        }
        if(Workshop.usable(m,"water_bucket")<1)throw new IllegalStateException("请准备一桶可用的水");
        if(!Combat.equip(m,"water_bucket"))return false;
        if(!bank(m,first.relative(dir.getOpposite()),dir)||!bank(m,last.relative(dir),dir.getOpposite()))throw new IllegalStateException("沟渠边界已改变");
        for(int i=0;i<length;i++){
            var q=first.relative(dir,i);
            if(!m.level.getBlockState(q).isAir()||!bank(m,q.below(),Direction.UP)||!bank(m,q.relative(dir.getClockWise()),dir.getCounterClockWise())
                ||!bank(m,q.relative(dir.getCounterClockWise()),dir.getClockWise())||!m.level.getEntities(m.player,new AABB(q),e->e.isAlive()).isEmpty())throw new IllegalStateException("沟渠已变化或被占用");
        }
        var h=trace(m,first.below(),true);if(h==null)throw new IllegalStateException("槽底被遮挡");
        face(m,h);m.gameMode.useItem(m.player,InteractionHand.MAIN_HAND);sent=true;return false;
    }
    static boolean bank(Minecraft m,BlockPos q,Direction side){
        if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q)||Atlas.forbidden(q))return false;
        var s=m.level.getBlockState(q);
        return s.getFluidState().isEmpty()&&!s.hasBlockEntity()&&(s.isFaceSturdy(m.level,q,side)||side.getAxis().isHorizontal()&&s.is(Blocks.FARMLAND));
    }
}
