package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

/** Only an explicitly selected frame. Walk both ways on a checked, existing deck. */
final class ShipRecovery implements RunStep {
    final ItemFrame frame;
    final BlockPos origin;
    final Vec3 fixed;
    final int initial;
    final List<BlockPos> route=new ArrayList<>();
    final Set<Integer> known=new HashSet<>();
    int ticks,hit;
    boolean returning;
    Navigator walk;
    DropPickup pickup;
    ShipRecovery(Minecraft m){
        if(m.level.dimension()!=Level.END||!(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof ItemFrame f)||!f.getItem().is(Items.ELYTRA))
            throw new IllegalStateException("请在末地船甲板上对准展示鞘翅的物品展示框");
        if(m.player.getAbilities().instabuild||m.player.getInventory().getFreeSlot()<0||!m.player.onGround())
            throw new IllegalStateException("需要生存模式、背包空位和稳定落脚点");
        frame=f;origin=m.player.blockPosition().immutable();fixed=f.position();initial=Workshop.count(m,"elytra");
        if(Atlas.forbidden(f.blockPosition())||!deck(m,origin))throw new IllegalStateException("未确认末地船上的安全起点");
        var end=BlockPos.containing(f.position().x,origin.getY(),f.position().z);
        var q=origin;route.add(q);
        while(q.distSqr(end)>1&&route.size()<7){
            var next=q.offset(Integer.signum(end.getX()-q.getX()),0,0);
            if(next.equals(q)||!deck(m,next))next=q.offset(0,0,Integer.signum(end.getZ()-q.getZ()));
            if(q.equals(next)||!deck(m,next))break;
            route.add(next);q=next;
        }
        if(q.distSqr(end)>1)throw new IllegalStateException("没有连续可逆的甲板路线，先修好通道");
    }
    boolean deck(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!m.level.getBlockState(q).isAir()||!m.level.getBlockState(q.above()).isAir())return false;
        var b=m.level.getBlockState(q.below());
        return (b.is(Blocks.PURPUR_BLOCK)||b.is(Blocks.PURPUR_PILLAR)||b.is(Blocks.END_STONE_BRICKS))&&b.isFaceSturdy(m.level,q.below(),Direction.UP);
    }
    public String status(){return returning?"鞘翅已入包，沿原甲板返回":hit>0?"核对鞘翅掉落和背包":"复核末地船去程和退路";}
    public void cancel(Minecraft m){if(walk!=null)walk.cancel(m);if(pickup!=null)pickup.cancel(m);}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>500||m.level.dimension()!=Level.END||p.getHealth()<14||Combat.threat(m)||p.hasEffect(net.minecraft.world.effect.MobEffects.LEVITATION)||
            route.stream().anyMatch(q->!deck(m,q)))throw new IllegalStateException("甲板或威胁变化，停止回收");
        if(walk!=null){if(!walk.tick(m))return false;walk.cancel(m);walk=null;}
        if(returning)return p.blockPosition().equals(origin)&&Workshop.count(m,"elytra")>initial;
        if(hit==0){
            if(!frame.isAlive()||frame.level()!=m.level||!frame.position().equals(fixed)||!frame.getItem().is(Items.ELYTRA)||!p.hasLineOfSight(frame))
                throw new IllegalStateException("所选鞘翅展示框已变化");
            if(ticks==1){
                Atlas.mark(m,"末地船退路",origin,false);
                if(route.size()>1)walk=Navigator.localRoute(m,List.copyOf(route.subList(1,route.size())));
                return false;
            }
            if(p.distanceToSqr(frame)>8||!p.onGround()||p.getInventory().getFreeSlot()<0||!p.getMainHandItem().isEmpty())
                throw new IllegalStateException("请空手靠近展示框，确保背包有空位");
            Combat.face(m,frame.getBoundingBox().getCenter().subtract(p.getEyePosition()));
            if(m.hitResult==null||!(m.hitResult instanceof EntityHitResult h)||h.getEntity()!=frame){
                if(ticks>200)throw new IllegalStateException("准星未对准原展示框");return false;
            }
            for(var e:m.level.getEntitiesOfClass(ItemEntity.class,new AABB(fixed,fixed).inflate(5)))known.add(e.getId());
            m.gameMode.attack(p,frame);p.swing(net.minecraft.world.InteractionHand.MAIN_HAND);hit=ticks;return false;
        }
        if(Workshop.count(m,"elytra")>initial&&frame.isAlive()&&frame.getItem().isEmpty()){
            if(pickup!=null){pickup.cancel(m);pickup=null;}
            var back=new ArrayList<>(route.reversed());
            while(!back.isEmpty()&&back.getFirst().equals(p.blockPosition()))back.removeFirst();
            if(!back.isEmpty())walk=Navigator.localRoute(m,back);
            returning=true;return false;
        }
        if(ticks-hit>90)throw new IllegalStateException("鞘翅未确认入包，未再次攻击展示框");
        if(pickup==null){
            for(var e:m.level.getEntitiesOfClass(ItemEntity.class,new AABB(fixed,fixed).inflate(2))){
                if(known.contains(e.getId())||!e.getItem().is(Items.ELYTRA)||!e.onGround()||!route.contains(e.blockPosition()))continue;
                pickup=new DropPickup(e);break;
            }
        }
        if(pickup!=null)pickup.tick(m);
        return false;
    }
}
