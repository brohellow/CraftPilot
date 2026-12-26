package cn.craftpilot;
import java.util.*;
import java.util.regex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffectInstance;
import static cn.craftpilot.SurvivalHands.item;

/** Exact, user-initiated station and preparation actions. The model cannot select arbitrary quantities or a different effect. */
final class SupplyActions {
    private static final Map<String,String> potions=Map.of("力量","strength","抗火","fire_resistance","水肺","water_breathing",
        "迅捷","swiftness","治疗","healing","夜视","night_vision");
    private static final Pattern BREW=Pattern.compile("(?:批量)?酿造([1-3])瓶(力量|抗火|水肺|迅捷|治疗|夜视)药水");
    private static final Pattern DRINK=Pattern.compile("(?:喝|饮用|战前喝)(力量|抗火|水肺|迅捷|治疗|夜视)药水");
    private static final Pattern ROUND=Pattern.compile("农场轮值([1-4])轮");
    static List<Directive> local(String text){
        if(text.matches("准备(水下|抗火|远程)药水"))return List.of(Directive.make("supply",switch(text){case "准备水下药水"->"kit_dive";case "准备抗火药水"->"kit_fire";default->"kit_range";},1));
        if(text.equals("接村民上船"))return List.of(Directive.make("supply","embark",1));
        if(text.equals("拆船卸下村民"))return List.of(Directive.make("supply","unload",1));
        var cut=Pattern.compile("切石([1-9][0-9]?)(?:个|块|件)?([a-z_]{1,38}|石台阶|石砖|石楼梯|石砖台阶|石砖楼梯|圆石台阶|圆石楼梯)").matcher(text);
        if(cut.matches()){
            var id=switch(cut.group(2)){
                case "石台阶"->"stone_slab";case "石砖"->"stone_bricks";case "石楼梯"->"stone_stairs";case "石砖台阶"->"stone_brick_slab";
                case "石砖楼梯"->"stone_brick_stairs";case "圆石台阶"->"cobblestone_slab";case "圆石楼梯"->"cobblestone_stairs";default->cut.group(2);
            };
            return List.of(Directive.make("supply","cut_"+id,Integer.parseInt(cut.group(1))));
        }
        var m=BREW.matcher(text);
        if(m.matches())return List.of(Directive.make("supply","brew_"+potions.get(m.group(2)),Integer.parseInt(m.group(1))));
        m=DRINK.matcher(text);
        if(m.matches())return List.of(Directive.make("supply","drink_"+potions.get(m.group(1)),1));
        m=ROUND.matcher(text);
        if(m.matches())return List.of(Directive.make("supply","rotation",Integer.parseInt(m.group(1))));
        if(text.equals("检查战前药水"))return List.of(Directive.make("supply","potions",1));
        return List.of();
    }
    static boolean valid(Directive d){
        var id=d.item();int n=d.n();
        if(id.startsWith("cut_"))return n>=1&&n<=64&&id.matches("cut_[a-z_]{1,38}");
        if(id.startsWith("brew_"))return n>=1&&n<=3&&potions.containsValue(id.substring(5));
        if(id.startsWith("drink_"))return n==1&&potions.containsValue(id.substring(6));
        if(id.equals("rotation"))return n>=1&&n<=4;
        return n==1&&Set.of("potions","embark","unload","kit_dive","kit_fire","kit_range").contains(id);
    }
    static RunStep create(Directive d){
        if(!valid(d))throw new IllegalStateException("请核对本次工位操作");
        String id=d.item();
        if(id.startsWith("kit_"))return new PotionKit(id);
        if(id.startsWith("cut_"))return new StoneOrder(id.substring(4),d.n());
        if(id.startsWith("brew_"))return new StationWork(id.substring(5),d.n());
        if(id.equals("rotation"))return new Rotation(d.n());
        if(id.equals("embark")||id.equals("unload"))return new VillagerTransport(id.equals("unload"));
        return new Dose(id.equals("potions")?"":id.substring(6));
    }
    static String effect(ItemStack s){
        if(!item(s).equals("potion"))return "";
        var data=s.get(DataComponents.POTION_CONTENTS);
        if(data==null||!data.customEffects().isEmpty())return "";
        return data.potion().flatMap(v->v.unwrapKey()).map(k->k.identifier().getPath()).orElse("");
    }
    private static final class PotionKit implements RunStep {
        final List<String> effects;String message="核对药水和时长";
        PotionKit(String k){effects=switch(k){case "kit_dive"->List.of("water_breathing","night_vision");case "kit_fire"->List.of("fire_resistance","healing");default->List.of("swiftness","night_vision","healing");};}
        public String status(){return message;}
        public boolean tick(Minecraft m){
            var needs=new ArrayList<String>();var slots=new TreeMap<String,Integer>();var seconds=new TreeMap<String,Integer>();
            var p=m.player;
            for(String id:effects){
                int best=0,slot=-1;
                for(var e:p.getActiveEffects()){
                    var key=net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(e.getEffect().value()).getPath();
                    if(key.equals(id.equals("swiftness")?"speed":id))best=e.isInfiniteDuration()?Integer.MAX_VALUE:e.getDuration()/20;
                }
                for(int i=0;i<36;i++){
                    var stack=p.getInventory().getItem(i);
                    if(!ProtectedStacks.locked(stack)&&effect(stack).replaceFirst("^(long_|strong_)","").equals(id)){slot=i;break;}
                }
                seconds.put(id,best);if(slot>=0)slots.put(id,slot+1);
                if(best<30&&slot<0)needs.add(id);
            }
            var report=Map.of("needed",needs,"availableSlots",slots,"seconds",seconds);
            Journal.save(Journal.project(Journal.world(m)).resolve("potion-kit.json"),report);
            if(Pilot.job!=null)Pilot.job.event("potionKit",report);
            message=needs.isEmpty()?"药水已备 · 槽位 "+slots:"不足30秒且无备用，建议撤退或补充 "+needs;
            return true;
        }
    }
    private static final class Dose implements RunStep {
        final String effect;int slot=-1,old=-1,ticks,remaining,seen;float hp;ItemStack selected;
        String message="检查战前状态";
        Dose(String id){effect=id;}
        public String status(){return message;}
        public void cancel(Minecraft m){
            m.options.keyUse.setDown(false);
            if(m.player==null)return;
            if(selected!=null&&m.player.isUsingItem()&&ItemStack.isSameItemSameComponents(m.player.getUseItem(),selected)){
                if(m.gameMode!=null)m.gameMode.releaseUsingItem(m.player);
            }
            if(old>=0&&m.player.getInventory().getSelectedSlot()==slot)m.player.getInventory().setSelectedSlot(old);
        }
        static int left(Minecraft m,ItemStack potion){
            int result=0;
            for(var e:potion.get(DataComponents.POTION_CONTENTS).getAllEffects()){
                var active=m.player.getEffect(e.getEffect());
                if(active!=null&&active.getAmplifier()>=e.getAmplifier())result=Math.max(result,active.isInfiniteDuration()?Integer.MAX_VALUE:active.getDuration());
            }
            return result;
        }
        public boolean tick(Minecraft m){
            var p=m.player;var inv=p.getInventory();
            if(++ticks>110||p.isCreative()||Combat.threat(m)||p.isUnderWater()||p.isInLava()||p.isOnFire()||p.containerMenu!=p.inventoryMenu)
                throw new IllegalStateException("战前准备需要安全、无威胁的站位");
            if(effect.isEmpty()){
                var bag=new TreeMap<String,Integer>();var active=new TreeMap<String,Integer>();var expired=new ArrayList<String>();
                for(int i=0;i<36;i++){
                    var s=inv.getItem(i);String id=effect(s);
                    if(!id.isEmpty()&&!ProtectedStacks.locked(s))bag.merge(id,s.getCount(),Integer::sum);
                }
                for(var e:p.getActiveEffects()){
                    var key=e.getEffect().unwrapKey().map(k->k.identifier().getPath()).orElse("unknown");
                    int secs=e.isInfiniteDuration()?-1:e.getDuration()/20;active.put(key,secs);
                    if(secs>=0&&secs<30&&e.getEffect().value().isBeneficial())expired.add(key);
                }
                var report=Map.of("available",bag,"activeSeconds",active,"under30s",expired);
                Journal.save(Journal.project(Journal.world(m)).resolve("potions.json"),report);
                if(Pilot.job!=null)Pilot.job.event("potions",report);
                message=expired.isEmpty()?"可用药水 "+bag:"效果不足30秒，建议撤退或续用 "+expired;return true;
            }
            if(slot<0){
                if(p.isUsingItem()||!p.onGround())throw new IllegalStateException("请先站稳并停止其他操作");
                for(int i=0;i<9;i++){
                    var s=inv.getItem(i);String name=effect(s);
                    if(!name.equals(effect)||ProtectedStacks.locked(s))continue;
                    slot=i;selected=s.copy();break;
                }
                if(slot<0||Workshop.count(m,"potion")<=Intent.reserve("potion"))throw new IllegalStateException("快捷栏缺少未锁定的对应普通药水");
                remaining=left(m,selected);hp=p.getHealth();
                if(remaining>=600||effect.equals("healing")&&hp>=p.getMaxHealth()){message="当前效果充足，保留药水";return true;}
                old=inv.getSelectedSlot();inv.setSelectedSlot(slot);message="核对药水 "+effect;return false;
            }
            if(inv.getSelectedSlot()!=slot)throw new IllegalStateException("药水槽位已切换");
            if(seen==0){
                if(!ItemStack.matches(selected,p.getMainHandItem())||!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())
                    throw new IllegalStateException("无法使用指定药水");
                seen=ticks;m.options.keyUse.setDown(true);message="饮用 "+effect;return false;
            }
            if(p.isUsingItem()){
                if(!ItemStack.isSameItemSameComponents(p.getUseItem(),selected))throw new IllegalStateException("手中药水已变化");
                m.options.keyUse.setDown(true);return false;
            }
            m.options.keyUse.setDown(false);
            if(!ItemStack.matches(selected,p.getMainHandItem())&&(effect.equals("healing")?p.getHealth()>hp:left(m,selected)>remaining)){
                cancel(m);message="已核对药水效果 "+effect;return true;
            }
            if(ticks-seen>50)throw new IllegalStateException("未核对到预期药效，请检查状态");
            return false;
        }
    }
}
