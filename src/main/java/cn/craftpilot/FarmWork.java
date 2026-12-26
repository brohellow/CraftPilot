package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.phys.*;
import net.minecraft.world.InteractionHand;
import static cn.craftpilot.SurvivalHands.*;

final class FarmWork implements RunStep {
    static final Map<String,String> seed=Map.of("wheat","wheat_seeds","carrot","carrot","potato","potato","beetroot","beetroot_seeds","nether_wart","nether_wart");
    static final Map<String,Block> crop=Map.of("wheat",Blocks.WHEAT,"carrot",Blocks.CARROTS,"potato",Blocks.POTATOES,"beetroot",Blocks.BEETROOTS,"nether_wart",Blocks.NETHER_WART);
    final String id;final int want;int done,ticks,delay,phase,before,age;
    BlockPos q;Navigator nav;
    String message="选择成熟作物";
    FarmWork(String id,int n){this.id=id;want=n;}
    public String status(){return message+" "+done+"/"+want;}
    public boolean mining(){return phase==1;}
    public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);if(phase==1&&m.gameMode!=null)m.gameMode.stopDestroyBlock();}
    boolean mature(BlockState s){
        return s.is(crop.get(id))&&(s.getBlock() instanceof CropBlock c?c.isMaxAge(s):s.getValue(NetherWartBlock.AGE)==3);
    }
    public boolean tick(Minecraft m){
        if(++ticks>3600||m.player.isCreative()||Combat.threat(m))throw new IllegalStateException("农田操作暂停，请检查周围安全");
        if(delay-->0)return false;
        if(nav!=null){if(nav.tick(m)){nav.cancel(m);nav=null;}return false;}
        String seeds=seed.get(id);
        if(q==null){
            for(var a:BlockPos.withinManhattan(m.player.blockPosition(),10,3,10))
                if(m.level.isLoaded(a)&&!Atlas.forbidden(a)&&mature(m.level.getBlockState(a))){q=a.immutable();break;}
            if(q==null)throw new IllegalStateException("成熟的 "+id+" 不足，已收并补种 "+done);
            if(Workshop.usable(m,seeds)<1)throw new IllegalStateException("请先准备补种材料 "+seeds);
            if(trace(m,q,false)==null){nav=new Navigator(q,2);message="靠近成熟作物";return false;}
        }
        var state=m.level.getBlockState(q);
        if(phase==0){
            var hit=trace(m,q,false);
            if(hit==null||!mature(state))throw new IllegalStateException("作物状态或视线已改变");
            face(m,hit);m.gameMode.startDestroyBlock(q,hit.getDirection());m.player.swing(InteractionHand.MAIN_HAND);
            phase=1;age=0;delay=3;message="等待收获";return false;
        }
        if(phase==1){
            if(!state.isAir()){
                if(!mature(state)||++age>15)throw new IllegalStateException("已停止收割");
                m.gameMode.continueDestroyBlock(q,Direction.UP);return false;
            }
            m.gameMode.stopDestroyBlock();phase=2;
        }
        if(phase==2){
            if(Workshop.usable(m,seeds)<1)throw new IllegalStateException("未补种 "+q.toShortString()+" 缺 "+seeds);
            if(!Combat.equip(m,seeds))return false;
            var hit=trace(m,q.below(),true);
            if(hit==null||!state.isAir())throw new IllegalStateException("无法补种 "+q.toShortString());
            before=Workshop.count(m,seeds);use(m,hit);phase=3;delay=6;message="检查补种";return false;
        }
        if(!state.is(crop.get(id))||mature(state))throw new IllegalStateException("未确认补种 "+q.toShortString());
        if(Pilot.job!=null)Pilot.job.event("replant",Map.of("crop",id,"position",q.toShortString()));
        q=null;phase=0;return ++done>=want;
    }
    static final class Ranch implements RunStep{
        final boolean milk;final int want;
        int done,ticks,wait,before,damage;Animal animal;Navigator nav;Set<Integer> seen=new HashSet<>();
        Ranch(boolean milk,int n){this.milk=milk;want=n;}
        public String status(){return (milk?"挤奶 ":"剪羊毛 ")+done+"/"+want;}
        public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);}
        int count(Minecraft m){
            int n=0;
            for(int i=0;i<36;i++){var s=m.player.getInventory().getItem(i);if(milk?item(s).equals("milk_bucket"):item(s).endsWith("_wool"))n+=s.getCount();}
            return n;
        }
        public boolean tick(Minecraft m){
            if(++ticks>1600||m.player.isCreative())throw new IllegalStateException("畜牧操作超时或模式不符");
            var p=m.player;
            if(wait>0){
                if(count(m)>before&&(milk||animal instanceof Sheep s&&s.isSheared()&&p.getMainHandItem().getDamageValue()>damage)){
                    animal=null;wait=0;return ++done>=want;
                }
                if(--wait==0)throw new IllegalStateException("未确认产物入包，停止重复操作");
                return false;
            }
            if(animal==null)animal=m.level.getEntitiesOfClass(Animal.class,p.getBoundingBox().inflate(12),
                a->a.isAlive()&&!a.isBaby()&&!seen.contains(a.getId())&&p.hasLineOfSight(a)&&(milk?Combat.id(a).equals("cow"):a instanceof Sheep s&&s.readyForShearing()))
                .stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElseThrow(()->new IllegalStateException("附近没有合适的成年牲畜"));
            if(!animal.isAlive()||!p.hasLineOfSight(animal))throw new IllegalStateException("牲畜离开视线");
            if(p.distanceToSqr(animal)>2.6){
                if(nav==null)nav=new Navigator(animal.blockPosition(),1);
                if(nav.tick(m))nav=null;return false;
            }
            cancel(m);nav=null;
            String tool=milk?"bucket":"shears";
            if(!Combat.equip(m,tool))return false;
            if(Vitals.worn(p.getMainHandItem()))throw new IllegalStateException("工具耐久不足");
            before=count(m);damage=p.getMainHandItem().getDamageValue();seen.add(animal.getId());
            Combat.face(m,animal.getBoundingBox().getCenter().subtract(p.getEyePosition()));
            m.gameMode.interact(p,animal,new EntityHitResult(animal),InteractionHand.MAIN_HAND);wait=45;return false;
        }
    }
}
