package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.*;
import static cn.craftpilot.SurvivalHands.item;

final class Logistics implements RunStep {
    final Directive order;
    RunStep step;int moved,load,stage,age,wait;String selected,box;
    final Set<String> seen=new HashSet<>();
    BlockPos destination;
    Logistics(Directive order){this.order=order;}
    public boolean ownsScreen(Minecraft m){return step!=null&&step.ownsScreen(m);}
    public void cancel(Minecraft m){if(step!=null)step.cancel(m);}
    public String status(){return (order.op().equals("haul")?"搬运 "+moved+"/"+order.n():"分类入库 "+moved)+" · "+(step==null?"核对物资":step.status());}
    private static String category(String id){
        if(id.matches(".*(ore|ingot|diamond|coal|emerald|redstone|lapis_lazuli|quartz|nugget|raw_iron|raw_copper|raw_gold)$"))return "矿物箱";
        if(id.matches(".*(beef|bread|porkchop|mutton|chicken|potato|apple|carrot|melon_slice|cod|salmon|berries|rabbit)$"))return "食物箱";
        return "杂物箱";
    }
    boolean choose(Minecraft m){
        for(int i=9;i<36;i++){
            var s=m.player.getInventory().getItem(i);String id=item(s);String key=category(id);
            if(s.isEmpty()||s.isDamageableItem()||!s.getComponentsPatch().isEmpty()||!id.matches("[a-z0-9_]+")||seen.contains(id)
                ||!Atlas.load(m).places.containsKey(key)||id.contains("shulker_box")||id.contains("bundle"))continue;
            int available=Workshop.usable(m,id);if(available<=0)continue;
            selected=id;load=Math.min(64,available);box=key;seen.add(id);return true;
        }
        return false;
    }
    void checkpoint(Minecraft m){
        Journal.save(Journal.project(Journal.world(m)).resolve("logistics.json"),Map.of("order",order,"stage",stage,"delivered",moved,"inBatch",load,"item",selected,"box",box));
    }
    public boolean tick(Minecraft m){
        if(++age>24000||Combat.threat(m))throw new IllegalStateException("搬运已暂停");
        if(wait-->0)return false;
        boolean hauling=order.op().equals("haul");
        if(step!=null){
            if(!step.tick(m))return false;
            step.cancel(m);step=null;wait=6;stage++;
            if(stage==4){moved+=load;stage=0;}
            checkpoint(m);return false;
        }
        if(stage==0){
            if(hauling){
                if(moved>=order.n())return true;
                selected=order.item();load=Math.min(16,order.n()-moved);box="出货箱";
                if(m.player.getInventory().getFreeSlot()<1)throw new IllegalStateException("需要一个空背包格");
                if(Atlas.at(m,"出货箱").equals(Atlas.at(m,"收货箱")))throw new IllegalStateException("两个箱子必须不同");
            }else{
                if(!choose(m)){if(moved<1)throw new IllegalStateException("请先登记分类箱并检查主背包");return true;}
                stage=2;
            }
        }
        if(stage==2&&hauling)box="收货箱";
        var q=Atlas.at(m,box);
        if(stage%2==0){
            destination=q;step=new Atlas.Travel(q,2);
        }else{
            if(!q.equals(destination))throw new IllegalStateException("已登记的箱子发生变化");
            step=new Storage(selected,load,stage==3).at(q);
        }
        checkpoint(m);return false;
    }
}
