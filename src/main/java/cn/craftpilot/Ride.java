package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.util.Mth;
import java.util.*;

final class Ride implements RunStep {
    final BlockPos goal;final String type;Entity passenger;
    Entity mount;int ticks,wait,stuck,off;double best=Double.MAX_VALUE;
    String message="核实载具";
    Ride(Directive d){goal=new BlockPos(d.x(),d.y(),d.z());type=d.item();}
    public String status(){return message;}
    public void cancel(Minecraft m){
        var o=m.options;o.keyUp.setDown(false);o.keyLeft.setDown(false);o.keyRight.setDown(false);o.keyShift.setDown(false);o.keyDown.setDown(false);
    }
    private boolean water(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||Atlas.forbidden(q))return false;
        for(int dy=0;dy>=-1;dy--){
            var b=q.above(dy);
            if(m.level.getBlockState(b).is(Blocks.WATER)&&m.level.getBlockState(b.above()).isAir()&&m.level.getBlockState(b.above(2)).isAir()
                &&!m.level.getBlockState(b.below()).is(Blocks.MAGMA_BLOCK))return true;
        }
        return false;
    }
    public boolean tick(Minecraft m){
        var p=m.player;var grid=new Navigator.Terrain(m.level);
        if(++ticks>3600||p.isInLava()||Combat.threat(m))throw new IllegalStateException("载具行程已暂停");
        if(mount==null){
            if(!(m.hitResult instanceof EntityHitResult h)||!p.isWithinEntityInteractionRange(h.getEntity(),0)||!p.hasLineOfSight(h.getEntity()))
                throw new IllegalStateException("先对准身边的空载具");
            mount=h.getEntity();
            boolean suitable=switch(type){
                case "ferry","boat"->mount instanceof AbstractBoat&&Combat.id(mount).endsWith("_boat")&&!Combat.id(mount).contains("chest");
                case "cart"->mount instanceof AbstractMinecart&&Combat.id(mount).equals("minecart");
                case "horse"->mount instanceof AbstractHorse horse&&horse.isTamed()&&!horse.isBaby()&&!horse.getItemBySlot(EquipmentSlot.SADDLE).isEmpty();
                default->false;
            };
            if(type.equals("ferry")){
                if(mount.getPassengers().size()!=1||!(mount.getPassengers().getFirst() instanceof net.minecraft.world.entity.npc.villager.Villager))throw new IllegalStateException("船上必须只有一名村民");
                passenger=mount.getPassengers().getFirst();
            }
            if(!suitable||mount.isVehicle()&&passenger==null||(mount instanceof Leashable l&&l.isLeashed())||p.blockPosition().distSqr(goal)>96*96||!grid.stand(goal))
                throw new IllegalStateException("需未拴的空载具及 96 格内可落脚的目的地");
            if(!p.getMainHandItem().isEmpty())throw new IllegalStateException("请先空手以免误操作");
            m.gameMode.interact(p,mount,h,InteractionHand.MAIN_HAND);wait=12;return false;
        }
        if(wait-->0)return false;
        if(passenger!=null&&(!passenger.isAlive()||!mount.getPassengers().contains(passenger)))throw new IllegalStateException("村民已离开指定船");
        if(!mount.isAlive())throw new IllegalStateException("载具已丢失");
        if(off>0){
            cancel(m);
            if(!p.isPassenger()&&p.onGround()&&p.blockPosition().distSqr(goal)<25&&grid.stand(p.blockPosition())){
                Atlas.mark(m,"停靠点",mount.blockPosition(),false);message=passenger==null?"已安全下车":"到站，船上已核对1名村民";return true;
            }
            if(++off>25)throw new IllegalStateException("请核实下车位置");return false;
        }
        if(p.getVehicle()!=mount)throw new IllegalStateException("未乘上指定载具");
        var pos=mount.position();double dx=goal.getX()+.5-pos.x,dz=goal.getZ()+.5-pos.z,dist=Math.hypot(dx,dz);
        if(dist<best-.25){best=dist;stuck=0;}
        if(++stuck>90)throw new IllegalStateException("行程受阻，已松开按键");
        if(dist<3.5&&Math.abs(pos.y-goal.getY())<2){
            var landing=BlockPos.containing(mount.getDismountLocationForPassenger(p));
            if(grid.stand(landing)&&landing.distSqr(goal)<25&&mount.getDeltaMovement().horizontalDistance()<.32){
                cancel(m);m.options.keyShift.setDown(true);off=1;message="确认下车点";return false;
            }
            if(dist<1.4){cancel(m);message="等待安全下车点";return false;}
        }
        if(type.equals("cart")){
            if(ticks<35)m.options.keyUp.setDown(true);else m.options.keyUp.setDown(false);
            message="沿铁轨前进，距站点 "+Math.round(dist);return false;
        }
        double desired=Math.atan2(-dx,dz);boolean boat=type.equals("boat")||type.equals("ferry");
        if(boat&&mount.getControllingPassenger()!=p)throw new IllegalStateException("未取得船只驾驶位");
        boolean good=false;
        for(int angle:new int[]{0,20,-20,45,-45,75,-75}){
            double a=desired+Math.toRadians(angle);boolean safe=true;
            for(int n=1;n<=Math.min(4,Math.ceil(dist));n++){
                var b=BlockPos.containing(pos.x-Math.sin(a)*n,pos.y,pos.z+Math.cos(a)*n);
                if(boat?!water(m,b):!grid.stand(b)||!grid.open(b.above(2))){safe=false;break;}
            }
            if(safe){desired=a;good=true;break;}
        }
        if(!good){cancel(m);throw new IllegalStateException("前方浅滩、障碍或落差，已停下");}
        float yaw=(float)Math.toDegrees(desired);
        if(boat){
            float diff=Mth.wrapDegrees(yaw-mount.getYRot());m.options.keyLeft.setDown(diff< -9);m.options.keyRight.setDown(diff>9);
            m.options.keyUp.setDown(Math.abs(diff)<28&&mount.getDeltaMovement().horizontalDistance()<(dist<6?.11:.31));
        }else{p.setYRot(yaw);m.options.keyUp.setDown(true);}
        message="距离目的地 "+Math.round(dist)+" 格";return false;
    }
}
