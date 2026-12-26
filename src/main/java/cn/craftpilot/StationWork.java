package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraft.core.component.DataComponents;
import java.util.*;
import static cn.craftpilot.SurvivalHands.*;

final class StationWork implements RunStep {
    static final Map<String,String> recipes=Map.of("strength","blaze_powder","fire_resistance","magma_cream","water_breathing","pufferfish","swiftness","sugar","healing","glistering_melon_slice","night_vision","golden_carrot");
    final String op;final int budget;
    AbstractContainerMenu menu;int stage,ticks,wait,slotCount,brewed,before;boolean opened;
    ItemStack result;final List<ItemStack> sent=new ArrayList<>();
    String message="检查工位与材料";
    StationWork(String op,int budget){this.op=op;this.budget=budget;}
    public String status(){return message;}
    private boolean brew(){return recipes.containsKey(op);}
    boolean accepts(AbstractContainerMenu a){return switch(op){
        case "anvil"->a instanceof AnvilMenu;case "grind"->a instanceof GrindstoneMenu;case "smith"->a instanceof SmithingMenu;default->a instanceof BrewingStandMenu;};}
    public boolean ownsScreen(Minecraft m){return opened&&m.player!=null&&accepts(m.player.containerMenu)&&(menu==null||menu==m.player.containerMenu);}
    public void cancel(Minecraft m){if(ownsScreen(m))m.player.closeContainer();opened=false;}
    private void fail(String text){throw new IllegalStateException(text);}
    private void click(Minecraft m,int i,int button,ContainerInput op){m.gameMode.handleContainerInput(menu.containerId,i,button,op,m.player);}
    private Slot bag(Minecraft m,int i,String id){
        for(var s:menu.slots)if(s.container==m.player.getInventory()&&(i<0?item(s.getItem()).equals(id)&&s.getItem().getComponentsPatch().isEmpty():s.getContainerSlot()==i))return s;
        throw new IllegalStateException("缺少 "+id);
    }
    private void put(Minecraft m,Slot from,int i){
        var target=menu.getSlot(i);var stack=from.getItem();
        if(stack.isEmpty()||target.hasItem()||!target.mayPlace(stack)||!from.mayPickup(m.player)||!menu.getCarried().isEmpty()
            ||Workshop.count(m,item(stack))<=Intent.reserve(item(stack)))fail("工位已有物品、材料不符或触及保留量");
        var one=stack.copyWithCount(1);click(m,from.index,0,ContainerInput.PICKUP);click(m,i,1,ContainerInput.PICKUP);
        if(!menu.getCarried().isEmpty())click(m,from.index,0,ContainerInput.PICKUP);
        if(!menu.getCarried().isEmpty()||!ItemStack.matches(one,target.getItem()))fail("未能核实放入的物品");
        sent.add(one);wait=5;
    }
    static int exact(Minecraft m,ItemStack test){
        int n=0;for(int i=0;i<36;i++){var s=m.player.getInventory().getItem(i);if(ItemStack.isSameItemSameComponents(s,test))n+=s.getCount();}return n;
    }
    boolean brewing(Minecraft m,BrewingStandMenu stand){
        var bottle=stand.getSlot(0).getItem();
        if(stage==0){
            for(int i=0;i<5;i++)if(stand.getSlot(i).hasItem())fail("请先清空酿造台");
            var water=bag(m,0,"水瓶");
            if(!MenuLens.brief(water.getItem()).equals("water×1")||!item(water.getItem()).equals("potion"))fail("快捷栏第 1 格需为普通水瓶");
            if(Workshop.usable(m,"nether_wart")<1||Workshop.usable(m,recipes.get(op))<1||Workshop.usable(m,"blaze_powder")<(op.equals("strength")?2:1))fail("需地狱疣、烈焰粉及对应药材");
            put(m,water,0);stage++;return false;
        }
        if(stage==1){if(stand.getFuel()==0)put(m,bag(m,-1,"blaze_powder"),4);stage++;return false;}
        if(stage==2){put(m,bag(m,-1,"nether_wart"),3);stage++;message="酿造粗制药水";return false;}
        if(stand.getBrewingTicks()>0||stand.getSlot(3).hasItem())return false;
        if(stage==3){
            if(!MenuLens.brief(bottle).equals("awkward×1"))fail("第一阶段药水不符，已保留在酿造台");
            put(m,bag(m,-1,recipes.get(op)),3);stage++;message="酿造 "+op;return false;
        }
        if(stage==4){
            if(!MenuLens.brief(bottle).equals(op+"×1"))fail("药水效果不符，已停止");
            result=bottle.copy();before=exact(m,result);click(m,0,0,ContainerInput.QUICK_MOVE);stage++;wait=6;return false;
        }
        if(exact(m,result)<=before)fail("药水未入包");message="已核对 "+op;return true;
    }
    public boolean tick(Minecraft m){
        if(++ticks>(brew()?1250:140)||m.player.isCreative()||Combat.threat(m))fail("工位操作超时或环境不安全");
        if(wait-->0)return false;
        if(!opened){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请对准对应工位");
            var s=m.level.getBlockState(h.getBlockPos());
            boolean correct=switch(op){
                case "anvil"->s.is(Blocks.ANVIL)||s.is(Blocks.CHIPPED_ANVIL)||s.is(Blocks.DAMAGED_ANVIL);
                case "smith"->s.is(Blocks.SMITHING_TABLE);case "grind"->s.is(Blocks.GRINDSTONE);default->s.is(Blocks.BREWING_STAND);};
            if(!correct||m.player.getInventory().getFreeSlot()<0)fail("需要空背包格并对准正确工位");
            use(m,h);opened=true;wait=7;return false;
        }
        if(menu==null&&!ownsScreen(m)){if(ticks>50)fail("未打开工位");return false;}
        if(!ownsScreen(m)||!m.player.containerMenu.getCarried().isEmpty())fail("工位已改变或鼠标有物品");
        menu=m.player.containerMenu;
        if(menu instanceof BrewingStandMenu b)return brewing(m,b);
        int slots=op.equals("smith")?3:op.equals("anvil")?2:1;
        if(stage<slots){
            var from=bag(m,stage,"指定快捷栏");
            if(from.getItem().isEmpty()||from.getItem().getCount()!=1)fail("每个指定快捷栏格只能放一件材料");
            if(op.equals("grind")&&!from.getItem().isEnchanted())fail("第 1 格没有可移除的附魔");
            if(op.equals("smith")&&stage==0&&!item(from.getItem()).equals("netherite_upgrade_smithing_template"))fail("仅可使用指定的下界合金升级模板");
            put(m,from,stage++);return false;
        }
        int out=op.equals("smith")?3:2;
        if(result==null){
            var product=menu.getSlot(out).getItem();if(product.isEmpty()){if(ticks>85)fail("没有可用产物");return false;}
            if(menu instanceof AnvilMenu a&&(a.getCost()>budget||a.getCost()>m.player.experienceLevel||a.getCost()<=0))fail("铁砧费用超出预算或等级不足");
            if(!op.equals("grind"))for(var input:sent){
                var ench=input.getOrDefault(DataComponents.STORED_ENCHANTMENTS,input.getEnchantments());
                for(var c:ench.keySet())if(ench.getLevel(c)>product.getEnchantments().getLevel(c))fail("将损失已有附魔，未取出结果");
            }
            if(!menu.getSlot(out).mayPickup(m.player))fail("不允许取出产物");
            result=product.copy();before=exact(m,result);
            click(m,out,0,ContainerInput.QUICK_MOVE);wait=8;return false;
        }
        if(exact(m,result)<before+result.getCount())fail("未核实成品，请检查背包");
        message="已核对产物 "+MenuLens.brief(result);return true;
    }
}
