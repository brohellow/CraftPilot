package cn.craftpilot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.Minecraft;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class ProtectedStacks {
    static String key(ItemStack stack){
        var id=SurvivalHands.item(stack);
        if(stack.getComponentsPatch().isEmpty())return id+"#plain";
        var level=Minecraft.getInstance().level;
        if(level==null)throw new IllegalStateException("请进入世界后再设置物品锁定");
        var ops=level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        var data=ItemStack.CODEC.encodeStart(ops,stack.copyWithCount(1)).result().orElseThrow(()->new IllegalStateException("无法读取物品属性"));
        return id+"#"+UUID.nameUUIDFromBytes(data.toString().getBytes(StandardCharsets.UTF_8));
    }
    static boolean locked(ItemStack stack){
        if(stack.isEmpty())return false;
        var p=Minecraft.getInstance().player;
        if(p!=null)for(int i:Control.cfg.protectedSlots)if(i>=0&&i<9&&p.getInventory().getItem(i)==stack)return true;
        if(Control.cfg.protectedItems.isEmpty())return false;
        return Control.cfg.protectedItems.contains(key(stack));
    }
    static String group(String id){
        if(id.contains(":"))return id;
        if(id.endsWith("_log")||id.equals("crimson_stem")||id.equals("warped_stem"))return "log";
        if(id.endsWith("_planks"))return "planks";
        return switch(id){
            case "charcoal","coal"->"fuel";
            case "cobblestone","blackstone","cobbled_deepslate"->"stone_material";
            default->id;
        };
    }
    static boolean held(ItemStack s){
        if(s.isEmpty())return false;
        String id=SurvivalHands.item(s);return locked(s)||Intent.reserve(id)>0||Intent.reserve(group(id))>0;
    }
}
