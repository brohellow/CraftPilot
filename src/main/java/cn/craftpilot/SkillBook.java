package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Examples only fill the command field; the user decides whether to execute. */
final class SkillBook extends PilotScreen {
    static final String[][] EXAMPLES={
        {"群系搜索","寻找樱花林","寻找红树林","寻找沼泽","寻找针叶林","寻找恶地","寻找暖海"},
        {"结构勘察","搜索末地船并取回鞘翅","取回这副鞘翅","勘察下界要塞","勘察堡垒遗迹","勘察沙漠神殿","勘察试炼密室"},
        {"农田与战前检查","规划农田","灌溉农田","耕地","准备水下药水","准备抗火药水","准备远程药水"},
        {"村庄与补给","投药治疗隔离村民","治疗隔离村民","村庄防御","检查附魔书","检查战前药水","查看远征补给"},
        {"矿口与仓库","登记补给箱","查看库存","回收这个潜影盒","登记出货箱","登记收货箱","整理背包"},
        {"区域保护","禁区第一角","禁区第二角","撤销上个禁区","规划农田","标记矿口","登记补给箱"},
        {"手持装备规划","规划耐久修补","规划时运镐","规划精准采集镐","规划保护护甲","规划力量弓","检查附魔书"},
        {"矿道收尾","标记废弃矿洞","追加封口标记","清除封口标记","封闭废弃矿洞","查看远征补给","回家"},
        {"条件任务","如果火把少于8支就合成16支火把","如果饱食度低于10点就回家","如果亮度低于7就放一支火把","如果原木至少4块就合成8块木板","如果血量不足10点就回家","如果木板至少4块就合成一把木镐"},
        {"准星与队列","跟着它","走到这里","放这里","插入第2步：合成八支火把","删除第2步","移到第3步"},
        {"快速开始","只捡三块原木，不砍树","从零做石镐并装备到第2格","火把少于八支就补到十六支","订单：一把木镐、八支火把","回家","查看远征补给"},
        {"通行与水路","上藤蔓","下藤蔓","上水电梯","下水电梯","寻找水下宝箱","穿过木门"},
        {"工程与农田","架桥","拆除自建桥","灌溉水渠","农场轮值2轮","检查红石","巡检设备"},
        {"药水与准备","酿造3瓶抗火药水","战前喝夜视药水","检查战前药水","查看村民报价","检查附魔书","采矿配装"},
        {"改口与返程","先回家","只做一半","换成橡木","追加合成八支火把","查看库存","标记矿口"},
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
    private String query="";
    private final java.util.List<String> results=new java.util.ArrayList<>();
    private int pages(){return query.isEmpty()?EXAMPLES.length:Math.max(1,(results.size()+5)/6);}
    @Override protected void init(){
        int x=width/2-144,y=height/2-105;
        var search=addRenderableWidget(new net.minecraft.client.gui.components.EditBox(font,x,y+14,288,18,Component.literal("查找指令")));
        search.setHint(Component.literal("搜索分类或指令，例如 火把、村民"));
        search.setValue(query);
        search.setResponder(value->{
            query=value.strip().toLowerCase(java.util.Locale.ROOT);
            results.clear();
            if(!query.isEmpty())for(String[] group:EXAMPLES)for(int j=1;j<group.length;j++)
                if((group[0]+" "+group[j]).toLowerCase(java.util.Locale.ROOT).contains(query)&&!results.contains(group[j]))results.add(group[j]);
            show(0);
        });
        for(int i=0;i<examples.length;i++){
            examples[i]=addRenderableWidget(Button.builder(Component.empty(),b->minecraft.gui.setScreen(Panel.example(b.getMessage().getString())))
                .bounds(x,y+36+i*22,288,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("上一页"),b->show(page+pages()-1)).bounds(x,y+186,80,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回面板"),b->onClose()).bounds(x+84,y+186,120,20).build());
        addRenderableWidget(Button.builder(Component.literal("下一页"),b->show(page+1)).bounds(x+208,y+186,80,20).build());
        show(page);
    }
    private void show(int index){
        page=index%pages();
        for(int i=0;i<examples.length;i++){
            int k=page*6+i;
            examples[i].visible=query.isEmpty()||k<results.size();
            examples[i].setMessage(Component.literal(query.isEmpty()?EXAMPLES[page][i+1]:k<results.size()?results.get(k):""));
        }
    }
    @Override public void onClose(){minecraft.gui.setScreen(new Panel());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int y=height/2-105;
        String title=query.isEmpty()?EXAMPLES[page][0]:"找到 "+results.size()+" 条指令";
        g.centeredText(font,title+"  ·  "+(page+1)+" / "+pages(),width/2,y,0xff82efca);
        g.centeredText(font,!query.isEmpty()&&results.isEmpty()?"换个关键词，或清空搜索查看所有分类":"点击填入指令，确认后再执行",width/2,y+171,0xffffcb82);
    }
}
