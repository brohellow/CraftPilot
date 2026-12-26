package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.*;
import static cn.craftpilot.Workshop.count;

final class Care implements RunStep {
    final String op;final int limit;int start=-1,age,wait,spent,pearls;RunStep step;String message="核对条件";
    final Set<Integer> young=new HashSet<>();
    Vec3 center;Piglin target;
    Care(String id,int n){op=id;limit=n;}
    public String status(){return message;}
    public void cancel(Minecraft m){
        if(step!=null)step.cancel(m);
        if(op.equals("milk")){m.options.keyUse.setDown(false);if(m.player!=null&&m.gameMode!=null&&m.player.isUsingItem())m.gameMode.releaseUsingItem(m.player);}
    }
    static boolean sick(Minecraft m){
        var p=m.player;return p.hasEffect(MobEffects.BLINDNESS)||p.hasEffect(MobEffects.MINING_FATIGUE)||p.hasEffect(MobEffects.SLOWNESS)||p.hasEffect(MobEffects.NAUSEA)||p.hasEffect(MobEffects.POISON)||p.hasEffect(MobEffects.WITHER)||p.hasEffect(MobEffects.HUNGER)||p.hasEffect(MobEffects.WEAKNESS);
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>2800||p.isCreative()||Combat.threat(m))throw new IllegalStateException("操作超时或附近有威胁");
        if(op.equals("milk")){
            if(!sick(m)){cancel(m);message="已无目标异常状态";return true;}
            if(age>80||p.isUnderWater()||p.isInLava()||p.isOnFire())throw new IllegalStateException("当前不能安全饮奶");
            if(p.hasEffect(MobEffects.FIRE_RESISTANCE)&&p.isInLava())throw new IllegalStateException("仍需防火效果");
            if(!Combat.equip(m,"milk_bucket"))return false;
            if(!p.isUsingItem())m.gameMode.useItem(p,InteractionHand.MAIN_HAND);
            m.options.keyUse.setDown(true);message="饮奶清除状态";return false;
        }
        if(op.equals("barter")){
            if(m.level.dimension()!=net.minecraft.world.level.Level.NETHER||p.getHealth()<14||!p.onGround())throw new IllegalStateException("下界安全地面才可交换");
            boolean gold=false;for(var s:List.of(net.minecraft.world.entity.EquipmentSlot.HEAD,net.minecraft.world.entity.EquipmentSlot.CHEST,net.minecraft.world.entity.EquipmentSlot.LEGS,net.minecraft.world.entity.EquipmentSlot.FEET))
                if(SurvivalHands.item(p.getItemBySlot(s)).startsWith("golden_"))gold=true;
            if(!gold)throw new IllegalStateException("请先穿金甲");
            if(start<0){
                start=count(m,"gold_ingot");pearls=count(m,"ender_pearl");
                if(!(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof Piglin a)||a.isBaby())throw new IllegalStateException("请对准成年猪灵");
                target=a;
            }
            if(wait-->0)return false;
            if(!target.isAlive()||target.isAggressive()||!p.isWithinEntityInteractionRange(target,0)||!p.hasLineOfSight(target))throw new IllegalStateException("猪灵离开或已敌对");
            if(start-count(m,"gold_ingot")!=spent)throw new IllegalStateException("金锭数量与交换记录不一致");
            int got=count(m,"ender_pearl")-pearls;message="已付金锭 "+spent+"/"+limit+" · 珍珠新增 "+got;
            if(got>0||spent>=limit)return true;
            if(Workshop.usable(m,"gold_ingot")<1)throw new IllegalStateException("金锭不足或已保留");
            if(!Combat.equip(m,"gold_ingot"))return false;
            Combat.face(m,target.getBoundingBox().getCenter().subtract(p.getEyePosition()));
            if(!m.gameMode.interact(p,target,new EntityHitResult(target),InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("交换未被接受");
            spent++;wait=150;return false;
        }
        if(center==null)center=p.position();
        var animals=m.level.getEntitiesOfClass(Animal.class,new AABB(center,center).inflate(12),a->a.isAlive()&&Combat.id(a).equals(op));
        if(start<0){
            animals.stream().filter(Animal::isBaby).forEach(a->young.add(a.getId()));start=animals.size();
            if(start>=limit){message="已到种群上限";return true;}
            if(start-young.size()<2)throw new IllegalStateException("没有两只成年动物");
            step=new FieldSkills.Feed(op,2);
        }
        if(step!=null){if(!step.tick(m)){message=step.status();return false;}step.cancel(m);step=null;}
        message="等待核实新生幼体";
        if(animals.stream().anyMatch(a->a.isBaby()&&!young.contains(a.getId()))){message="已观察到新生幼体";return true;}
        if(++wait>280)throw new IllegalStateException("没有观察到新生幼体，不重复消耗饲料");
        return false;
    }
}
