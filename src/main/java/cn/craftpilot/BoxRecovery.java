package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.*;

final class BoxRecovery implements RunStep {
    private BlockPos pos;
    private String id;
    private int age,phase,count,wait;
    private boolean digging;
    private ItemContainerContents saved;
    private DropPickup pickup;
    private Object original;
    private final Set<Integer> prior=new HashSet<>();
    public String status(){return switch(phase){case 0,1->"核对潜影盒的 27 个槽位";case 2->"回收已确认的潜影盒";default->"核对盒内物品、属性和数量";};}
    public boolean mining(){return digging;}
    public boolean ownsScreen(Minecraft m){return phase==1&&m.player!=null&&m.player.containerMenu instanceof ShulkerBoxMenu;}
    public void cancel(Minecraft m){
        if(ownsScreen(m))m.player.closeContainer();
        if(digging&&m.gameMode!=null)m.gameMode.stopDestroyBlock();
        if(pickup!=null)pickup.cancel(m);
        digging=false;
    }
    private boolean same(ItemStack s){return SurvivalHands.item(s).equals(id)&&saved.equals(s.getOrDefault(DataComponents.CONTAINER,ItemContainerContents.EMPTY));}
    private int held(Minecraft m){
        int n=0;for(int i=0;i<36;i++)if(same(m.player.getInventory().getItem(i)))n++;return n;
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>260||!p.onGround()||p.isCreative()||p.getInventory().getFreeSlot()<0&&phase<3||Combat.threat(m))throw new IllegalStateException("请在安全的生存环境中留出一个空位");
        if(phase==0){
            if(!(m.hitResult instanceof BlockHitResult hit)||hit.getType()!=HitResult.Type.BLOCK||!(m.level.getBlockState(hit.getBlockPos()).getBlock() instanceof ShulkerBoxBlock))throw new IllegalStateException("请对准要回收的潜影盒");
            pos=hit.getBlockPos().immutable();id=Pilot.block(m,pos).replaceFirst("^minecraft:","");
            if(Atlas.forbidden(pos)||id.contains(":")||!p.getMainHandItem().isEmpty()&&!SurvivalHands.item(p.getMainHandItem()).endsWith("_pickaxe"))
                throw new IllegalStateException("请空手或持普通镐对准非禁区内的原版潜影盒");
            original=m.level.getBlockEntity(pos);
            if(original==null||!m.level.getBlockState(pos.below()).isFaceSturdy(m.level,pos.below(),net.minecraft.core.Direction.UP))throw new IllegalStateException("盒子下方没有稳定支撑");
            for(var e:m.level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(6)))prior.add(e.getId());
            SurvivalHands.use(m,hit);phase=1;return false;
        }
        if(Atlas.forbidden(pos)||p.blockPosition().distSqr(pos)>25)throw new IllegalStateException("已离开原盒位置");
        if(phase==1){
            if(!ownsScreen(m)){if(age>40)throw new IllegalStateException("潜影盒未打开");return false;}
            if(++wait<6)return false;
            var menu=p.containerMenu;
            if(!menu.getCarried().isEmpty())throw new IllegalStateException("鼠标持有物品，已停止");
            var items=new ArrayList<ItemStack>();
            for(int i=0;i<27;i++)items.add(menu.getSlot(i).getItem().copy());
            saved=ItemContainerContents.fromItems(items);count=held(m);
            p.closeContainer();phase=2;wait=0;return false;
        }
        if(phase==2){
            if(++wait<13)return false;
            if(m.level.getBlockState(pos).isAir()&&digging){m.gameMode.stopDestroyBlock();digging=false;phase=3;wait=0;return false;}
            var held=p.getMainHandItem();
            if(m.level.getBlockEntity(pos)!=original||!Pilot.block(m,pos).equals("minecraft:"+id)||ProtectedStacks.locked(held)||Vitals.worn(held)||!held.isEmpty()&&!SurvivalHands.item(held).endsWith("_pickaxe"))
                throw new IllegalStateException("盒子或工具已变化");
            var hit=Sense.mineHit(m,pos);if(hit==null)throw new IllegalStateException("原盒已被遮挡");
            Combat.face(m,hit.getLocation().subtract(p.getEyePosition()));
            if(!digging)m.gameMode.startDestroyBlock(pos,hit.getDirection());else m.gameMode.continueDestroyBlock(pos,hit.getDirection());
            digging=true;p.swing(net.minecraft.world.InteractionHand.MAIN_HAND);return false;
        }
        if(held(m)==count+1){
            var key="箱"+pos.getX()+"_"+pos.getY()+"_"+pos.getZ();Atlas.forget(m,key);
            if(Pilot.job!=null)Pilot.job.event("boxRecovered",Map.of("item",id,"matchedSlots",27,"delta",1));return true;
        }
        if(++wait>90)throw new IllegalStateException("未核对到内容一致的潜影盒，请检查原位置");
        if(pickup==null)for(var e:m.level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(2))){
            if(!prior.contains(e.getId())&&same(e.getItem())&&e.onGround()){pickup=new DropPickup(e);break;}
        }
        if(pickup!=null)pickup.tick(m);
        return false;
    }
}
