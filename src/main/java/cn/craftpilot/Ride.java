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
    private BlockPos launch;
    private int startBoatCount,slot=-1;
    private String boatId;
    private boolean missed;
    private Navigator.Terrain grid;
    private boolean railExit;
    private int headingSide,heldDirection,railMissAt;
    private final ArrayDeque<BlockPos> wakes=new ArrayDeque<>();
    private net.minecraft.world.item.ItemStack saddle;
    private boolean destination(Minecraft m){
        if(Atlas.forbidden(goal)||!m.level.getWorldBorder().isWithinBounds(goal)||!m.level.isInWorldBounds(goal))return false;
        if(!m.level.isLoaded(goal))return type.equals("boat")&&m.player.blockPosition().distSqr(goal)>48*48;
        return grid.stand(goal);
    }
    private boolean landing(Minecraft m,BlockPos q){
        if(!grid.stand(q)||!m.level.getFluidState(q).isEmpty()||BaseRailBlock.isRail(m.level,q)||BaseRailBlock.isRail(m.level,q.below()))return false;
        return m.level.noCollision(m.player,new AABB(q.getX()+.19,q.getY(),q.getZ()+.19,q.getX()+.81,q.getY()+1.8,q.getZ()+.81));
    }
    private void startBoat(Minecraft m){
        var p=m.player;var stack=p.getMainHandItem();
        if(launch==null){
            boatId=SurvivalHands.item(stack);
            if(!p.onGround()||p.isCreative()||!boatId.endsWith("_boat")||boatId.contains("chest")||ProtectedStacks.locked(stack)||
                !stack.getComponentsPatch().isEmpty()||Workshop.usable(m,boatId)<1)throw new IllegalStateException("对准空船，或手持普通船对准近岸水面");
            var eye=p.getEyePosition();
            var hit=m.level.clip(new net.minecraft.world.level.ClipContext(eye,eye.add(p.getLookAngle().scale(Math.min(4,p.blockInteractionRange()))),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.SOURCE_ONLY,p));
            var pos=hit.getBlockPos();
            if(hit.getType()!=HitResult.Type.BLOCK||!m.level.getBlockState(pos).is(Blocks.WATER)||!water(m,pos)
                ||!m.level.getEntities(p,new AABB(pos).inflate(1.5),e->e.isAlive()).isEmpty())throw new IllegalStateException("请对准身边无实体的平静水面");
            for(int i=0;i<9;i++)if(p.getInventory().getItem(i).isEmpty()&&!Control.cfg.protectedSlots.contains(i)){slot=i;break;}
            launch=pos.immutable();startBoatCount=Workshop.count(m,boatId);
            if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("放船未获接受");
            message="确认新放置的船";wait=5;return;
        }
        if(wait-->0)return;
        if(ticks>45)throw new IllegalStateException("未能唯一核对新船或驾驶位");
        if(Workshop.count(m,boatId)>=startBoatCount)return;
        var vessels=m.level.getEntitiesOfClass(AbstractBoat.class,new AABB(launch).inflate(1.6),v->v.isAlive()&&!v.isVehicle()&&Combat.id(v).equals(boatId));
        if(vessels.size()!=1)return;
        var vessel=vessels.getFirst();
        if(!p.isWithinEntityInteractionRange(vessel,0)||!p.hasLineOfSight(vessel))throw new IllegalStateException("请靠近已放置的船");
        if(!stack.isEmpty()){
            if(slot<0||!p.getInventory().getItem(slot).isEmpty())throw new IllegalStateException("请留一个空快捷栏用于登船");
            p.getInventory().setSelectedSlot(slot);return;
        }
        mount=vessel;Mooring.remember(m,mount);Combat.face(m,mount.getBoundingBox().getCenter().subtract(p.getEyePosition()));
        m.gameMode.interact(p,mount,new EntityHitResult(mount,mount.getBoundingBox().getCenter()),InteractionHand.MAIN_HAND);wait=10;
    }
    String message="核实载具";
    Ride(Directive d){goal=new BlockPos(d.x(),d.y(),d.z());type=d.item();}
    public String status(){return message;}
    public void cancel(Minecraft m){
        var o=m.options;o.keyUp.setDown(false);o.keyLeft.setDown(false);o.keyRight.setDown(false);o.keyShift.setDown(false);o.keyDown.setDown(false);
    }
    private boolean water(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q)||Atlas.forbidden(q))return false;
        for(int dy=0;dy>=-1;dy--){
            var b=q.above(dy);
            if(!Atlas.forbidden(b)&&m.level.getBlockState(b).is(Blocks.WATER)&&m.level.getFluidState(b).isSource()&&m.level.getBlockState(b.above()).isAir()&&m.level.getBlockState(b.above(2)).isAir()
                &&!m.level.getBlockState(b.below()).is(Blocks.MAGMA_BLOCK))return true;
        }
        return false;
    }
    public boolean tick(Minecraft m){
        var p=m.player;if(grid==null)grid=new Navigator.Terrain(m.level);
        if(++ticks>7200||p.isInLava()||Combat.threat(m))throw new IllegalStateException("载具行程已暂停");
        if(mount==null){
            int limit=type.equals("boat")?768:type.equals("cart")?256:96;
            if(p.blockPosition().distSqr(goal)>limit*limit||!destination(m))throw new IllegalStateException("请指定 "+limit+" 格内可落脚的目的地");
            if(type.equals("boat")&&Math.abs(goal.getY()-p.getBlockY())>5)throw new IllegalStateException("水路终点应在水面附近");
            if(type.equals("cart")&&Atlas.restricted())throw new IllegalStateException("铁轨无法保证绕开禁区或边界，已停止上车");
            if(type.equals("boat")&&(launch!=null||!(m.hitResult instanceof EntityHitResult))){startBoat(m);return false;}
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
            if(!suitable||mount.isVehicle()&&passenger==null||(mount instanceof Leashable l&&l.isLeashed())||!destination(m))
                throw new IllegalStateException("需未拴的空载具与安全目的地");
            if(!p.getMainHandItem().isEmpty())throw new IllegalStateException("请先空手以免误操作");
            if(mount instanceof AbstractHorse horse)saddle=horse.getItemBySlot(EquipmentSlot.SADDLE).copy();
            m.gameMode.interact(p,mount,h,InteractionHand.MAIN_HAND);wait=12;return false;
        }
        if(wait-->0)return false;
        if(passenger!=null&&(!passenger.isAlive()||!mount.getPassengers().contains(passenger)))throw new IllegalStateException("村民已离开指定船");
        if(!mount.isAlive()||m.level.getEntity(mount.getId())!=mount)throw new IllegalStateException("载具已丢失");
        if(saddle!=null&&mount instanceof AbstractHorse horse&&(!horse.isTamed()||!net.minecraft.world.item.ItemStack.matches(saddle,horse.getItemBySlot(EquipmentSlot.SADDLE))))
            throw new IllegalStateException("骑乘中鞍具或驯服状态改变");
        if(type.equals("boat")&&ticks%20==0&&!destination(m))throw new IllegalStateException("已接近终点但未核实可用岸点，请接管");
        if(off>0){
            cancel(m);
            if(!p.isPassenger()&&p.onGround()&&(railExit||p.blockPosition().distSqr(goal)<25)&&landing(m,p.blockPosition())){
                if(type.equals("horse")){
                    if(!(mount instanceof AbstractHorse horse)||horse.getItemBySlot(EquipmentSlot.SADDLE).isEmpty()||p.distanceToSqr(mount)>36)throw new IllegalStateException("坐骑离开停靠点或鞍具不明");
                    Mooring.remember(m,mount);Atlas.mark(m,"坐骑停靠点",mount.blockPosition(),false);
                }
                if(railExit){Atlas.mark(m,"临时下车点",p.blockPosition(),false);throw new IllegalStateException("已错过站点，在安全位置下车并记下路标");}
                Atlas.mark(m,"停靠点",mount.blockPosition(),false);message=passenger==null?"已安全下车":"到站，船上已核对1名村民";return true;
            }
            if(++off>25)throw new IllegalStateException("请核实下车位置");return false;
        }
        if(p.getVehicle()!=mount)throw new IllegalStateException("未乘上指定载具");
        var pos=mount.position();double dx=goal.getX()+.5-pos.x,dz=goal.getZ()+.5-pos.z,dist=Math.hypot(dx,dz);
        if(dist<best-.25){best=dist;stuck=0;}
        if(Atlas.forbidden(mount.blockPosition())||Atlas.forbidden(goal))throw new IllegalStateException("载具已到活动边界，请接管");
        if(++stuck>(type.equals("boat")?200:90)&&!type.equals("cart"))throw new IllegalStateException("行程受阻，已松开按键");
        if(type.equals("cart")){
            if(!missed&&(best<5&&dist>best+2.5||stuck>140&&mount.getDeltaMovement().horizontalDistance()<.03)){missed=true;railMissAt=ticks;}
            if(missed){
                cancel(m);
                var landing=BlockPos.containing(mount.getDismountLocationForPassenger(p));
                if(landing(m,landing)&&mount.getDeltaMovement().horizontalDistance()<.28){
                    railExit=true;off=1;m.options.keyShift.setDown(true);message="已错过站点，核对临时下车点";return false;
                }
                if(ticks-railMissAt>300)throw new IllegalStateException("未找到安全下车点，请手动接管矿车");
                message="已错过站点，等待安全下车点";return false;
            }
        }
        if(dist<3.5&&Math.abs(pos.y-goal.getY())<2){
            var landing=BlockPos.containing(mount.getDismountLocationForPassenger(p));
            if(landing(m,landing)&&landing.distSqr(goal)<25&&mount.getDeltaMovement().horizontalDistance()<.32){
                cancel(m);m.options.keyShift.setDown(true);off=1;message="确认下车点";return false;
            }
            if(dist<1.4){cancel(m);message="等待安全下车点";return false;}
        }
        if(type.equals("cart")){
            if(ticks<35)m.options.keyUp.setDown(true);else m.options.keyUp.setDown(false);
            message="沿铁轨前进，距站点 "+Math.round(dist);return false;
        }
        double desired=Math.atan2(-dx,dz);boolean boat=type.equals("boat")||type.equals("ferry");
        if((boat||type.equals("horse"))&&mount.getControllingPassenger()!=p)throw new IllegalStateException("未取得船只驾驶位");
        boolean good=false;
        if(boat&&(wakes.isEmpty()||wakes.getLast().distSqr(mount.blockPosition())>=9)){
            wakes.addLast(mount.blockPosition().immutable());if(wakes.size()>12)wakes.removeFirst();
        }
        int sideChoice=heldDirection>ticks?headingSide:1;
        for(int arc:boat?new int[]{0,20,-20,45,-45,70,-70,95,-95,120,-120}:new int[]{0,20,-20,45,-45,75,-75}){
            int angle=arc*sideChoice;
            double a=desired+Math.toRadians(angle);boolean safe=true;
            int nmax=(int)Math.min(4,Math.max(1,Math.ceil(dist-(boat?2:1))));
            for(int n=1;n<=nmax&&safe;n++){
                for(double side:new double[]{0,-.68,.68}){
                    var b=BlockPos.containing(pos.x-Math.sin(a)*n+Math.cos(a)*side,pos.y,pos.z+Math.cos(a)*n+Math.sin(a)*side);
                    if(boat&&n>=3&&arc!=0&&wakes.stream().anyMatch(old->old.distSqr(b)<=2)){safe=false;break;}
                    if(boat?!water(m,b):!grid.stand(b)||!grid.open(b.above(2))||!grid.open(b.above(3))){safe=false;break;}
                }
            }
            if(safe){
                if(boat&&angle!=0){headingSide=Integer.signum(angle);heldDirection=ticks+36;}
                desired=a;good=true;break;
            }
        }
        if(!good){cancel(m);throw new IllegalStateException("前方浅滩、障碍或落差，已停下");}
        float yaw=(float)Math.toDegrees(desired);
        if(boat){
            float diff=Mth.wrapDegrees(yaw-mount.getYRot());
            if(mount.getDeltaMovement().horizontalDistance()>.13&&Math.abs(diff)>52){
                m.options.keyUp.setDown(false);m.options.keyDown.setDown(true);
            }else m.options.keyDown.setDown(false);m.options.keyLeft.setDown(diff< -9);m.options.keyRight.setDown(diff>9);
            m.options.keyUp.setDown(Math.abs(diff)<28&&mount.getDeltaMovement().horizontalDistance()<(dist<6?.11:.31));
        }else{p.setYRot(yaw);m.options.keyUp.setDown(true);}
        if(ticks%12==0&&dist<=96)Navigator.showLine(mount.blockPosition(),goal);
        message="距离目的地 "+Math.round(dist)+" 格";return false;
    }
}
