package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.net.URI;

final class RunScreen extends PilotScreen {
    private Journey state;
    private String error;
    private EditBox test;
    private Button assess;
    private boolean ready;
    private String preset="";
    RunScreen(){super(Component.literal("自主通关"));}
    RunScreen(String value){this();preset=value;}
    private Button button(String text,int x,int y,int w,Runnable run){
        return addRenderableWidget(Button.builder(Component.literal(text),b->run.run()).bounds(x,y,w,20).build());
    }
    private void launch(String goal){onClose();Pilot.survive(minecraft,true,goal);}
    @Override protected void init(){
        int x=width/2-144,y=height/2-104;
        try{SurvivalRun.check(minecraft);state=Journey.load(minecraft);}
        catch(IllegalStateException e){error=e.getMessage();}
        ready=error==null&&state!=null&&!state.finished&&RunAdvisor.available(Pilot.brain)&&Control.cfg.limit()>0;
        String old=test==null?preset:test.getValue();
        test=addRenderableWidget(new EditBox(font,x,y+129,288,20,Component.literal("验收目标")));
        test.setMaxLength(180);test.setValue(old);test.setHint(Component.literal("例如 烧木炭、做火把，并在矿道插一支"));
        assess=button("模型验收",x+146,y+153,142,()->launch(test.getValue().strip()));
        assess.active=ready&&!old.isBlank();
        test.setResponder(s->assess.active=ready&&!s.isBlank());
        button(state!=null&&state.ticks>0?"继续通关":"开始通关",x,y+153,142,()->launch("")).active=ready;
        button("模型设置",x,y+177,142,()->minecraft.gui.setScreen(new ModelScreen()));
        button("返回面板",x+146,y+177,142,()->minecraft.gui.setScreen(new Panel()));
    }
    private void line(GuiGraphicsExtractor g,String text,int y,int color){
        g.centeredText(font,font.plainSubstrByWidth(text,288),width/2,height/2-104+y,color);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        line(g,"自主通关  /  模型接管",0,0xff82efca);
        var b=Pilot.brain;
        line(g,RunAdvisor.available(b)?b.model()+"  /  "+URI.create(b.endpoint()).getHost():"请先打开模型设置，检查地址和密钥",15,0xff8ce5ff);
        if(error!=null)line(g,error,42,0xffffa989);
        else if(state!=null){
            var stage=RunGuide.stage(minecraft,state);
            line(g,stage.title+"  ·  亮度 "+MineLight.light(minecraft)+"/15  ·  火把 "+Workshop.count(minecraft,"torch")+"  ·  已放 "+state.torchesPlaced,31,0xffe5eeff);
            line(g,stage.tip,45,0xffbacacc);
            line(g,state.last.isBlank()?"J 急停  ·  K 查看进度  ·  切出窗口暂停":state.last,59,0xff82efca);
        }
        line(g,"会采挖、战斗、重生，可能丢装备。建议新存档。",74,0xffffcb82);
        line(g,"将向所选模型发送背包、环境、动作和验收目标。",88,0xffbacacc);
        line(g,"通关上限 "+Control.cfg.limit()+" 次，验收 "+Math.min(Control.cfg.limit(),32)+" 次，可能计费。",101,0xffbacacc);
        line(g,"验收目标仅用于「模型验收」，会写入本地记录",116,0xffe5eeff);
    }
}
