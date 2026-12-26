package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** Each transfer reconciles the inventory before another debit can start. */
final class OrderSupply implements RunStep {
    private final BlockPos box;
    private final String expected;
    private final List<Directive> plan;
    private String detail="核对出货箱";
    private Navigator nav;
    private Storage take;
    private int age,batches,initial,quantity;
    private String material;
    OrderSupply(Minecraft m,List<Directive> plan){
        if(!Sense.solo(m)||m.player.isCreative()||plan.isEmpty()||plan.stream().anyMatch(d->!d.valid()||!d.op().equals("craft")))
            throw new IllegalStateException("请在单人生存中输入纯制作订单");
        this.plan=List.copyOf(plan);
        box=Atlas.at(m,"出货箱");expected=Pilot.block(m,box);
        if(!Set.of("minecraft:barrel","minecraft:chest").contains(expected)||snapshot(m).isEmpty())
            throw new IllegalStateException("请先登记出货箱，并对准它执行查看库存");
    }
    static Map<String,Integer> allocation(Map<String,Integer> missing,Map<String,Integer> stock){
        var free=new TreeMap<>(stock);var out=new TreeMap<String,Integer>();
        var keys=new ArrayList<>(missing.keySet());
        keys.sort(Comparator.comparingInt(k->Set.of("log","planks","fuel","stone_material").contains(k)?1:0));
        for(String id:keys){
            int gap=missing.get(id);
            for(var e:free.entrySet()){
                String key=e.getKey();
                if(!key.matches("[a-z0-9_]{1,64}")||!id.equals(key)&&!id.equals(ProtectedStacks.group(key)))continue;
                int n=Math.min(gap,e.getValue());if(n<=0)continue;
                out.merge(key,n,Integer::sum);gap-=n;e.setValue(e.getValue()-n);
                if(gap==0)break;
            }
        }
        return out;
    }
    private Map<String,Integer> snapshot(Minecraft m){
        var a=Atlas.load(m);
        return a.stock.getOrDefault("箱"+box.getX()+"_"+box.getY()+"_"+box.getZ(),Map.of());
    }
    public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);if(take!=null)take.cancel(m);}
    public String status(){return detail;}
    public boolean ownsScreen(Minecraft m){return take!=null&&take.ownsScreen(m);}
    public boolean tick(Minecraft m){
        if(++age>4800||Combat.threat(m)||m.player.isCreative()||!m.level.isLoaded(box)||box.distSqr(m.player.blockPosition())>4096||
            !box.equals(Atlas.at(m,"出货箱"))||Atlas.forbidden(box)||!expected.equals(Pilot.block(m,box)))throw new IllegalStateException("订单现场变化，已停止取料");
        if(take!=null){
            detail=take.status();
            if(take.tick(m)){
                take.cancel(m);take=null;
                if(Workshop.count(m,material)-initial!=quantity)throw new IllegalStateException("取料数量不符，请重新核账");
                batches++;
                if(Pilot.job!=null)Pilot.job.event("orderWithdrawal",Map.of("item",material,"count",quantity));
            }
            return false;
        }
        if(nav!=null){if(nav.tick(m)){nav.cancel(m);nav=null;}return false;}
        var gap=Workshop.order(m,plan);
        if(gap.isEmpty()){detail="材料已齐，可确认制作订单";return true;}
        var available=allocation(gap,snapshot(m));
        if(available.isEmpty()||batches>=24)throw new IllegalStateException("出货箱已取 "+batches+" 批，尚缺 "+gap);
        if(SurvivalHands.trace(m,box,false)==null){
            if(m.player.blockPosition().distSqr(box)<=4)throw new IllegalStateException("箱子被遮挡，请重新选择站位");
            nav=new Navigator(box,2);detail="接近登记出货箱";return false;
        }
        material=available.keySet().iterator().next();
        quantity=Math.min(64,available.get(material));initial=Workshop.count(m,material);
        take=new Storage(material,quantity,false).at(box);
        return false;
    }
}
