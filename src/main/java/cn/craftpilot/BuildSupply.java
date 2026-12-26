package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import static cn.craftpilot.SurvivalHands.*;

/** A user-authorized bill of materials. Only the registered outbound chest is used. */
final class BuildSupply implements RunStep {
    private final Site site;
    private final BlockPos source;
    private final String expected;
    private final Map<String,Integer> targets;
    private Storage take;private Navigator nav;
    private int ticks,batches;
    private String detail="检查出货箱";
    BuildSupply(Minecraft m,Site site){
        this.site=site;
        if(!Sense.solo(m)||m.player.isCreative()||!site.world.equals(Journal.world(m))||!site.clear())throw new IllegalStateException("请先在生存模式完成勘察");
        source=Atlas.at(m,"出货箱");expected=Pilot.block(m,source);
        if(!m.level.isLoaded(source)||source.distSqr(m.player.blockPosition())>64*64||Atlas.forbidden(source)
            ||!Set.of("minecraft:chest","minecraft:barrel").contains(expected))throw new IllegalStateException("请在 64 格内登记箱子或木桶为出货箱");
        targets=Map.copyOf(site.remaining);
    }
    public String status(){return detail;}
    public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);if(take!=null)take.cancel(m);}
    public boolean ownsScreen(Minecraft m){return take!=null&&take.ownsScreen(m);}
    public boolean tick(Minecraft m){
        if(++ticks>9000||m.player.isCreative()||!Sense.solo(m)||Combat.threat(m)||!site.world.equals(Journal.world(m))
            ||!source.equals(Atlas.at(m,"出货箱"))||!m.level.isLoaded(source)||!expected.equals(Pilot.block(m,source))||Atlas.forbidden(source))
            throw new IllegalStateException("出货箱或现场发生变化，已停止备料");
        if(take!=null){
            detail=take.status();
            if(take.tick(m)){take.cancel(m);take=null;batches++;}return false;
        }
        if(nav!=null){if(nav.tick(m)){nav.cancel(m);nav=null;}detail="接近已登记出货箱";return false;}
        if(trace(m,source,false)==null){
            if(ticks>1800)throw new IllegalStateException("请站到能看见出货箱的位置重试");
            nav=new Navigator(source,2);return false;
        }
        for(var e:new TreeMap<>(targets).entrySet()){
            String id=e.getKey();int gap=e.getValue()-Workshop.usable(m,id);if(gap<=0)continue;
            if(batches>=36||m.player.getInventory().getFreeSlot()<0)throw new IllegalStateException("已取 "+batches+" 批，请先施工或腾出背包");
            int limit=Math.min(64,gap);
            take=new Storage(id,limit,false).at(source);detail="按清单取 "+id+" ×"+limit;return false;
        }
        site.saveShortage(m);detail="清单已备齐 · 请回蓝图确认施工";return true;
    }
}
