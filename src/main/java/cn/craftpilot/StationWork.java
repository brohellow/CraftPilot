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
        for(var s:menu.slots)if(s.container==m.player.getInventory()&&(i<0?item(s.getItem()).equals(id)&&!ProtectedStacks.locked(s.getItem())&&s.getItem().getComponentsPatch().isEmpty():s.getContainerSlot()==i))return s;
        throw new IllegalStateException("缺少 "+id);
    }
    private void put(Minecraft m,Slot from,int i){
        var target=menu.getSlot(i);var stack=from.getItem();
        if(stack.isEmpty()||ProtectedStacks.locked(stack)||target.hasItem()||!target.mayPlace(stack)||!from.mayPickup(m.player)||!menu.getCarried().isEmpty()
            ||Workshop.count(m,item(stack))<=Intent.reserve(item(stack)))fail("工位已有物品、材料不符或触及保留量");
        var one=stack.copyWithCount(1);click(m,from.index,0,ContainerInput.PICKUP);click(m,i,1,ContainerInput.PICKUP);
        if(!menu.getCarried().isEmpty())click(m,from.index,0,ContainerInput.PICKUP);
        if(!menu.getCarried().isEmpty()||!ItemStack.matches(one,target.getItem()))fail("未能核实放入的物品");
        sent.add(one);wait=5;
    }
    static int exact(Minecraft m,ItemStack test){
        int n=0;for(int i=0;i<36;i++){var s=m.player.getInventory().getItem(i);if(ItemStack.isSameItemSameComponents(s,test))n+=s.getCount();}return n;
    }
    private int filled;
    private boolean reversed;
    private int chosenCost;
    private static boolean keeps(ItemStack product,ItemStack... inputs){
        if(product.isEmpty())return false;
        var after=product.getOrDefault(DataComponents.STORED_ENCHANTMENTS,product.getEnchantments());
        for(var input:inputs){
            var before=input.getOrDefault(DataComponents.STORED_ENCHANTMENTS,input.getEnchantments());
            for(var c:before.keySet())if(before.getLevel(c)>after.getLevel(c))return false;
            if(input.getCustomName()!=null&&!java.util.Objects.equals(input.getCustomName(),product.getCustomName()))return false;
        }
        return true;
    }
    private record Estimate(int cost,ItemStack result){}
    private static Estimate estimate(Minecraft m,ItemStack base,ItemStack added){
        // This menu has no connection or callbacks. Only copies of the two inputs are present.
        var scratch=new AnvilMenu(-1,m.player.getInventory());
        scratch.getSlot(0).set(base.copy());scratch.getSlot(1).set(added.copy());scratch.createResult();
        var output=scratch.getSlot(2).getItem().copy();
        int cost=scratch.getCost();
        if(cost<1||cost>=40||!keeps(output,base,added))return new Estimate(-1,ItemStack.EMPTY);
        return new Estimate(cost,output);
    }
    private void chooseAnvil(Minecraft m){
        var first=bag(m,0,"第1格").getItem();var second=bag(m,1,"第2格").getItem();
        if(first.getCount()!=1||second.getCount()!=1||ProtectedStacks.locked(first)||ProtectedStacks.locked(second))fail("铁砧需两件未锁定的单件物品");
        var forward=estimate(m,first,second);
        var reverse=estimate(m,second,first);
        boolean same=first.getItem()==second.getItem()&&first.getCustomName()==null&&second.getCustomName()==null;
        reversed=same&&reverse.cost>0&&(forward.cost<0||reverse.cost<forward.cost&&ItemStack.isSameItemSameComponents(forward.result,reverse.result));
        chosenCost=reversed?reverse.cost:forward.cost;
        if(Pilot.job!=null)Pilot.job.event("anvilEstimate",Map.of("forward",forward.cost,"reverse",reverse.cost,"reversed",reversed));
        if(chosenCost<1)fail("无保留名称及附魔的合法合并方案");
        if(chosenCost>budget||chosenCost>m.player.experienceLevel)fail("铁砧预计 "+chosenCost+" 级，超过预算或可用等级");
        message=(reversed?"反向合并":"按原顺序合并")+" · 预计 "+chosenCost+" 级";
    }
    private void checkBottles(BrewingStandMenu stand,String expected,int first){
        for(int i=0;i<3;i++){
            var bottle=stand.getSlot(i).getItem();
            if(i>=first&&i<budget){
                if(bottle.getCount()!=1||!SupplyActions.effect(bottle).equals(expected))fail("第 "+(i+1)+" 瓶状态不符，留在酿造台供检查");
            }else if(!bottle.isEmpty())fail("酿造台瓶位被外部改动");
        }
    }
    boolean brewing(Minecraft m,BrewingStandMenu stand){
        if(budget<1||budget>3)fail("每批仅可酿造一至三瓶");
        if(stage==0){
            if(filled==0){
                for(int i=0;i<5;i++)if(stand.getSlot(i).hasItem())fail("请先清空酿造台");
                for(int i=0;i<budget;i++){
                    var water=bag(m,i,"水瓶").getItem();
                    if(!SupplyActions.effect(water).equals("water")||water.getCustomName()!=null||ProtectedStacks.locked(water))
                        fail("快捷栏前 "+budget+" 格需放普通未锁定水瓶");
                }
                int fuel=(stand.getFuel()>=2?0:1)+(op.equals("strength")?1:0);
                if(Workshop.usable(m,"nether_wart")<1||Workshop.usable(m,recipes.get(op))<1||Workshop.usable(m,"blaze_powder")<fuel
                    ||Workshop.count(m,"potion")-budget<Intent.reserve("potion"))fail("缺地狱疣、烈焰粉或药材，或水瓶已保留");
            }
            if(filled<budget){
                var water=bag(m,filled,"水瓶");
                if(!SupplyActions.effect(water.getItem()).equals("water"))fail("待放水瓶有变");
                put(m,water,filled);filled++;message="放入水瓶 "+filled+"/"+budget;return false;
            }
            checkBottles(stand,"water",0);stage=1;
        }
        if(stage==1){
            if(stand.getFuel()<2&&!stand.getSlot(4).hasItem())put(m,bag(m,-1,"blaze_powder"),4);
            stage=2;return false;
        }
        if(stage==2){
            if(stand.getFuel()<1)return false;
            checkBottles(stand,"water",0);put(m,bag(m,-1,"nether_wart"),3);stage=3;message="酿造粗制药水 ×"+budget;return false;
        }
        if(stand.getBrewingTicks()>0||stand.getSlot(3).hasItem())return false;
        if(stage==3){
            checkBottles(stand,"awkward",0);
            put(m,bag(m,-1,recipes.get(op)),3);stage=4;message="酿造 "+op+" ×"+budget;return false;
        }
        if(stage==4){
            checkBottles(stand,op,brewed);
            if(brewed==budget){message="已逐瓶核对 "+op+" ×"+brewed;return true;}
            var bottle=stand.getSlot(brewed).getItem();
            result=bottle.copy();before=exact(m,result);
            int target=-1;
            for(var s:menu.slots)if(s.container==m.player.getInventory()&&s.getContainerSlot()==brewed&&s.getItem().isEmpty()
                &&s.mayPlace(result)&&!Control.cfg.protectedSlots.contains(brewed)){target=s.index;break;}
            if(target<0)fail("原水瓶槽位已被占用或锁定，成品留在酿造台");
            click(m,brewed,0,ContainerInput.PICKUP);click(m,target,0,ContainerInput.PICKUP);
            if(!menu.getCarried().isEmpty()){click(m,brewed,0,ContainerInput.PICKUP);fail("药水未转移，请核对工位");}
            stage=5;wait=6;return false;
        }
        if(exact(m,result)!=before+1||stand.getSlot(brewed).hasItem()||!ItemStack.matches(m.player.getInventory().getItem(brewed),result))
            fail("药水入包变化异常，剩余瓶子已保留");
        brewed++;stage=4;message="已回收 "+brewed+"/"+budget+" 瓶";
        if(Pilot.job!=null)Pilot.job.event("brewed",Map.of("potion",op,"received",brewed,"batch",budget));return false;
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
            if(stage==0&&op.equals("anvil"))chooseAnvil(m);
            var from=bag(m,reversed?1-stage:stage,"指定快捷栏");
            if(from.getItem().isEmpty()||from.getItem().getCount()!=1)fail("每个指定快捷栏格只能放一件材料");
            if(op.equals("grind")&&!from.getItem().isEnchanted())fail("第 1 格没有可移除的附魔");
            if(op.equals("smith")&&stage==0&&!item(from.getItem()).equals("netherite_upgrade_smithing_template"))fail("仅可使用指定的下界合金升级模板");
            put(m,from,stage++);return false;
        }
        int out=op.equals("smith")?3:2;
        if(result==null){
            var product=menu.getSlot(out).getItem();if(product.isEmpty()){if(ticks>85)fail("没有可用产物");return false;}
            if(menu instanceof AnvilMenu a&&(a.getCost()!=chosenCost||!keeps(product,sent.toArray(ItemStack[]::new))||a.getCost()>budget||a.getCost()>m.player.experienceLevel||a.getCost()<=0))fail("铁砧费用超出预算或等级不足");
            if(!op.equals("grind"))for(var input:sent){
                var ench=input.getOrDefault(DataComponents.STORED_ENCHANTMENTS,input.getEnchantments());
                for(var c:ench.keySet())if(ench.getLevel(c)>product.getOrDefault(DataComponents.STORED_ENCHANTMENTS,product.getEnchantments()).getLevel(c))fail("将损失已有附魔，未取出结果");
            }
            if(!menu.getSlot(out).mayPickup(m.player))fail("不允许取出产物");
            result=product.copy();before=exact(m,result);
            click(m,out,0,ContainerInput.QUICK_MOVE);wait=8;return false;
        }
        if(exact(m,result)<before+result.getCount())fail("未核实成品，请检查背包");
        message="已核对产物 "+MenuLens.brief(result);return true;
    }
}
