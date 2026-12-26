package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;

/** Short final approach only. The user launches in open air before handing over. */
final class Glide implements RunStep {
    final BlockPos dest;BlockPos alternate,target;int age,last=-100;String info="检查着陆区";
    Glide(Directive d){dest=new BlockPos(d.x(),d.y(),d.z());}
    public String status(){return info;}
    boolean pad(Minecraft m,BlockPos q){
        var grid=new Navigator.Terrain(m.level);
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var b=q.offset(x,0,z);if(!grid.stand(b))return false;
            for(int h=2;h<=5;h++)if(!grid.open(b.above(h)))return false;
        }
        return true;
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>600||p.isInLava()||p.isInWater())throw new IllegalStateException("滑翔已中止");
        if(age>1&&p.onGround()){
            if(target.distSqr(p.blockPosition())>36)throw new IllegalStateException("偏离着陆点");
            info=target.equals(dest)?"已着陆":"已在备用点着陆";return true;
        }
        var wings=p.getItemBySlot(EquipmentSlot.CHEST);var rocket=p.getMainHandItem();
        if(!p.isFallFlying()||!SurvivalHands.item(wings).equals("elytra")||wings.getMaxDamage()-wings.getDamageValue()<20)
            throw new IllegalStateException("请先在开阔空域使用耐久充足的鞘翅滑翔");
        if(age==1){
            if(!SurvivalHands.item(rocket).equals("firework_rocket")||rocket.getCount()<2||!rocket.has(DataComponents.FIREWORKS)
                ||!rocket.get(DataComponents.FIREWORKS).explosions().isEmpty()||dest.distSqr(p.blockPosition())>96*96||!pad(m,dest))
                throw new IllegalStateException("需手持至少两枚无爆炸烟花和96格内平坦着陆区");
            for(var q:BlockPos.withinManhattan(dest,12,0,12))if(q.distSqr(dest)>49&&pad(m,q)){alternate=q.immutable();break;}
            if(alternate==null)throw new IllegalStateException("未确认备用着陆点");target=dest;
        }
        if(age%8==0&&!pad(m,target)){
            if(target.equals(alternate)||!pad(m,alternate))throw new IllegalStateException("着陆区已变化，请接管");
            target=alternate;
        }
        var d=Vec3.atBottomCenterOf(target).subtract(p.position());double dist=d.horizontalDistance();
        var ahead=p.getEyePosition().add(p.getDeltaMovement().scale(5));
        if(dist>8&&!Combat.clear(m,p.getEyePosition(),ahead))throw new IllegalStateException("前方有障碍，请接管");
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
        p.setYRot(p.getYRot()+Mth.clamp(Mth.wrapDegrees(yaw-p.getYRot()),-8,8));
        p.setXRot(dist<7?-12:Mth.clamp((float)-Math.toDegrees(Math.atan2(d.y,Math.max(dist,1))),-10,23));
        info="滑翔进近 · 距目标 "+Math.round(dist)+"格";return false;
    }
}
