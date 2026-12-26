package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import static cn.craftpilot.SurvivalHands.item;

final class BagOrder implements RunStep {
    private int i=9,delay;
    private List<ItemStack> baseline;
    public String status(){return "整理主背包 "+(i-9)+"/27";}
    static List<ItemStack> snapshot(Minecraft m){
        var all=new ArrayList<ItemStack>();
        for(int i=9;i<36;i++)all.add(m.player.getInventory().getItem(i).copy());
        return all;
    }
    private void click(Minecraft m,int i){
        var menu=m.player.inventoryMenu;
        if(menu.getSlot(i).container!=m.player.getInventory()||menu.getSlot(i).getContainerSlot()!=i)
            throw new IllegalStateException("背包布局不匹配");
        m.gameMode.handleContainerInput(menu.containerId,i,0,ContainerInput.PICKUP,m.player);
    }
    static String key(ItemStack s){return s.isEmpty()?"~":item(s);}
    public boolean tick(Minecraft m){
        if(delay-->0)return false;
        var menu=m.player.inventoryMenu;
        if(menu!=m.player.containerMenu||!menu.getCarried().isEmpty()||m.player.isCreative())throw new IllegalStateException("请在生存模式清空鼠标并关闭界面");
        if(baseline==null)baseline=snapshot(m);
        var now=snapshot(m);
        for(var s:baseline){
            int index=-1;for(int j=0;j<now.size();j++)if(ItemStack.matches(s,now.get(j))){index=j;break;}
            if(index<0)throw new IllegalStateException("背包数量或属性发生变化，已暂停");
            now.remove(index);
        }
        if(i==36)return true;
        var inv=m.player.getInventory();int best=i;
        if(ProtectedStacks.held(inv.getItem(i))){i++;return false;}
        for(int j=i+1;j<36;j++)if(!ProtectedStacks.held(inv.getItem(j))&&key(inv.getItem(j)).compareTo(key(inv.getItem(best)))<0)best=j;
        if(best!=i){
            click(m,best);click(m,i);if(!menu.getCarried().isEmpty())click(m,best);delay=4;
        }
        i++;return false;
    }
}
