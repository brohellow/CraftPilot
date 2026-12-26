package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
final class Rotation implements RunStep{
    int tick,done,turn,cycle;FarmWork next;
    final List<String> crops=List.of("wheat","carrot","potato","beetroot","nether_wart");
    public String status(){return next==null?"巡田 · 第 "+cycle+" 轮 · 补种 "+done:next.status();}
    public void cancel(Minecraft m){if(next!=null)next.cancel(m);}
    public boolean mining(){return next!=null&&next.mining();}
    public boolean tick(Minecraft m){
        if(++tick>4800||Combat.threat(m))throw new IllegalStateException("巡田已暂停");
        if(next!=null){if(next.tick(m)){next.cancel(m);next=null;done++;}return done>=20;}
        if(tick%20!=1)return false;
        if(turn==0&&++cycle>4)return true;
        String id=crops.get(turn);turn=(turn+1)%crops.size();
        if(Workshop.usable(m,FarmWork.seed.get(id))<1)return false;
        var probe=new FarmWork(id,1);
        for(var q:BlockPos.withinManhattan(m.player.blockPosition(),10,2,10))
            if(m.level.isLoaded(q)&&probe.mature(m.level.getBlockState(q))){next=probe;break;}
        return false;
    }
}
