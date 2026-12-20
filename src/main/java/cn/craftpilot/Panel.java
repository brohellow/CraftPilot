package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import java.net.URI;


final class Panel extends Screen {
    EditBox input;
    String info;
    Panel(){super(Component.literal("方舟助手"));}
    private Button button(String text,int x,int y,int w,Runnable click) {
        return addRenderableWidget(Button.builder(Component.literal(text),b->click.run()).bounds(x,y,w,20).build());
    }
    protected void init(){
        int x=width/2-140,y=height/2-40;
        String old=input==null?"":input.getValue();
        input=addRenderableWidget(new EditBox(font,x,y,280,20,Component.literal("任务")));
        input.setMaxLength(240); input.setValue(old); input.setHint(Component.literal("输入任务，或点下方快捷口令"));
        setInitialFocus(input);
        button("前进",x,y+25,64,()->input.setValue("前进"));
        button("右转",x+70,y+25,64,()->input.setValue("右转"));
        button("自主探索",x+140,y+25,64,()->input.setValue(Pilot.EXPLORE));
        button("建小屋",x+210,y+25,70,()->input.setValue("建小屋"));
        button("本地执行",x,y+54,135,()->run(false));
        button("发送给 AI",x+145,y+54,135,()->run(true)).active=Pilot.brain!=null;
        info=Pilot.brain==null?"模型配置无效，请检查 craftpilot.json":"AI 目标  "+URI.create(Pilot.brain.endpoint()).getHost();
    }
    private void run(boolean ai){
        String s=input.getValue().strip();
        if(s.isBlank()){info="请先输入任务";return;}
        if(!ai && Action.local(s)==null){info="未知口令。可试试「选第2格」或使用 AI";return;}
        onClose();Pilot.start(minecraft,s,ai);
    }
    @Override public boolean keyPressed(KeyEvent e){
        if(e.key()==257 || e.key()==335){run(false);return true;}
        return super.keyPressed(e);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2;
        g.centeredText(font,"方舟助手   /   CRAFT PILOT",x,y-77,0xff76f3c9);
        g.centeredText(font,"K 打开    J 急停    打开菜单或切出游戏将停机",x,y-60,0xffeeeeee);
        g.centeredText(font,font.plainSubstrByWidth(info,285),x,y+43,0xff8ce5ff);
        g.centeredText(font,"AI 读取方块、生物、物品。单人探索会挖原木",x,y+58,0xffdedede);
        g.centeredText(font,"小屋需 5×5 平地和 55 块材料，门朝北",x,y+72,0xffffd486);
    }
}

