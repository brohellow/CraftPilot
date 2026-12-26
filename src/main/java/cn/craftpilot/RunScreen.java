package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class RunScreen extends Screen {
    private Journey state;
    private boolean advise=RunAdvisor.local(Pilot.brain);
    private String mode(){return advise?"补给规划  ·  "+Pilot.brain.model():"补给规划  ·  仅用本地规则";}
    private String error;
    RunScreen(){super(Component.literal("自主通关"));}
    @Override protected void init(){
        int x=width/2-143,y=height/2;
        try{SurvivalRun.check(minecraft);state=Journey.load(minecraft);}
        catch(IllegalStateException e){error=e.getMessage();}
        var planning=Button.builder(Component.literal(mode()),b->{
            advise=!advise;b.setMessage(Component.literal(mode()));
        }).bounds(x,y+38,286,20).build();
        planning.active=RunAdvisor.local(Pilot.brain);
        addRenderableWidget(planning);
        var go=Button.builder(Component.literal(state!=null&&state.ticks>0?"继续这次挑战":"开始生存挑战"),b->{
            onClose();Pilot.survive(minecraft,advise);
        }).bounds(x,y+62,140,20).build();
        go.active=error==null&&state!=null&&!state.finished;addRenderableWidget(go);
        addRenderableWidget(Button.builder(Component.literal("返回面板"),b->minecraft.gui.setScreen(new Panel())).bounds(x+146,y+62,140,20).build());
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2;
        g.centeredText(font,"自主通关  /  生存实验",x,y-85,0xff82efca);
        g.centeredText(font,"采集与冶炼  →  下界要塞  →  末地屠龙  →  返回",x,y-65,0xffe5eeff);
        g.centeredText(font,"会采挖、丢下多余石土、战斗和重生，可能丢装备。",x,y-45,0xffffcb82);
        g.centeredText(font,"建议新建普通生存世界。复杂地形可能需要接手。",x,y-31,0xffc4d1cd);
        g.centeredText(font,"J 急停   ·   K 查看进度   ·   切出窗口暂停",x,y-17,0xffc4d1cd);
        if(error!=null)g.centeredText(font,error,x,y+12,0xffffa989);
        else if(state!=null){
            String a=state.finished?"已验证击龙并返回":state.phase+"    /    用时 "+state.ticks/1200+" 分    /    死亡 "+state.deaths+" 次";
            g.centeredText(font,a,x,y+7,0xff8ce5ff);
            g.centeredText(font,font.plainSubstrByWidth(state.last.isBlank()?"本地执行，进度自动写入游戏目录":state.last,288),x,y+24,0xffe5eeff);
        }
    }
}
