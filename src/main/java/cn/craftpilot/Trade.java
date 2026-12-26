package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import static cn.craftpilot.SurvivalHands.*;

final class Trade implements RunStep {
    int line;final int limit;final String payment;
    int traded,totalSpent;boolean earning;int restock;
    MerchantMenu menu;Villager seller;int age,delay,phase,price,got,paid;
    String product,info="读取报价";ItemStack expected;
    Trade(int line,String payment,int limit){this.line=line;this.payment=payment;this.limit=limit;earning=line<0;}
    public boolean ownsScreen(Minecraft m){return seller!=null&&m.player!=null&&m.player.containerMenu instanceof MerchantMenu a&&(menu==null||a==menu);}
    public void cancel(Minecraft m){if(ownsScreen(m))m.player.closeContainer();}
    public String status(){return info;}
    public boolean tick(Minecraft m){
        if(++age>2600||m.player.isCreative()||Combat.threat(m))throw new IllegalStateException("交易暂停");
        if(delay-->0)return false;
        var p=m.player;
        if(seller==null){
            if(!(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof Villager v)||v.isBaby()||!p.isWithinEntityInteractionRange(v,0)||!p.hasLineOfSight(v))
                throw new IllegalStateException("请对准可交易的成年村民");
            seller=v;m.gameMode.interact(p,v,h,InteractionHand.MAIN_HAND);delay=6;return false;
        }
        if(menu==null){
            if(!ownsScreen(m)){if(age<35)return false;throw new IllegalStateException("未打开村民交易界面");}
            menu=(MerchantMenu)p.containerMenu;
        }
        if(!ownsScreen(m)||!seller.isAlive()||!menu.getCarried().isEmpty())throw new IllegalStateException("交易界面或目标改变");
        if(menu.getOffers().isEmpty()&&age<45)return false;
        if(line==0){
            var list=MenuLens.inspect(m,menu);String role=seller.getVillagerData().profession().unwrapKey().map(k->k.identifier().getPath()).orElse("未知");
            Atlas.mark(m,"村庄",seller.blockPosition(),false);
            Journal.save(Journal.project(Journal.world(m)).resolve("offers.json"),Map.of("profession",role,"offers",list,"time",java.time.Instant.now().toString()));
            info=role+" · "+menu.getOffers().size()+" 项报价，已保存";if(Pilot.job!=null)Pilot.job.event("offers",list);
            return true;
        }
        if(line<0){
            for(int i=0;i<menu.getOffers().size();i++){
                var offer=menu.getOffers().get(i);
                if(item(offer.getCostA()).equals(payment)&&offer.getCostB().isEmpty()&&item(offer.getResult()).equals("emerald")&&offer.getCostA().getCount()<=limit){line=i+1;break;}
            }
            if(line<0)throw new IllegalStateException("没有符合支付限制的绿宝石报价");
        }
        if(line>menu.getOffers().size())throw new IllegalStateException("报价编号不存在");
        var o=menu.getOffers().get(line-1);
        if(phase==2){
            if(Workshop.count(m,product)>=got+expected.getCount()&&Workshop.count(m,payment)==paid-price){
                totalSpent+=price;traded+=expected.getCount();info="已换取 "+product+" × "+traded+" · 已支付 "+totalSpent;
                if(!earning||totalSpent+price>limit||Workshop.usable(m,payment)<price)return true;
                if(menu.getSlot(0).hasItem()){
                    m.gameMode.handleContainerInput(menu.containerId,0,0,ContainerInput.QUICK_MOVE,p);
                }
                phase=0;delay=8;return false;
            }
            if(age>2500)throw new IllegalStateException("交易结果待核对，请勿重复交换");return false;
        }
        var cost=o.getCostA();
        if(earning&&o.isOutOfStock()){
            if(++restock>20)throw new IllegalStateException("缺货，已停止等待 · 已换 "+traded);
            delay=59;info="等待补货 · 已换 "+traded;return false;
        }
        if(earning&&traded>0&&(cost.getCount()!=price||!ItemStack.matches(expected,o.getResult())))throw new IllegalStateException("村民报价发生变化");
        if(o.isOutOfStock()||!o.getCostB().isEmpty()||!item(cost).equals(payment)||cost.getCount()>limit||!cost.getComponentsPatch().isEmpty())
            throw new IllegalStateException("缺货、双材料或价格超过授权");
        if(phase==0){
            expected=o.getResult().copy();price=cost.getCount();product=item(expected);
            if(!product.matches("[a-z0-9_]+")||product.equals(payment)||p.getInventory().getFreeSlot()<0)throw new IllegalStateException("物品不支持或背包已满");
            paid=Workshop.count(m,payment);got=Workshop.count(m,product);
            if(Workshop.usable(m,payment)<price)throw new IllegalStateException("支付物资不足或已保留");
            for(int i=0;i<36;i++){var s=p.getInventory().getItem(i);if(item(s).equals(payment)&&!s.getComponentsPatch().isEmpty())throw new IllegalStateException("支付物品含特殊属性");}
            menu.setSelectionHint(line-1);menu.tryMoveItems(line-1);p.connection.send(new ServerboundSelectTradePacket(line-1));
            phase=1;delay=6;return false;
        }
        if(!ItemStack.matches(expected,menu.getSlot(2).getItem())||cost.getCount()!=price||!ItemStack.matches(expected,o.getResult()))
            throw new IllegalStateException("报价变化或交易结果不符");
        m.gameMode.handleContainerInput(menu.containerId,2,0,ContainerInput.PICKUP,p);
        if(!ItemStack.matches(menu.getCarried(),expected))throw new IllegalStateException("未收到预期物品");
        for(var s:menu.slots)if(s.container==p.getInventory()&&!s.hasItem()&&s.mayPlace(expected)){
            m.gameMode.handleContainerInput(menu.containerId,s.index,0,ContainerInput.PICKUP,p);break;
        }
        if(menu.getSlot(0).hasItem())m.gameMode.handleContainerInput(menu.containerId,0,0,ContainerInput.QUICK_MOVE,p);
        phase=2;delay=8;return false;
    }
}
