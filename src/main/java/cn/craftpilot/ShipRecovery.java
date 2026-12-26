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

/** Explicitly selected or uniquely identified frame. Validate the whole reversible deck before moving. */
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
    private final Map<BlockPos,BlockPos> previous=new HashMap<>();
    private final ArrayDeque<BlockPos> frontier=new ArrayDeque<>();
    private boolean routed;
    private int aiming;
    ShipRecovery(Minecraft m){this(m,false);}
    ShipRecovery(Minecraft m,boolean search){
        if(m.level.dimension()!=Level.END||m.player.getAbilities().instabuild||m.player.getInventory().getFreeSlot()<0||!m.player.onGround()||!m.player.getMainHandItem().isEmpty())
            throw new IllegalStateException("需要在末地生存模式空手站稳并留出背包空位");
        if(search){
            var frames=m.level.getEntitiesOfClass(ItemFrame.class,m.player.getBoundingBox().inflate(48,10,48),
                f->f.isAlive()&&f.getItem().is(Items.ELYTRA)&&!Atlas.forbidden(f.blockPosition())&&m.player.distanceToSqr(f)<=48*48);
            if(frames.size()!=1)throw new IllegalStateException("48 格内未找到唯一的鞘翅展示框，请靠近或对准后指定");
            frame=frames.getFirst();
            boolean ship=false;
            for(var q:BlockPos.withinManhattan(frame.blockPosition(),2,2,2)){
                var b=m.level.getBlockState(q);
                if(b.is(Blocks.PURPUR_BLOCK)||b.is(Blocks.PURPUR_PILLAR)){ship=true;break;}
            }
            if(!ship)throw new IllegalStateException("无末地船结构线索，请手动指定展示框");
        }else{
            if(!(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof ItemFrame f)||!f.getItem().is(Items.ELYTRA))
                throw new IllegalStateException("请在末地船甲板上对准展示鞘翅的物品展示框");
            frame=f;
        }
        origin=m.player.blockPosition().immutable();fixed=frame.position();initial=Workshop.count(m,"elytra");
        if(Atlas.forbidden(frame.blockPosition())||!deck(m,origin))throw new IllegalStateException("未确认末地船上的安全起点");
        previous.put(origin,origin);frontier.add(origin);
    }
    private boolean route(Minecraft m){
        long begin=System.nanoTime(),until=Perf.slice();
        for(int i=0;i<56&&!frontier.isEmpty()&&previous.size()<4096;i++){
            var q=frontier.removeFirst();var eye=Vec3.atBottomCenterOf(q).add(0,m.player.getEyeHeight(),0);
            if(eye.distanceToSqr(frame.getBoundingBox().getCenter())<5.5&&Combat.clear(m,eye,frame.getBoundingBox().getCenter())){
                while(!q.equals(origin)){route.add(q);q=previous.get(q);}
                route.add(origin);Collections.reverse(route);routed=true;break;
            }
            for(var side:Direction.Plane.HORIZONTAL)for(int dy:new int[]{0,1,-1}){
                var next=q.relative(side).above(dy);
                if(previous.containsKey(next)||next.distSqr(origin)>52*52||!deck(m,next))continue;
                if(dy!=0&&!m.level.getBlockState((dy>0?q:next).above(2)).isAir())continue;
                previous.put(next,q);frontier.add(next);
            }
            if(Perf.expired(until))break;
        }
        Perf.record(m,"ship",begin,previous.size());
        if(!routed&&(frontier.isEmpty()||previous.size()>=4096))throw new IllegalStateException("无法建立可逆甲板路线，请先补齐通道");
        return routed;
    }
    boolean deck(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!m.level.getBlockState(q).isAir()||!m.level.getBlockState(q.above()).isAir())return false;
        var b=m.level.getBlockState(q.below());
        return (b.is(Blocks.PURPUR_BLOCK)||b.is(Blocks.PURPUR_PILLAR)||b.is(Blocks.END_STONE_BRICKS)||b.is(Blocks.END_STONE)||b.is(Blocks.COBBLESTONE)||b.is(Blocks.COBBLED_DEEPSLATE)||b.is(Blocks.STONE))&&b.isFaceSturdy(m.level,q.below(),Direction.UP);
    }
    public String status(){return returning?"鞘翅已入包，沿原甲板返回":hit>0?"核对鞘翅掉落和背包":"复核末地船去程和退路";}
    public void cancel(Minecraft m){if(walk!=null)walk.cancel(m);if(pickup!=null)pickup.cancel(m);}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>2400||m.level.dimension()!=Level.END||p.getHealth()<14||Combat.threat(m)||p.hasEffect(net.minecraft.world.effect.MobEffects.LEVITATION)||
            route.stream().anyMatch(q->!deck(m,q)))throw new IllegalStateException("甲板或威胁变化，停止回收");
        if(hit==0&&(!frame.isAlive()||frame.level()!=m.level||!frame.position().equals(fixed)||!frame.getItem().is(Items.ELYTRA)))
            throw new IllegalStateException("指定展示框已变化，未改用其他目标");
        if(!routed){
            if(!origin.equals(p.blockPosition()))throw new IllegalStateException("起点改变，请重新确认路线");
            if(!route(m))return false;
            Atlas.mark(m,"末地船退路",origin,false);
            if(Pilot.job!=null)Pilot.job.event("shipRoute",route.stream().map(Journey.Point::new).toList());
            if(route.size()>1)walk=Navigator.localRoute(m,List.copyOf(route.subList(1,route.size())));
            return false;
        }
        if(walk!=null){if(!walk.tick(m))return false;walk.cancel(m);walk=null;}
        if(returning)return p.blockPosition().equals(origin)&&Workshop.count(m,"elytra")>initial;
        if(hit==0){
            if(!frame.isAlive()||frame.level()!=m.level||!frame.position().equals(fixed)||!frame.getItem().is(Items.ELYTRA)||!p.hasLineOfSight(frame))
                throw new IllegalStateException("所选鞘翅展示框已变化");
            if(!p.isWithinEntityInteractionRange(frame,0)||!p.onGround()||p.getInventory().getFreeSlot()<0||!p.getMainHandItem().isEmpty())
                throw new IllegalStateException("请空手靠近展示框，确保背包有空位");
            Combat.face(m,frame.getBoundingBox().getCenter().subtract(p.getEyePosition()));
            if(m.hitResult==null||!(m.hitResult instanceof EntityHitResult h)||h.getEntity()!=frame){
                if(++aiming>28)throw new IllegalStateException("准星未对准原展示框");return false;
            }
            for(var e:m.level.getEntitiesOfClass(ItemEntity.class,new AABB(fixed,fixed).inflate(5)))known.add(e.getId());
            m.gameMode.attack(p,frame);p.swing(net.minecraft.world.InteractionHand.MAIN_HAND);hit=ticks;return false;
        }
        if(Workshop.count(m,"elytra")>initial&&frame.isAlive()&&frame.getItem().isEmpty()){
            if(pickup!=null){pickup.cancel(m);pickup=null;}
            int k=route.indexOf(p.blockPosition());
            if(k<0)throw new IllegalStateException("鞘翅已入包，已偏离退路，请手动返回");
            var back=new ArrayList<>(route.subList(0,k+1).reversed());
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
