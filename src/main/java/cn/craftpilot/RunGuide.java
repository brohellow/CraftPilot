package cn.craftpilot;

import net.minecraft.client.Minecraft;
import java.util.StringJoiner;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.Level;
import static cn.craftpilot.Workshop.count;

/** Shared landmarks for the rule controller, model context and progress screen. */
enum RunGuide {
    START("开局工具","采木做工作台和木镐，挖石升级石镐与石剑。"),
    LIGHT("矿前补给","留木料和食物。无煤用木板烧原木，木炭配木棍做火把。"),
    IRON("铁器与护甲","先做铁镐，分批熔铁并穿甲。沿路补光，缺火把先返回。"),
    PORTAL("下界准备","备熟食、弓箭、建材与打火石，找门或备黑曜石建门。"),
    FORT("下界要塞","记住来路，找到要塞，收集烈焰棒，够用就回主世界。"),
    EYES("末影之眼","补齐弓箭与水桶，收集末影珍珠，配烈焰粉做眼。"),
    STRONGHOLD("定位要塞","分段投眼追踪，寻找传送门房，补齐空框后进入。"),
    DRAGON("末地决战","躲避龙息与击飞，清理水晶，落地近战，击龙后走返回门。"),
    DONE("通关完成","已核对本次击龙进度和返回主世界的记录。");
    final String title,tip;
    RunGuide(String title,String tip){this.title=title;this.tip=tip;}
    static final int LOW=4, STOCK=12;
    static int charcoalBatch(int torches){return Math.max(0,(STOCK-torches+3)/4)+1;}
    static int armorGap(Minecraft m){
        int gap=0;
        for(var slot:new EquipmentSlot[]{EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET})
            if(m.player.getItemBySlot(slot).isEmpty())gap++;
        return gap;
    }
    static RunGuide stage(Minecraft m,Journey j){
        if(j.finished)return DONE;
        if(m.level.dimension()==Level.END)return DRAGON;
        if(m.level.dimension()==Level.NETHER)return FORT;
        if(j.stronghold)return STRONGHOLD;
        boolean iron=count(m,"iron_pickaxe")+count(m,"diamond_pickaxe")+count(m,"netherite_pickaxe")>0;
        if(!iron&&count(m,"stone_pickaxe")==0)return START;
        if(Workshop.usable(m,"torch")<LOW)return LIGHT;
        if(!iron||armorGap(m)>0)return IRON;
        if(count(m,"blaze_rod")<SurvivalRun.rodsRequired(count(m,"ender_eye"),count(m,"blaze_powder")))return PORTAL;
        return count(m,"ender_eye")>=20?STRONGHOLD:EYES;
    }
    static String route(){
        var out=new StringJoiner(" → ");
        for(var phase:values())out.add(phase.title);
        return out.toString();
    }
}
