package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Examples only fill the command field; the user decides whether to execute. */
final class SkillBook extends Screen {
    private static final String[][] EXAMPLES={
        {"采集与制作","把附近掉在地上的原木捡到背包里，凑够3块","从零做木镐并装备到第2格","采集6块原木，做一把木斧并装备到第3格","挖8块石料并制作熔炉","用木板烧4块原木，再用木炭做12支火把","在脚边放一支火把"},
        {"生存与探索","找到附近的工作台并走过去","寻找附近的床并睡觉过夜","挖8块粗铁并用熔炉烧成铁锭","用现有材料制作铁剑和盾牌","吃东西补充饱食度","用空桶去装水"},
        {"农场与物资","收割附近农田，收集4个小麦并尝试补种","用小麦喂两头牛","跟随附近的羊20秒","站在岸边钓2条鱼","把8块圆石存入准星指向的箱子","从准星指向的箱子取出4个铁锭"},
        {"药水 · 第1格水瓶","酿造力量药水","酿造抗火药水","酿造夜视药水","酿造治疗药水","酿造水肺药水","酿造迅捷药水"},
        {"探索与巡检","寻找沙漠","寻找雪地","寻找竹林","登记设备","巡检设备","查看远征补给"},
        {"村庄与增强","换绿宝石最多64根木棍","村庄防御","检查附魔书","繁殖牛上限8","喝牛奶解毒","治疗隔离村民"},
        {"结构线索","勘察古城","勘察试炼密室","勘察林地府邸","勘察废弃矿井","勘察末地城","勘察海底神殿"},
        {"对准操作","打开木门","关闭栅栏门","上梯子","下梯子","耕地","采蜂蜜"},
        {"分拣与搬运","登记矿物箱","登记食物箱","登记杂物箱","分类入库","登记出货箱","登记收货箱"},
        {"工位与补给","授权熔炉","分炉熔炼8块粗铁","搬运32块圆石","火把少于八支就补齐","建临时避难所","重复三次剪羊毛"},
        {"村庄与设备","寻找村庄","查看村民报价","查看库存","检查红石","标记矿口","补种树苗"},
        {"快捷栏配装","采矿配装","战斗配装","建筑配装","远征配装","恢复配装","经验修补"},
        {"家园管理","整理背包","剪羊毛","挤奶","只捡三块原木，不砍树","回家","收割三株成熟小麦并补种"},
        {"战斗与建造","应对附近威胁，保护自己","狩猎蜘蛛获取3根线，再制作一把弓","采集燧石，使用现有羽毛和木棍制作16支箭","帮我设计一座木制小屋，带门廊和窗户","给我造一座有中轴庭院的中式宫殿","自主通关生存挑战"}
    };
    private int page;
    private final Button[] examples=new Button[6];
    SkillBook(){super(Component.literal("技能示例"));}
    @Override protected void init(){
        int x=width/2-144,y=height/2-103;
        for(int i=0;i<examples.length;i++){
            int row=i+1;
            examples[i]=addRenderableWidget(Button.builder(Component.empty(),b->minecraft.gui.setScreen(Panel.example(EXAMPLES[page][row])))
                .bounds(x,y+32+i*22,288,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("上一类"),b->show(page+EXAMPLES.length-1)).bounds(x,y+184,80,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回面板"),b->onClose()).bounds(x+84,y+184,120,20).build());
        addRenderableWidget(Button.builder(Component.literal("下一类"),b->show(page+1)).bounds(x+208,y+184,80,20).build());
        show(page);
    }
    private void show(int index){
        page=index%EXAMPLES.length;
        for(int i=0;i<examples.length;i++)examples[i].setMessage(Component.literal(EXAMPLES[page][i+1]));
    }
    @Override public void onClose(){minecraft.gui.setScreen(new Panel());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int y=height/2-103;
        g.centeredText(font,EXAMPLES[page][0]+"  ·  "+(page+1)+" / "+EXAMPLES.length,width/2,y,0xff82efca);
        g.centeredText(font,"点击填入指令，可编辑后点「AI 执行」",width/2,y+15,0xffbacacc);
        g.centeredText(font,page==2?"农田只收指定的成熟作物。存取前先对准箱子。":"需有相应材料、工具及可达目标。J 随时急停。",width/2,y+168,0xffffcb82);
    }
}
