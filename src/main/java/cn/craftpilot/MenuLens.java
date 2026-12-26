package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import com.mojang.blaze3d.platform.InputConstants;
import static cn.craftpilot.SurvivalHands.item;

public final class MenuLens {
    static String brief(ItemStack s){
        if(s.isEmpty())return "空";
        var potion=s.get(DataComponents.POTION_CONTENTS);
        return (potion!=null&&potion.potion().isPresent()?potion.potion().get().unwrapKey().map(k->k.identifier().getPath()).orElse("特殊药水"):item(s))+"×"+s.getCount();
    }
    static List<String> inspect(Minecraft m,AbstractContainerMenu menu){
        var out=new ArrayList<String>();
        if(menu instanceof EnchantmentMenu ench){
            var ids=m.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            for(int i=0;i<3;i++){
                int id=ench.enchantClue[i];
                var enchant=id<0?null:ids.byId(id);
                var name=enchant==null?"未揭示":ids.getKey(enchant).getPath()+" "+ench.levelClue[i];
                out.add((i+1)+"  "+name+" · 需 "+ench.costs[i]+" 级 · 消耗 "+(i+1)+" 青金石与等级");
            }
            out.add("仅显示原版提示，额外附魔未知");
        }else if(menu instanceof MerchantMenu merchant){
            BookMarket.capture(m,merchant);
            int i=0;
            for(var o:merchant.getOffers()){
                var book=o.getResult().get(DataComponents.STORED_ENCHANTMENTS);
                String detail="";
                if(book!=null)for(var key:book.keySet())detail+=" "+key.unwrapKey().map(k->k.identifier().getPath()).orElse("附魔")+" "+book.getLevel(key);
                out.add(++i+"  "+brief(o.getCostA())+(o.getCostB().isEmpty()?"":" + "+brief(o.getCostB()))+
                    " → "+brief(o.getResult())+detail+"  ·  剩 "+(o.getMaxUses()-o.getUses()));
            }
            if(out.isEmpty())out.add("等待村民同步报价");
        }else if(menu instanceof AnvilMenu||menu instanceof GrindstoneMenu||menu instanceof SmithingMenu){
            int result=menu instanceof SmithingMenu?3:2;
            var product=menu.getSlot(result).getItem();
            for(int i=0;i<result;i++)out.add("投入 "+brief(menu.getSlot(i).getItem()));
            out.add("产物 "+brief(product)+(menu instanceof AnvilMenu a?" · 费用 "+a.getCost()+" 级":""));
            if(!product.isEmpty())for(int i=0;i<result;i++){
                var before=menu.getSlot(i).getItem().getEnchantments();
                for(var c:before.keySet())if(before.getLevel(c)>product.getEnchantments().getLevel(c))
                    out.add("可能损失 "+c.unwrapKey().map(k->k.identifier().getPath()).orElse("附魔"));
            }
        }else if(menu instanceof BrewingStandMenu b){
            for(int i=0;i<3;i++)out.add("瓶 "+(i+1)+"  "+brief(menu.getSlot(i).getItem()));
            out.add("材料 "+brief(menu.getSlot(3).getItem())+" · 燃料 "+b.getFuel()+" · 剩 "+b.getBrewingTicks()+" 刻");
        }else if(menu instanceof AbstractFurnaceMenu f){
            out.add("原料 "+brief(menu.getSlot(0).getItem())+" · 燃料 "+brief(menu.getSlot(1).getItem()));
            out.add("产物 "+brief(menu.getSlot(2).getItem())+" · 进度 "+Math.round(f.getBurnProgress()*100)+"%");
        }else if(menu instanceof AbstractCraftingMenu crafting){
            var product=crafting.getResultSlot().getItem();
            if(!product.isEmpty())out.add("当前产物 "+brief(product));
            int buckets=0,bottles=0;
            for(var input:crafting.getInputGridSlots()){
                var stack=input.getItem();var id=item(stack);
                if(id.equals("milk_bucket")||id.equals("water_bucket")||id.equals("lava_bucket"))buckets++;
                if(id.equals("honey_bottle"))bottles++;
                if(id.equals("bucket")||id.equals("glass_bottle"))out.add("待回收 "+brief(stack));
            }
            if(!product.isEmpty()&&(buckets>0||bottles>0))out.add("单次预计返还空桶 "+buckets+"、玻璃瓶 "+bottles+"，取出后再核对");
        }else if(menu instanceof StonecutterMenu c){
            var product=menu.getSlot(1).getItem();
            out.add("切石可选 "+c.getNumberOfVisibleRecipes()+" 项 · 当前产出 "+brief(product));
            if(!product.isEmpty()&&menu.getSlot(0).hasItem())out.add(StoneOrder.compare(item(menu.getSlot(0).getItem()),item(product),product.getCount(),Math.max(1,menu.getSlot(0).getItem().getCount()*product.getCount())));
        }else{
            var stock=new TreeMap<String,Integer>();
            for(var s:menu.slots)if(s.container!=m.player.getInventory()&&s.hasItem())stock.merge(item(s.getItem()),s.getItem().getCount(),Integer::sum);
            stock.forEach((key,v)->out.add(key+" × "+v));
        }
        return out;
    }
    public static void draw(GuiGraphicsExtractor g){
        Minecraft m=Minecraft.getInstance();
        if(m.player==null||m.level==null||!Sense.solo(m)||!InputConstants.isKeyDown(m.getWindow(),342))return;
        var list=inspect(m,m.player.containerMenu);
        if(list.isEmpty())return;
        int w=Math.min(310,g.guiWidth()-12),n=Math.min(list.size(),Math.max(1,(g.guiHeight()-40)/12));
        g.fill(4,4,w+6,25+12*n,0xf00c1921);
        g.text(m.font,"方舟 · 当前界面  "+n+"/"+list.size()+"  · 松开左 Alt 隐藏",9,9,0xff82efca);
        for(int i=0;i<n;i++)g.text(m.font,m.font.plainSubstrByWidth(list.get(i),w-10),9,23+i*12,0xfff6e7c9);
    }
}
