package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.phys.*;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.enchantment.*;
import static cn.craftpilot.SurvivalHands.*;

final class Village implements RunStep {
    final String id;int ticks,calm;ZombieVillager patient;Combat combat;String status="检查现场";BlockPos center;
    Village(String id){this.id=id;}
    public String status(){return status;}
    public void cancel(Minecraft m){if(combat!=null)combat.cancel(m);}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(id.equals("defense")){
            if(center==null)center=Atlas.at(m,"村庄");
            if(center.distSqr(p.blockPosition())>24*24||++ticks>2400||p.getHealth()<12)throw new IllegalStateException("已到村庄防御边界或需要补给");
            if(combat!=null){
                if(combat.tick(m)){combat.cancel(m);combat=null;}return false;
            }
            if(Combat.threat(m)){combat=new Combat("defend",1);calm=0;status="村庄附近发现敌对目标";return false;}
            status="原地警戒 · 已平静 "+calm/20+" 秒";return ++calm>600;
        }
        if(id.equals("books")){
            var base=p.getMainHandItem();if(base.isEmpty())throw new IllegalStateException("请手持要配装的物品");
            var planned=new HashSet<>(base.getEnchantments().keySet());var good=new ArrayList<String>();var bad=new ArrayList<String>();
            for(int i=0;i<36;i++){
                var s=p.getInventory().getItem(i);var book=s.get(DataComponents.STORED_ENCHANTMENTS);if(book==null)continue;
                for(var key:book.keySet()){
                    String label=key.unwrapKey().map(k->k.identifier().getPath()).orElse("未知")+" "+book.getLevel(key);
                    if(!key.value().canEnchant(base)||planned.stream().anyMatch(a->!a.equals(key)&&!Enchantment.areCompatible(a,key)))bad.add(label);
                    else{good.add(label);planned.add(key);}
                }
            }
            Journal.save(Journal.project(Journal.world(m)).resolve("books.json"),Map.of("item",item(base),"compatible",good,"conflicts",bad));
            status="可用 "+good+" · 冲突 "+bad;return true;
        }
        if(++ticks>6500||m.level.isBrightOutside()&&patient!=null&&m.level.canSeeSky(patient.blockPosition()))throw new IllegalStateException("请遮阳并检查隔离间");
        if(patient==null){
            if(!(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof ZombieVillager z)||!p.hasLineOfSight(z)||!p.isWithinEntityInteractionRange(z,0))
                throw new IllegalStateException("请对准已隔离的虚弱僵尸村民");
            var q=z.blockPosition();int walls=0;
            for(var side:Direction.Plane.HORIZONTAL){
                var v=q.relative(side);
                if(!m.level.getBlockState(v).getCollisionShape(m.level,v).isEmpty())walls++;
            }
            if(walls<4||m.level.canSeeSky(q)||!z.hasEffect(MobEffects.WEAKNESS)||z.isConverting()||Workshop.usable(m,"golden_apple")<1)
                throw new IllegalStateException("需要封闭隔离、遮阳、虚弱状态和普通金苹果");
            if(!Combat.equip(m,"golden_apple"))return false;
            if(!m.gameMode.interact(p,z,h,InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("治疗未开始");
            patient=z;center=q;status="等待治疗，保持隔离";return false;
        }
        if(center.distSqr(p.blockPosition())>64)throw new IllegalStateException("已离开治疗区域");
        if(!patient.isAlive()){
            var converted=m.level.getEntitiesOfClass(Villager.class,new AABB(center).inflate(1.5),v->v.isAlive()&&v.blockPosition().equals(center));
            if(converted.size()!=1)throw new IllegalStateException("无法确认治疗结果");
            status="已在隔离间核对村民";return true;
        }
        if(ticks>50&&!patient.isConverting())throw new IllegalStateException("未确认转化开始");
        return false;
    }
}
