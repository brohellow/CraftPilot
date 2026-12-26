package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/** Transfer only plain stacks in the chest or barrel under the crosshair. Never shift-click a whole inventory. */
final class Storage implements RunStep {
    private final String id;
    private final int amount;
    private final boolean deposit;
    private ChestMenu menu;
    private int ticks,delay,moved,bagStart,boxStart;
    private boolean opened;
    Storage(String id,int n,boolean deposit){this.id=id;amount=n;this.deposit=deposit;}
    public String status(){return (deposit?"存入 ":"取出 ")+id+" "+moved+"/"+amount;}
    public boolean ownsScreen(Minecraft m){
        return opened&&m.player!=null&&m.gui.screen() instanceof ContainerScreen s
            &&m.player.containerMenu==s.getMenu()&&(menu==null||s.getMenu()==menu);
    }
    public void cancel(Minecraft m){if(ownsScreen(m))m.player.closeContainer();opened=false;}
    private int quantity(Minecraft m,boolean bag){
        int sum=0;
        for(var slot:menu.slots)if((slot.container==m.player.getInventory())==bag&&item(slot.getItem()).equals(id))sum+=slot.getItem().getCount();
        return sum;
    }
    private void click(Minecraft m,Slot s,int button){
        m.gameMode.handleContainerInput(menu.containerId,s.index,button,ContainerInput.PICKUP,m.player);
    }
    public boolean tick(Minecraft m){
        if(++ticks>600)throw new IllegalStateException("容器操作超时");
        if(!opened){
            if(m.player.isCreative()||!(m.hitResult instanceof BlockHitResult hit)||hit.getType()!=HitResult.Type.BLOCK)
                throw new IllegalStateException("请在生存模式对准箱子或木桶");
            var state=m.level.getBlockState(hit.getBlockPos());
            if(!state.is(Blocks.CHEST)&&!state.is(Blocks.BARREL))throw new IllegalStateException("请先对准普通箱子或木桶");
            use(m,hit);opened=true;delay=6;return false;
        }
        if(delay-->0)return false;
        if(!ownsScreen(m)){
            if(menu==null&&ticks<42)return false;
            throw new IllegalStateException("容器未打开或已改变");
        }
        if(menu==null){
            menu=(ChestMenu)m.player.containerMenu;
            bagStart=quantity(m,true);boxStart=quantity(m,false);
            if((deposit?bagStart:boxStart)<amount)throw new IllegalStateException("可转移物品不足");
        }
        if(!menu.getCarried().isEmpty())throw new IllegalStateException("请先放下鼠标物品");
        int delta=deposit?-moved:moved;
        if(quantity(m,true)!=bagStart+delta||quantity(m,false)!=boxStart-delta)
            throw new IllegalStateException("容器或背包数量发生变化，已停止");
        if(moved==amount){cancel(m);return true;}
        Slot from=null,to=null;
        for(var slot:menu.slots){
            var stack=slot.getItem();
            if((slot.container==m.player.getInventory())==deposit&&slot.mayPickup(m.player)&&item(stack).equals(id)
               &&stack.getComponentsPatch().isEmpty()){from=slot;break;}
        }
        if(from==null)throw new IllegalStateException("缺少可转移的普通物品");
        var stack=from.getItem();
        for(var slot:menu.slots){
            if((slot.container==m.player.getInventory())==deposit||!slot.mayPlace(stack))continue;
            if(slot.getItem().isEmpty()||ItemStack.isSameItemSameComponents(slot.getItem(),stack)
                    &&slot.getItem().getCount()<slot.getMaxStackSize(stack)){to=slot;break;}
        }
        if(to==null)throw new IllegalStateException("容器空间不足");
        int n=Math.min(8,Math.min(amount-moved,Math.min(stack.getCount(),to.getMaxStackSize(stack)-to.getItem().getCount())));
        click(m,from,0);
        for(int i=0;i<n;i++)click(m,to,1);
        if(!menu.getCarried().isEmpty())click(m,from,0);
        moved+=n;delay=5;return false;
    }
}
