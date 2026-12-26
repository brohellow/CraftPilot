package cn.craftpilot;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/** The recipe displayed by the current server, and the result slot after selection, must both agree. */
final class StoneOrder implements RunStep {
    private final String output;private final int amount;
    private String material,message="核对切石配方";
    private int ticks,delay,initial,phase,choice,per,sourceSlot=-1,required,batch,preInput,before;
    private boolean opened;
    private StonecutterMenu menu;
    StoneOrder(String output,int amount){this.output=output;this.amount=amount;}
    public String status(){return message;}
    public boolean ownsScreen(Minecraft m){return opened&&m.player!=null&&m.player.containerMenu instanceof StonecutterMenu c&&(menu==null||c==menu);}
    public void cancel(Minecraft m){if(ownsScreen(m))m.player.closeContainer();opened=false;}
    private record Price(int cost,int yield){}
    private static final Map<String,Optional<Price>> cache=new LinkedHashMap<>();
    private static Optional<Price> price(String src,String target){
        if(!target.matches("[a-z0-9_]{1,48}")||!src.matches("[a-z0-9_]{1,48}"))return Optional.empty();
        String key=src+"/"+target;if(cache.containsKey(key))return cache.get(key);
        Optional<Price> result=Optional.empty();
        try(var in=StoneOrder.class.getResourceAsStream("/data/minecraft/recipe/"+target+".json")){
            if(in!=null){
                var json=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                var out=json.getAsJsonObject("result");var keys=json.getAsJsonObject("key");
                if(out.get("id").getAsString().equals("minecraft:"+target)&&keys.size()==1&&keys.entrySet().iterator().next().getValue().getAsString().equals("minecraft:"+src)){
                    int n=0;for(var row:json.getAsJsonArray("pattern"))n+=row.getAsString().replace(" ","").length();
                    int count=out.has("count")?out.get("count").getAsInt():1;
                    if(n>0&&n<=9&&count>0&&count<=99)result=Optional.of(new Price(n,count));
                }
            }
        }catch(Exception ignored){}
        if(cache.size()>=128)cache.clear();cache.put(key,result);return result;
    }
    static String compare(String src,String target,int per,int n){
        if(per<1||n<1)return "等待选择产物";
        int bill=(n+per-1)/per;var craft=price(src,target);
        if(craft.isEmpty())return "做 "+n+" 件 · 切石需 "+bill+" · 常规配方未知";
        int need=((n+craft.get().yield-1)/craft.get().yield)*craft.get().cost;
        return "做 "+n+" 件 · 切石需 "+bill+" · 工作台需 "+need+" · "+(bill==need?"用料相同":bill<need?"切石省料":"工作台省料");
    }
    private void click(Minecraft m,int i,int button){m.gameMode.handleContainerInput(menu.containerId,i,button,ContainerInput.PICKUP,m.player);}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>1800||p.isCreative()||Combat.threat(m))throw new IllegalStateException("切石暂停，请检查安全和工位");
        if(delay-->0)return false;
        if(!opened){
            if(!(m.hitResult instanceof BlockHitResult hit)||hit.getType()!=HitResult.Type.BLOCK||!m.level.getBlockState(hit.getBlockPos()).is(Blocks.STONECUTTER))
                throw new IllegalStateException("请手持原料对准切石机");
            var raw=p.getMainHandItem();material=item(raw);initial=Workshop.count(m,output);
            if(raw.isEmpty()||!raw.getComponentsPatch().isEmpty()||ProtectedStacks.locked(raw)||material.equals(output)||Workshop.usable(m,material)<1)
                throw new IllegalStateException("主手需普通、未锁定、有余量的切石原料");
            sourceSlot=p.getInventory().getSelectedSlot();use(m,hit);opened=true;delay=6;return false;
        }
        if(menu==null&&!ownsScreen(m)&&ticks<40)return false;
        if(!ownsScreen(m)||!p.containerMenu.getCarried().isEmpty())throw new IllegalStateException("切石界面已变化或鼠标有物品");
        menu=(StonecutterMenu)p.containerMenu;
        var input=menu.getSlot(0);var result=menu.getSlot(1);
        if(phase==0){
            if(Workshop.count(m,output)-initial>=amount){message="切石入包 "+(Workshop.count(m,output)-initial)+" 件";return true;}
            if(input.hasItem()||result.hasItem())throw new IllegalStateException("请先清空切石机");
            Slot source=null;
            for(var s:menu.slots)if(s.container==p.getInventory()&&s.getContainerSlot()==sourceSlot&&item(s.getItem()).equals(material)
                    &&s.getItem().getComponentsPatch().isEmpty()&&!ProtectedStacks.locked(s.getItem()))source=s;
            if(source==null||!input.mayPlace(source.getItem())||Workshop.usable(m,material)<1)throw new IllegalStateException("主手原料不足，进度已保留");
            preInput=Workshop.count(m,material);click(m,source.index,0);click(m,0,1);
            if(!menu.getCarried().isEmpty())click(m,source.index,0);
            if(!menu.getCarried().isEmpty()||input.getItem().getCount()!=1||!item(input.getItem()).equals(material))
                throw new IllegalStateException("切石原料未核实");
            phase=1;delay=4;return false;
        }
        if(phase==1){
            var options=menu.getVisibleRecipes().entries();var context=net.minecraft.world.item.crafting.display.SlotDisplayContext.fromLevel(m.level);
            choice=-1;
            for(int i=0;i<options.size();i++){
                var product=options.get(i).recipe().optionDisplay().resolveForFirstStack(context);
                if(item(product).equals(output)&&product.getComponentsPatch().isEmpty()){choice=i;per=product.getCount();break;}
            }
            if(choice<0||per<1||!menu.clickMenuButton(p,choice))throw new IllegalStateException("当前切石机没有这个产物");
            m.gameMode.handleInventoryButtonClick(menu.containerId,choice);
            message=compare(material,output,per,amount);
            if(batch==0&&Pilot.job!=null)Pilot.job.event("stonecutPlan",message);
            phase=2;delay=4;return false;
        }
        if(phase==2){
            var product=result.getItem();
            if(menu.getSelectedRecipeIndex()!=choice||!item(product).equals(output)||product.getCount()!=per||!product.getComponentsPatch().isEmpty()
                ||!result.mayPickup(p)||input.getItem().getCount()!=1||!item(input.getItem()).equals(material))throw new IllegalStateException("所选切石产物发生改变");
            Slot dest=null;
            for(var s:menu.slots){
                if(s.container!=p.getInventory()||Control.cfg.protectedSlots.contains(s.getContainerSlot())||s.getContainerSlot()==sourceSlot||ProtectedStacks.locked(s.getItem())||!s.mayPlace(product))continue;
                if(s.hasItem()&&(!ItemStack.isSameItemSameComponents(s.getItem(),product)||s.getItem().getCount()+per>s.getMaxStackSize(product)))continue;
                dest=s;if(s.hasItem())break;
            }
            if(dest==null)throw new IllegalStateException("没有足够的未锁定空间存放切石产物");
            before=Workshop.count(m,output);click(m,1,0);click(m,dest.index,0);
            if(!menu.getCarried().isEmpty())throw new IllegalStateException("请检查鼠标上的切石产物");
            phase=3;delay=4;return false;
        }
        if(Workshop.count(m,output)!=before+per||Workshop.count(m,material)!=preInput-1||input.hasItem())throw new IllegalStateException("切石产量或材料变化不符");
        batch++;phase=0;return false;
    }
}
