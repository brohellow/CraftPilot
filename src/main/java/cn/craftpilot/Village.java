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
    static final Map<String,String> wants=Map.of("规划耐久修补","durable","规划时运镐","fortune","规划精准采集镐","silk","规划保护护甲","armor","规划力量弓","ranged");
    static List<String> requested(String id){
        return switch(id){
            case "durable"->List.of("unbreaking","mending");
            case "fortune"->List.of("fortune","efficiency","unbreaking","mending");
            case "silk"->List.of("silk_touch","efficiency","unbreaking","mending");
            case "armor"->List.of("protection","unbreaking","mending");
            case "ranged"->List.of("power","unbreaking","mending");
            default->List.of();
        };
    }
    final String id;int ticks,calm;ZombieVillager patient;Combat combat;String status="检查现场";BlockPos center;
    int lastRaid=-10000,waves,spotted,lastSize,issuedAt,appleStart;
    Navigator approach;
    ZombieVillager pending;boolean thrown;int throwTick;
    private boolean watch(Minecraft m){
        var p=m.player;
        if(center==null)center=Atlas.at(m,"村庄");
        if(center.distSqr(p.blockPosition())>24*24||++ticks>12000||p.getHealth()<12||p.getFoodData().getFoodLevel()<=6)
            throw new IllegalStateException("已到村庄防御边界或需补给，未宣告袭击结束");
        if(ticks%20==1){
            var seen=m.level.getEntitiesOfClass(net.minecraft.world.entity.raid.Raider.class,new AABB(center).inflate(48,16,48),e->e.isAlive()&&p.hasLineOfSight(e)&&!e.isInvisibleTo(p));
            int count=seen.size();
            if(count>0){
                boolean wave=lastRaid<0||ticks-lastRaid>=100;
                if(wave){
                    waves++;Pilot.notice(m,"村庄发现第 "+waves+" 批可见袭击者 · "+count+" 个");
                    if(Pilot.job!=null)Pilot.job.event("raiderSighted",Map.of("batch",waves,"count",count,"range",48));
                }
                lastRaid=ticks;calm=0;spotted=Math.max(spotted,count);
            }
            lastSize=count;
        }
        if(combat!=null){
            if(combat.tick(m)){combat.cancel(m);combat=null;}
            status="防御村庄 · 可见袭击者 "+lastSize+" · 第 "+waves+" 批";return false;
        }
        if(Combat.threat(m)){combat=new Combat("defend",1);calm=0;status="村庄附近发现敌对目标";return false;}
        status="警戒 · 可见袭击者 "+lastSize+" · 平静 "+calm/20+" 秒";
        if(++calm<(waves>0?1800:600))return false;
        status="结束警戒 · 观察到 "+waves+" 批，不代表袭击已结束";return true;
    }
    private boolean isolated(Minecraft m,ZombieVillager z){
        var q=z.blockPosition();int walls=0;
        for(var side:Direction.Plane.HORIZONTAL){
            var v=q.relative(side);
            if(m.level.getBlockState(v).isFaceSturdy(m.level,v,side.getOpposite()))walls++;
        }
        return walls==4&&!m.level.canSeeSky(q)&&!z.isOnFire()&&!z.isInWater()&&!z.isBaby()
            &&m.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(q).inflate(4,2,4),a->a!=m.player&&a!=z&&a.isAlive()).isEmpty();
    }
    private boolean weaken(Minecraft m,ZombieVillager z){
        if(thrown){
            if(ticks-throwTick>65)throw new IllegalStateException("未确认虚弱效果，停止重复投掷");
            return false;
        }
        var p=m.player;
        if(!id.equals("weaken"))throw new IllegalStateException("需先施加虚弱，或使用「投药治疗隔离村民」");
        if(p.distanceToSqr(z)<20.25||p.distanceToSqr(z)>49)throw new IllegalStateException("请与隔离目标保持 4.5 至 7 格距离");
        var inv=p.getInventory();int slot=-1;
        for(int i=0;i<9;i++){
            var stack=inv.getItem(i);var potion=stack.get(DataComponents.POTION_CONTENTS);
            if(!stack.is(net.minecraft.world.item.Items.SPLASH_POTION)||potion==null||!potion.customEffects().isEmpty()||ProtectedStacks.locked(stack))continue;
            if(potion.potion().flatMap(k->k.unwrapKey()).map(k->k.identifier().getPath()).orElse("").equals("weakness")){slot=i;break;}
        }
        if(slot<0||Workshop.count(m,"splash_potion")<=Intent.reserve("splash_potion"))throw new IllegalStateException("请在快捷栏准备一瓶普通喷溅型虚弱药水");
        if(inv.getSelectedSlot()!=slot){inv.setSelectedSlot(slot);return false;}
        var aim=z.getEyePosition().subtract(p.getEyePosition());
        if(!Combat.clear(m,p.getEyePosition(),z.getEyePosition())||Vitals.blocked(m,z,p.getEyePosition(),z.getEyePosition()))throw new IllegalStateException("投掷路径不安全");
        Combat.face(m,aim);
        // A splash potion launches 20 degrees above the look direction.
        p.setXRot(Math.min(89,p.getXRot()+20-(float)(aim.horizontalDistance()*1.6)));
        if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("未能投掷虚弱药水");
        thrown=true;throwTick=ticks;status="等待虚弱效果 · 核实后靠近隔离间";return false;
    }
    Village(String id){this.id=id;}
    public String status(){return status;}
    public void cancel(Minecraft m){if(approach!=null)approach.cancel(m);if(combat!=null)combat.cancel(m);}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(id.equals("defense"))return watch(m);
        if(id.equals("books")||wants.containsValue(id)){
            var desired=requested(id);
            var base=p.getMainHandItem();if(base.isEmpty())throw new IllegalStateException("请手持要配装的物品");
            var planned=new LinkedHashSet<>(base.getEnchantments().keySet());var good=new ArrayList<String>();var bad=new ArrayList<String>();
            for(int i=0;i<36;i++){
                var s=p.getInventory().getItem(i);if(ProtectedStacks.locked(s))continue;var book=s.get(DataComponents.STORED_ENCHANTMENTS);if(book==null)continue;
                for(var key:book.keySet()){
                    if(!desired.isEmpty()&&!desired.contains(key.unwrapKey().map(k->k.identifier().getPath()).orElse("")))continue;
                    String label=key.unwrapKey().map(k->k.identifier().getPath()).orElse("未知")+" "+book.getLevel(key);
                    if(!key.value().canEnchant(base)||planned.stream().anyMatch(a->!a.equals(key)&&!Enchantment.areCompatible(a,key)))bad.add(label);
                    else{good.add(label);planned.add(key);}
                }
            }
            var missing=new ArrayList<>(desired);
            for(var key:planned)key.unwrapKey().ifPresent(k->missing.remove(k.identifier().getPath()));
            var quotes=BookMarket.suggestions(m,base,planned,missing,desired.isEmpty());
            for(var key:planned)key.unwrapKey().ifPresent(k->missing.remove(k.identifier().getPath()));
            var summary=Map.of("item",item(base),"requested",desired,"notFoundOrIncompatible",missing,"compatible",good,"conflicts",bad,"missingAtMerchant",quotes,"emeralds",Workshop.usable(m,"emerald"),"blankBooks",Workshop.usable(m,"book"));
            Journal.save(Journal.project(Journal.world(m)).resolve("books.json"),summary);
            if(Pilot.job!=null)Pilot.job.event("books",summary);
            status=(missing.isEmpty()?"":"待找或不兼容 "+missing+" · ")+"可用 "+good.size()+" · 冲突 "+bad.size()+" · 可购缺书 "+quotes.size()+(quotes.isEmpty()?"":" · "+quotes.getFirst());return true;
        }
        if(++ticks>6500||m.level.isBrightOutside()&&patient!=null&&m.level.canSeeSky(patient.blockPosition()))throw new IllegalStateException("请遮阳并检查隔离间");
        if(patient==null){
            if(pending==null){
                if(m.hitResult instanceof EntityHitResult h&&h.getEntity() instanceof ZombieVillager z)pending=z;
                else if(id.equals("weaken")){
                    var targets=m.level.getEntitiesOfClass(ZombieVillager.class,p.getBoundingBox().inflate(7),v->v.isAlive()&&p.hasLineOfSight(v)&&
                        p.getLookAngle().dot(v.getEyePosition().subtract(p.getEyePosition()).normalize())>.997&&isolated(m,v));
                    if(targets.size()!=1)throw new IllegalStateException("请将准星对准唯一隔离目标的头部");
                    pending=targets.getFirst();
                }else throw new IllegalStateException("请先对准遮阳且隔离的僵尸村民");
            }
            var z=pending;var q=z.blockPosition();
            if(!z.isAlive()||!p.hasLineOfSight(z)||!isolated(m,z)||z.isConverting()||Workshop.usable(m,"golden_apple")<1)
                throw new IllegalStateException("需要封闭隔离、遮阳、清空旁人及普通金苹果");
            if(!z.hasEffect(MobEffects.WEAKNESS))return weaken(m,z);
            if(!p.isWithinEntityInteractionRange(z,0)){
                if(!thrown)throw new IllegalStateException("请在可交互距离内使用金苹果");
                if(ticks-throwTick>180||Atlas.forbidden(q))throw new IllegalStateException("请在虚弱消失前靠近后使用「治疗隔离村民」");
                if(approach==null)approach=new Navigator(q,2);
                status="已确认虚弱，靠近隔离间";
                if(approach.tick(m)&&!p.isWithinEntityInteractionRange(z,0))throw new IllegalStateException("无法从安全站位接触目标");
                return false;
            }
            if(approach!=null){approach.cancel(m);approach=null;}
            if(!Combat.equip(m,"golden_apple"))return false;
            if(ProtectedStacks.locked(p.getMainHandItem())||!p.getMainHandItem().getComponentsPatch().isEmpty())throw new IllegalStateException("请使用未锁定的普通金苹果");
            appleStart=Workshop.count(m,"golden_apple");
            Combat.face(m,z.getEyePosition().subtract(p.getEyePosition()));
            if(!m.gameMode.interact(p,z,new EntityHitResult(z),InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("治疗未开始");
            patient=z;center=q;issuedAt=ticks;status="等待治疗，保持隔离";return false;
        }
        if(center.distSqr(p.blockPosition())>64)throw new IllegalStateException("已离开治疗区域");
        if(!patient.isAlive()){
            var converted=m.level.getEntitiesOfClass(Villager.class,new AABB(center).inflate(1.5),v->v.isAlive()&&v.blockPosition().equals(center));
            if(converted.size()!=1)throw new IllegalStateException("无法确认治疗结果");
            status="已在隔离间核对村民";return true;
        }
        if(ticks-issuedAt>50&&(!patient.isConverting()||Workshop.count(m,"golden_apple")!=appleStart-1))throw new IllegalStateException("未确认转化开始");
        return false;
    }
}
