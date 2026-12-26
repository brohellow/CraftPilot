package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import java.net.URI;

final class Panel extends Screen {
    private EditBox input;
    private String info;
    private Site site;
    static String previous="";
    Panel(){super(Component.literal("方舟助手"));}
    private Button button(String text,int x,int y,int w,Runnable click) {
        return addRenderableWidget(Button.builder(Component.literal(text),b->click.run()).bounds(x,y,w,20).build());
    }
    protected void init(){
        int x=width/2-144,y=height/2-73;
        String old=input==null?previous:input.getValue();
        input=addRenderableWidget(new EditBox(font,x,y,288,20,Component.literal("任务")));
        input.setMaxLength(240);input.setValue(old);input.setHint(Component.literal("例如 跑到坐标100,64,20 或 从零做石镐"));
        setInitialFocus(input);
        button("技能示例",x,y+24,70,()->minecraft.gui.setScreen(new SkillBook()));
        button("从零做石镐",x+73,y+24,70,()->preset("从零做石镐并装备到第2格"));
        button("智能找树",x+146,y+24,69,()->preset("采集3块原木"));
        button("建造皇宫",x+218,y+24,70,()->preset("给我造一座带中轴院落、红墙金顶的中式皇宫。"));
        boolean ai=RunAdvisor.available(Pilot.brain),solo=Sense.solo(minecraft);
        button("本地执行",x,y+53,92,()->run(0));
        button("AI 执行",x+96,y+53,92,()->run(1)).active=ai;
        button("AI 建筑设计",x+192,y+53,96,()->run(2)).active=ai&&solo;
        button("继续中断的任务",x,y+77,140,()->{onClose();Pilot.resume(minecraft);}).active=solo;
        if(solo)try{site=Site.load(minecraft);}catch(Exception ignored){}
        button("蓝图与施工",x+144,y+77,144,()->minecraft.gui.setScreen(new PlanView(site))).active=site!=null;
        button("自主通关",x,y+101,92,()->minecraft.gui.setScreen(new RunScreen())).active=solo;
        if(Crew.host(minecraft))button("队友协作",x+96,y+101,92,()->minecraft.gui.setScreen(new Crew(minecraft,null,"")));
        else button("控制中心",x+96,y+101,92,()->minecraft.gui.setScreen(new Dashboard(0))).active=solo;
        button("模型设置",x+192,y+101,96,()->minecraft.gui.setScreen(new ModelScreen()));
        info=ai?"模型  "+Pilot.brain.model()+"   /   "+URI.create(Pilot.brain.endpoint()).getHost():"请打开模型设置，检查地址和密钥";
    }
    static Panel example(String example){previous=example;return new Panel();}
    private void preset(String s){input.setValue(s);setFocused(input);input.moveCursorToStart(false);}
    @Override public void removed(){if(input!=null)previous=input.getValue();super.removed();}
    private void run(int mode){
        String s=input.getValue().strip();s=Control.cfg.aliases.getOrDefault(s,s);
        if(s.isBlank()){info="请先输入任务";return;}
        if(SurvivalRun.matches(s)){minecraft.gui.setScreen(new RunScreen());return;}
        if(mode==0 && Action.local(s)==null && Directive.local(s).isEmpty()){
            info="请点「AI 执行」使用通用技能，回车仅执行本地口令";return;
        }
        onClose();
        if(mode==2)Pilot.mission(minecraft,s,true,true);
        else Pilot.start(minecraft,s,mode==1);
    }
    @Override public boolean keyPressed(KeyEvent e){
        if(e.key()==257 || e.key()==335){run(0);return true;}
        return super.keyPressed(e);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2;
        g.text(font,"方舟助手  /  0.7.0",x-144,y-94,0xff82efca);
        g.text(font,"J 急停  ·  K 面板",x+144-font.width("J 急停  ·  K 面板"),y-94,0xfff6d594);
        g.centeredText(font,font.plainSubstrByWidth(info,288),x,y+54,0xff8ce5ff);
        g.centeredText(font,font.plainSubstrByWidth(Journal.unhealthy()?"记忆写入失败，请检查磁盘":Pilot.status,286),x,y+68,0xffe7edea);
        g.centeredText(font,(Navigator.enhanced()?"Cheesecake 已接入":"内置寻路")+"  ·  AI 可读取环境与背包，任务保存在本机",x,y+82,0xffbabeba);
        g.centeredText(font,"从零制作会采木、挖石和放工作台。请远离建筑。",x,y+95,0xffbabeba);
    }
}
