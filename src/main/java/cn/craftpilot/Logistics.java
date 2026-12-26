package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.*;
import java.nio.file.*;
import static cn.craftpilot.SurvivalHands.item;

/** A batch is committed only after Storage confirms both inventories. Never infer success from a closed menu. */
final class Logistics implements RunStep {
    final Directive order;
    RunStep step;int moved,load,stage,age,wait,capacity;String selected,box;
    final Set<String> seen=new HashSet<>();
    BlockPos destination,source,sink;
    Storage.Snapshot saved;
    private static Logistics current;
    private record Progress(int schema,Directive order,Journey.Point source,Journey.Point sink,int stage,int delivered,
                            int remaining,int inBatch,int capacity,int bag,Storage.Snapshot transfer){}
    private Path file;
    Logistics(Directive order){this.order=order;}
    public boolean ownsScreen(Minecraft m){return step!=null&&step.ownsScreen(m);}
    public void cancel(Minecraft m){if(step!=null)step.cancel(m);}
    public String status(){return (order.op().equals("haul")?"搬运 "+moved+"/"+order.n()+" · 本趟 "+load:"分类入库 "+moved)+" · "+(step==null?"核对物资":step.status());}
    private static String category(String id){
        if(id.matches(".*(ore|ingot|diamond|coal|emerald|redstone|lapis_lazuli|quartz|nugget|raw_iron|raw_copper|raw_gold)$"))return "矿物箱";
        if(id.matches(".*(beef|bread|porkchop|mutton|chicken|potato|apple|carrot|melon_slice|cod|salmon|berries|rabbit)$"))return "食物箱";
        return "杂物箱";
    }
    boolean choose(Minecraft m){
        for(int i=9;i<36;i++){
            var s=m.player.getInventory().getItem(i);String id=item(s);String key=category(id);
            if(s.isEmpty()||s.isDamageableItem()||!s.getComponentsPatch().isEmpty()||!id.matches("[a-z0-9_]+")||seen.contains(id)
                ||!Atlas.load(m).places.containsKey(key)||id.contains("shulker_box")||id.contains("bundle")||ProtectedStacks.locked(s))continue;
            int available=Workshop.usable(m,id);if(available<=0)continue;
            selected=id;load=Math.min(64,available);box=key;seen.add(id);return true;
        }
        return false;
    }
    static void beforeTransfer(Minecraft m,Storage storage){
        if(current!=null&&current.step==storage&&current.order.op().equals("haul")){
            var snapshot=storage.snapshot();
            if(snapshot==null)throw new IllegalStateException("无法记录搬运基线");
            current.saved=snapshot;current.checkpoint(m);Journal.flush();
            if(Journal.unhealthy())throw new IllegalStateException("搬运记录未落盘，已暂停转移");
        }
    }
    private void checkpoint(Minecraft m){
        if(!order.op().equals("haul"))return;
        var progress=new Progress(1,order,new Journey.Point(source),new Journey.Point(sink),stage,moved,order.n()-moved,load,capacity,Workshop.count(m,order.item()),saved);
        Journal.save(file,progress);
    }
    private void init(Minecraft m){
        source=Atlas.at(m,"出货箱");sink=Atlas.at(m,"收货箱");
        if(source.equals(sink))throw new IllegalStateException("两个箱子必须不同");
        file=Journal.project(Journal.world(m)).resolve("logistics.json");
        selected=order.item();box="出货箱";
        if(Pilot.job==null||!Pilot.job.restoreHaul){checkpoint(m);return;}
        Pilot.job.restoreHaul=false;Journal.flush();
        try{
            if(!Files.isRegularFile(file)||Files.size(file)>32000)throw new java.io.IOException();
            var a=Journal.JSON.fromJson(Files.readString(file),Progress.class);
            if(a==null||a.schema!=1||!order.equals(a.order)||!source.equals(a.source.pos())||!sink.equals(a.sink.pos())||a.stage<0||a.stage>3
                ||a.delivered<0||a.delivered>order.n()||a.remaining!=order.n()-a.delivered||a.inBatch<0||a.inBatch>64||a.stage>0&&(a.inBatch==0||a.inBatch>a.remaining)
                ||a.transfer!=null&&(a.stage%2!=1||!a.transfer.id().equals(selected)||a.transfer.amount()!=a.inBatch||a.transfer.deposit()!=(a.stage==3)))
                throw new java.io.IOException();
            moved=a.delivered;capacity=a.capacity;load=a.inBatch;stage=a.stage;saved=a.transfer;
            if(stage>0&&saved==null&&Workshop.count(m,selected)!=a.bag)throw new IllegalStateException("搬运中的背包数已改变，先核对箱子和背包");
            if(stage>=2)box="收货箱";
            // Re-approach before reopening the old container, without withdrawing a second batch.
            if(stage%2==1)stage--;
            destination=stage==0?source:sink;
            if(saved!=null&&!saved.pos().pos().equals(destination))throw new java.io.IOException();
        }catch(IllegalStateException ex){throw ex;}
        catch(Exception ex){throw new IllegalStateException("原搬运记录、物品或箱址不匹配，请先核对本批物资");}
    }
    private int capacity(Minecraft m){
        int free=0;var inv=m.player.getInventory();
        var type=net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(selected));
        if(type==null||type==net.minecraft.world.item.Items.AIR)throw new IllegalStateException("找不到搬运物品");
        var prototype=type.getDefaultInstance();
        if(ProtectedStacks.locked(prototype))return 0;
        for(int i=0;i<36;i++){
            if(Control.cfg.protectedSlots.contains(i))continue;
            var s=inv.getItem(i);
            if(s.isEmpty())free+=prototype.getMaxStackSize();
            else if(item(s).equals(selected)&&s.getComponentsPatch().isEmpty()&&!ProtectedStacks.locked(s))free+=Math.max(0,s.getMaxStackSize()-s.getCount());
        }
        return free;
    }
    public boolean tick(Minecraft m){
        if(++age>24000||Combat.threat(m))throw new IllegalStateException("搬运已暂停");
        if(wait-->0)return false;
        boolean hauling=order.op().equals("haul");
        if(hauling&&file==null)init(m);
        if(step!=null){
            boolean done;
            try{current=this;done=step.tick(m);}finally{current=null;}
            if(!done)return false;
            step.cancel(m);step=null;wait=6;stage++;
            if(stage%2==0)saved=null;
            if(stage==4){
                moved+=load;
                if(hauling&&Pilot.job!=null)Pilot.job.event("haulBatch",Map.of("item",selected,"batch",load,"delivered",moved,"remaining",order.n()-moved,"capacity",capacity));
                stage=0;load=0;
            }
            checkpoint(m);return false;
        }
        if(stage==0){
            if(hauling){
                if(moved>=order.n())return true;
                if(saved==null){
                    capacity=capacity(m);load=Math.min(Math.min(64,capacity),order.n()-moved);
                    if(load<=0)throw new IllegalStateException("无可用背包容量，保留格不会用于搬运");
                }
                box="出货箱";
            }else{
                if(!choose(m)){if(moved<1)throw new IllegalStateException("请先登记分类箱并检查主背包");return true;}
                stage=2;
            }
        }
        if(stage==2&&hauling)box="收货箱";
        var q=Atlas.at(m,box);
        if(hauling&&!q.equals(stage<2?source:sink))throw new IllegalStateException("搬运途中箱址已改变");
        if(stage%2==0){destination=q;step=new Atlas.Travel(q,2);}
        else{
            if(!q.equals(destination))throw new IllegalStateException("已登记的箱子发生变化");
            step=new Storage(selected,load,stage==3).at(q).restore(saved);
        }
        if(saved==null||stage%2==1)checkpoint(m);return false;
    }
}
