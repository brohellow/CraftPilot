package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.phys.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import java.util.*;
import static cn.craftpilot.SurvivalHands.*;

/** Only explicitly requested actions on a vehicle already observed in this level/session. */
final class Mooring implements RunStep{
    private static java.lang.ref.WeakReference<Object> world=new java.lang.ref.WeakReference<>(null);
    private static UUID horse,boat;
    static void remember(Minecraft m,Entity e){
        if(world.get()!=m.level){world=new java.lang.ref.WeakReference<>(m.level);horse=boat=null;}
        if(e instanceof AbstractHorse)horse=e.getUUID();
        if(e instanceof AbstractBoat)boat=e.getUUID();
    }
    final boolean tie;int age,phase,wait,before;String id,message;
    Entity entity;BlockPos fence;
    Mooring(boolean tie){this.tie=tie;message=tie?"核查坐骑和拴马桩":"核查亲自放置的空船";}
    public String status(){return message;}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>150||world.get()!=m.level||!p.onGround()||p.isPassenger()||p.isCreative()||Combat.threat(m))
            throw new IllegalStateException("仅限本次游戏的坐骑或自放船，请在安全地面操作");
        if(wait-->0)return false;
        if(phase==3){
            if(Workshop.count(m,id)>before){boat=null;message="已回收入包";return true;}
            if(age>120)throw new IllegalStateException("未确认船已入包，请核对水面掉落物");
            return false;
        }
        if(entity==null){
            var wanted=tie?horse:boat;
            if(wanted==null)throw new IllegalStateException("没有可用的本次载具记录");
            entity=m.level.getEntities(p,p.getBoundingBox().inflate(5),e->e.getUUID().equals(wanted)).stream().findFirst()
                .orElseThrow(()->new IllegalStateException("目标不在身边"));
        }
        if(!tie&&!entity.isAlive()&&phase==1){phase=3;return false;}
        if(!entity.isAlive()||!p.isWithinEntityInteractionRange(entity,0)||!p.hasLineOfSight(entity)||entity.isVehicle()||Atlas.forbidden(entity.blockPosition()))
            throw new IllegalStateException("载具已离开、被骑乘或超出交互距离");
        if(tie){
            if(!(entity instanceof AbstractHorse mount)||!mount.isTamed()||mount.getItemBySlot(EquipmentSlot.SADDLE).isEmpty())throw new IllegalStateException("坐骑或鞍具已变化");
            if(phase==0){
                if(mount.isLeashed()||Workshop.usable(m,"lead")==0)throw new IllegalStateException("需要未拴的坐骑和可用拴绳");
                if(!(m.hitResult instanceof BlockHitResult h)||!(m.level.getBlockState(h.getBlockPos()).getBlock() instanceof FenceBlock)||Atlas.forbidden(h.getBlockPos()))
                    throw new IllegalStateException("请先手持拴绳并对准围栏柱");
                if(!item(p.getMainHandItem()).equals("lead")||ProtectedStacks.locked(p.getMainHandItem()))throw new IllegalStateException("请先手持未锁定的拴绳");
                if(!Leashable.leashableLeashedTo(p).isEmpty())throw new IllegalStateException("请先处理手中的其他拴绳");
                fence=h.getBlockPos().immutable();
                if(Vec3.atCenterOf(fence).distanceTo(entity.position())>5||trace(m,fence,false)==null)throw new IllegalStateException("请靠近围栏柱和坐骑");
                Combat.face(m,entity.getEyePosition().subtract(p.getEyePosition()));
                m.gameMode.interact(p,entity,new EntityHitResult(entity,entity.getBoundingBox().getCenter()),InteractionHand.MAIN_HAND);
                phase=1;wait=6;return false;
            }
            if(phase==1){
                if(mount.getLeashHolder()!=p){if(age>40)throw new IllegalStateException("未确认坐骑已牵住");return false;}
                if(Leashable.leashableLeashedTo(p).size()!=1)throw new IllegalStateException("有其他坐骑牵连，停止拴桩");
                var hit=trace(m,fence,false);
                if(hit==null||!(m.level.getBlockState(fence).getBlock() instanceof FenceBlock))throw new IllegalStateException("拴马桩已变化");
                use(m,hit);phase=2;wait=5;return false;
            }
            if(mount.getLeashHolder() instanceof LeashFenceKnotEntity knot&&knot.blockPosition().distSqr(fence)<=1){
                Atlas.mark(m,"拴马桩",fence,true);message="已核实拴绳、鞍具和拴马桩";return true;
            }
            return false;
        }
        if(!(entity instanceof AbstractBoat vessel)||vessel.isLeashed()||vessel.hasCustomName()||vessel.getDeltaMovement().horizontalDistance()>.08
             ||!p.getMainHandItem().isEmpty()||p.getInventory().getFreeSlot()<0)throw new IllegalStateException("空手靠近静止的自放空船并留出背包空位");
        if(!m.level.getEntities(p,vessel.getBoundingBox().inflate(.5),e->e!=entity&&e instanceof LivingEntity).isEmpty())
            throw new IllegalStateException("船旁有生物，暂停回收");
        if(phase==0){id=item(vessel.getPickResult());before=Workshop.count(m,id);phase=1;}
        if(age>90)throw new IllegalStateException("未确认拆船，已停止操作");
        Combat.face(m,vessel.getBoundingBox().getCenter().subtract(p.getEyePosition()));m.gameMode.attack(p,vessel);wait=10;return false;
    }
}
