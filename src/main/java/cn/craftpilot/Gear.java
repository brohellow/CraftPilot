package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import static cn.craftpilot.SurvivalHands.item;

final class Gear implements RunStep{
    static final Map<String,List<String>> kits=Map.of(
        "mine",List.of("pickaxe","torch","food","water_bucket","cobblestone"),
        "fight",List.of("sword","shield","bow","food","water_bucket"),
        "build",List.of("axe","pickaxe","scaffolding","cobblestone","torch"),
        "expedition",List.of("sword","pickaxe","food","water_bucket","torch","bow","shield","cobblestone"));
    record Swap(int from,int to,ItemStack old,ItemStack taken){}
    static final Deque<Swap> changes=new ArrayDeque<>();
    static String owner="";
    final String preset;int index,wait,total;String message="检查装备";ItemStack fixing;int damage;
    Gear(String preset){this.preset=preset;}
    public String status(){return message;}
    private boolean match(ItemStack s,String id){
        if(s.isEmpty()||!id.equals("mend")&&Vitals.worn(s))return false;
        return switch(id){
            case "pickaxe","axe","sword"->item(s).endsWith("_"+id);
            case "food"->item(s).startsWith("cooked_")||item(s).equals("bread")||item(s).equals("baked_potato");
            case "mend"->s.isDamaged()&&s.getEnchantments().keySet().stream().anyMatch(k->k.is(Enchantments.MENDING));
            default->item(s).equals(id);
        };
    }
    private Slot find(Minecraft m,String id){
        for(var slot:m.player.inventoryMenu.slots)
            if(slot.container==m.player.getInventory()&&slot.getContainerSlot()<36&&match(slot.getItem(),id))return slot;
        return null;
    }
    public boolean tick(Minecraft m){
        var p=m.player;var menu=p.inventoryMenu;
        if(menu!=p.containerMenu||!menu.getCarried().isEmpty()||++total>6000)throw new IllegalStateException("装备管理超时或背包已改变");
        if(wait-->0)return false;
        if(preset.equals("restore")){
            if(!owner.equals(Journal.world(m)))throw new IllegalStateException("本次会话没有可恢复的配置");
            if(changes.isEmpty()){message="已恢复快捷栏";return true;}
            var s=changes.getFirst();
            if(!ItemStack.matches(menu.getSlot(s.from).getItem(),s.old)||!ItemStack.matches(p.getInventory().getItem(s.to),s.taken))
                throw new IllegalStateException("物品或耐久已改变，请手动复核");
            m.gameMode.handleContainerInput(menu.containerId,s.from,s.to,ContainerInput.SWAP,p);changes.removeFirst();wait=4;return false;
        }
        if(preset.equals("mend")){
            if(fixing!=null){
                var now=p.getMainHandItem();
                if(!ItemStack.isSameItem(now,fixing)||now.getDamageValue()>damage)throw new IllegalStateException("手持装备已改变");
                if(now.isDamaged()){message="等待经验修补 · 剩余损伤 "+now.getDamageValue();return false;}
            }
            var slot=find(m,"mend");if(slot==null){message="背包中没有待修补工具";return true;}
            fixing=slot.getItem().copy();damage=fixing.getDamageValue();
            m.gameMode.handleContainerInput(menu.containerId,slot.index,0,ContainerInput.SWAP,p);p.getInventory().setSelectedSlot(0);wait=5;return false;
        }
        var list=kits.get(preset);
        if(index==0){
            var missing=list.stream().filter(s->find(m,s)==null).toList();
            if(!missing.isEmpty())throw new IllegalStateException("配装缺少 "+missing);
            changes.clear();owner=Journal.world(m);
        }
        if(index>=list.size()){message="已核对快捷栏配置";return true;}
        var wanted=list.get(index);var slot=find(m,wanted);if(slot==null)throw new IllegalStateException("装备已移动");
        if(slot.getContainerSlot()!=index){
            changes.addFirst(new Swap(slot.index,index,p.getInventory().getItem(index).copy(),slot.getItem().copy()));
            m.gameMode.handleContainerInput(menu.containerId,slot.index,index,ContainerInput.SWAP,p);wait=4;
        }
        if(!match(p.getInventory().getItem(index),wanted))throw new IllegalStateException("快捷栏配置未生效");
        message="已装备 "+wanted;index++;return false;
    }
}
