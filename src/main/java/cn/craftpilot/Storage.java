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
    private AbstractContainerMenu menu;
    private net.minecraft.core.BlockPos bound;
    Storage at(net.minecraft.core.BlockPos point){bound=point;return this;}
    private int ticks,delay,moved,bagStart,boxStart;
    private boolean opened;
    private net.minecraft.core.BlockPos pos;
    record Snapshot(Journey.Point pos,String id,boolean deposit,int amount,int startBag,int startBox){}
    private Snapshot saved;
    Storage restore(Snapshot s){saved=s;return this;}
    Snapshot snapshot(){return menu==null?saved:new Snapshot(new Journey.Point(pos),id,deposit,amount,bagStart,boxStart);}
    void index(Minecraft m){
        var atlas=Atlas.load(m);var key="箱"+pos.getX()+"_"+pos.getY()+"_"+pos.getZ();
        var stock=new java.util.TreeMap<String,Integer>();
        for(var slot:menu.slots)if(slot.container!=m.player.getInventory()&&!slot.getItem().isEmpty())
            stock.merge(item(slot.getItem()),slot.getItem().getCount(),Integer::sum);
        atlas.stock.put(key,stock);Atlas.mark(m,key,pos,true);
    }
    Storage(String id,int n,boolean deposit){this.id=id;amount=n;this.deposit=deposit;}
    public String status(){return (deposit?"存入 ":"取出 ")+id+" "+moved+"/"+amount;}
    public boolean ownsScreen(Minecraft m){
        return opened&&m.player!=null&&m.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> s
            &&(s.getMenu() instanceof ChestMenu||s.getMenu() instanceof ShulkerBoxMenu)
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
            var hit=bound!=null?trace(m,bound,false):m.hitResult instanceof BlockHitResult b?b:null;
            if(m.player.isCreative()||hit==null||hit.getType()!=HitResult.Type.BLOCK)
                throw new IllegalStateException("请在生存模式对准箱子或木桶");
            pos=hit.getBlockPos().immutable();
            if(saved!=null&&(!saved.pos.pos().equals(pos)||!saved.id.equals(id)||saved.deposit!=deposit||saved.amount!=amount))
                throw new IllegalStateException("请对准上次的同一容器");
            if(Atlas.forbidden(pos))throw new IllegalStateException("容器在禁区内");
            var state=m.level.getBlockState(pos);
            if(!state.is(Blocks.CHEST)&&!state.is(Blocks.BARREL)&&!state.is(Blocks.ENDER_CHEST)&&!(state.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock))throw new IllegalStateException("请先对准普通箱子或木桶");
            use(m,hit);opened=true;delay=6;return false;
        }
        if(delay-->0)return false;
        if(!ownsScreen(m)){
            if(menu==null&&ticks<42)return false;
            throw new IllegalStateException("容器未打开或已改变");
        }
        if(menu==null){
            menu=m.player.containerMenu;
            bagStart=quantity(m,true);boxStart=quantity(m,false);
            if(saved!=null){
                int diff=bagStart-saved.startBag;
                moved=deposit?-diff:diff;
                if(moved<0||moved>amount||boxStart-saved.startBox!=-diff)throw new IllegalStateException("容器和背包变化不一致，需人工核对");
                bagStart=saved.startBag;boxStart=saved.startBox;
            }
            index(m);
            Logistics.beforeTransfer(m,this);
            if(Pilot.job!=null)Pilot.job.checkpoint("已记录容器与背包起始数量");
            if(deposit&&(bagStart-amount<Intent.reserve(id)||Workshop.usable(m,id)<amount-moved))throw new IllegalStateException("已触及物品保留量");
            if((deposit?bagStart:boxStart)<amount)throw new IllegalStateException("可转移物品不足");
        }
        if(!menu.getCarried().isEmpty())throw new IllegalStateException("请先放下鼠标物品");
        int delta=deposit?-moved:moved;
        if(quantity(m,true)!=bagStart+delta||quantity(m,false)!=boxStart-delta)
            throw new IllegalStateException("容器或背包数量发生变化，已停止");
        if(moved==amount){index(m);cancel(m);return true;}
        Slot from=null,to=null;
        for(var slot:menu.slots){
            var stack=slot.getItem();
            if((slot.container==m.player.getInventory())==deposit&&slot.mayPickup(m.player)&&item(stack).equals(id)
               &&stack.getComponentsPatch().isEmpty()&&!ProtectedStacks.locked(stack)){from=slot;break;}
        }
        if(from==null)throw new IllegalStateException("缺少可转移的普通物品");
        var stack=from.getItem();
        for(var slot:menu.slots){
            if((slot.container==m.player.getInventory())==deposit||!slot.mayPlace(stack))continue;
            if(ProtectedStacks.locked(slot.getItem())||slot.container==m.player.getInventory()&&Control.cfg.protectedSlots.contains(slot.getContainerSlot()))continue;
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
