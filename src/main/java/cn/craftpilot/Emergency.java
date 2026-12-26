package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.InteractionHand;
import static cn.craftpilot.SurvivalHands.*;

/** Only offered while the condition is present. No automatic choice on behalf of the model. */
final class Emergency implements RunStep {
    final String mode;int age;BlockPos exit,source;boolean poured,reclaim;Navigator walk;
    Emergency(String mode){this.mode=mode;}
    public String status(){return mode.equals("douse")?"核对灭火与水源":"脱离细雪";}
    public void cancel(Minecraft m){
        if(walk!=null)walk.cancel(m);
        m.options.keyUp.setDown(false);m.options.keyJump.setDown(false);
    }
    static boolean canPour(Minecraft m){
        var p=m.player;var q=p.blockPosition();
        if(m.level.dimension()!=Level.OVERWORLD||!p.isOnFire()||p.isInLava()||!p.onGround()||Workshop.usable(m,"water_bucket")<1
            ||!m.level.getBlockState(q).isAir()||Atlas.forbidden(q))return false;
        for(var a:BlockPos.betweenClosed(q.offset(-2,-1,-2),q.offset(2,0,2))){
            var state=m.level.getBlockState(a);
            if(!m.level.isLoaded(a)||state.hasBlockEntity()||!state.getFluidState().isEmpty()||state.is(Blocks.FARMLAND)
                ||(a.getY()==q.getY()&&!state.isAir()&&!state.isCollisionShapeFullBlock(m.level,a)))return false;
        }
        return trace(m,q.below(),true)!=null;
    }
    public boolean tick(Minecraft m){
        if(++age>90)throw new IllegalStateException("未确认已脱险，请手动接管或选择撤退");
        var p=m.player;var q=p.blockPosition();
        if(mode.equals("douse")){
            if(!poured){
                if(!p.isOnFire())return true;
                if(!canPour(m))throw new IllegalStateException("当前位置无法安全使用水桶");
                if(!Combat.equip(m,"water_bucket"))return false;
                var h=trace(m,q.below(),true);if(h==null)return false;
                face(m,h);source=q.immutable();m.gameMode.useItem(p,InteractionHand.MAIN_HAND);poured=true;return false;
            }
            if(p.isOnFire())return false;
            if(!m.level.getBlockState(source).is(Blocks.WATER)||!m.level.getFluidState(source).isSource())return true;
            if(!q.equals(source)||age>45)return true;
            if(!reclaim&&Combat.equip(m,"bucket")){
                p.setXRot(90);m.gameMode.useItem(p,InteractionHand.MAIN_HAND);reclaim=true;
            }
            return false;
        }
        if(!p.isInPowderSnow&&p.getTicksFrozen()==0){cancel(m);return true;}
        if(exit==null)for(var dir:Direction.Plane.HORIZONTAL){
            var v=q.relative(dir);
            if(Recovery.safe(m,v)){exit=v.immutable();break;}
        }
        if(exit==null)throw new IllegalStateException("没有复核过的细雪出口，请接管");
        if(!Recovery.safe(m,exit))throw new IllegalStateException("细雪出口已变化");
        if(q.equals(exit)){cancel(m);return !p.isInPowderSnow;}
        Vec3 delta=Vec3.atBottomCenterOf(exit).subtract(p.position());
        p.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
        m.options.keyUp.setDown(true);m.options.keyJump.setDown(true);return false;
    }
}
