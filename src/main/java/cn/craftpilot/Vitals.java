package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.phys.*;
import net.minecraft.core.registries.BuiltInRegistries;

final class Vitals {
    static boolean ally(Entity e){
        return e instanceof net.minecraft.world.entity.player.Player||e instanceof TamableAnimal a&&a.isTame()
            ||e instanceof net.minecraft.world.entity.npc.villager.Villager||e.hasCustomName()||e instanceof Animal a&&a.isBaby();
    }
    static boolean blocked(Minecraft m,Entity target,Vec3 from,Vec3 to){
        return !m.level.getEntities(m.player,new AABB(from,to).inflate(.4),e->e!=target&&ally(e)
            &&e.getBoundingBox().inflate(.35).clip(from,to).isPresent()).isEmpty();
    }
    static boolean worn(ItemStack item){return item.isDamageableItem()&&item.getMaxDamage()-item.getDamageValue()<=5;}
    static Map<String,Object> snapshot(Minecraft m){
        var p=m.player;var out=new LinkedHashMap<String,Object>();var wear=new TreeMap<String,Integer>();
        for(int i=0;i<36;i++){
            var s=p.getInventory().getItem(i);
            if(s.isDamageableItem()&&s.getMaxDamage()-s.getDamageValue()<32)
                wear.merge(SurvivalHands.item(s),s.getMaxDamage()-s.getDamageValue(),Math::min);
        }
        if(!wear.isEmpty())out.put("lowDurability",wear);
        if(p.isUnderWater())out.put("airTicks",p.getAirSupply());
        int reserve=Combat.returnMeals(m),available=Combat.availableFood(m);
        out.put("returnMeals",reserve);out.put("availableFood",available);
        if(reserve>0&&available<=reserve)out.put("foodAdvice","已到返程口粮线，建议先返回或补给。受伤、饥饿和紧急自救优先");
        if(p.isOnFire()){out.put("burning",true);out.put("fireProtection",p.hasEffect(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE));}
        if(p.getTicksFrozen()>0)out.put("frozenTicks",p.getTicksFrozen());
        if(p.isUnderWater()||p.getAirSupply()<p.getMaxAirSupply())out.put("airTicks",p.getAirSupply());
        if(Care.sick(m))out.put("milkAvailable",Workshop.usable(m,"milk_bucket")>0);
        if(emergency(m))out.put("hazard","优先脱险，禁止采集、施工或以饮奶代替灭火");
        if(!p.getActiveEffects().isEmpty()){
            var effects=new TreeMap<String,Integer>();
            for(var eff:p.getActiveEffects())effects.put(BuiltInRegistries.MOB_EFFECT.getKey(eff.getEffect().value()).getPath(),eff.getDuration()/20);
            out.put("effectsSeconds",effects);
        }
        if(p.getHealth()<12||p.getFoodData().getFoodLevel()<10)out.put("risk","暂停远行，补给或撤退");
        return out;
    }
    static boolean emergency(Minecraft m){
        var p=m.player;
        return p.isOnFire()||p.getTicksFrozen()>30||p.isUnderWater()&&p.getAirSupply()<100;
    }
    static int rank(Entity e){
        if(e instanceof Creeper c&&(c.getSwellDir()>0||c.isIgnited()))return -1000;
        return e instanceof Creeper?-20:0;
    }
}
