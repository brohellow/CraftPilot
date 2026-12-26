package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import java.net.URI;

final class Panel extends PilotScreen {
    private EditBox input;
    private PushToTalk voice;
    private boolean held;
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
        button("技能示例",x,y+24,54,()->minecraft.gui.setScreen(new SkillBook()));
        button("附近拾取",x+57,y+24,54,()->preset("只捡三块原木，不砍树"));
        button("任务队列",x+114,y+24,54,()->minecraft.gui.setScreen(new Dashboard(13))).active=Sense.solo(minecraft);
        button("个人地图",x+171,y+24,54,()->minecraft.gui.setScreen(new Cartography())).active=Sense.solo(minecraft);
        boolean ai=RunAdvisor.available(Pilot.brain),solo=Sense.solo(minecraft);
        button(PlayerDemo.label(),x+228,y+24,60,()->minecraft.gui.setScreen(new PlayerDemo())).active=solo;
        button("本地执行",x,y+53,92,()->run(0)).setTooltip(Tooltip.create(Component.literal("回车执行已支持的口令，不发模型请求")));
        var ask=button("AI 执行",x+96,y+53,92,()->run(1));ask.active=ai;
        ask.setTooltip(Tooltip.create(Component.literal(ai?"用当前所选模型规划任务，可能计费":"请先在模型设置保存服务、模型及密钥")));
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
    @Override public void removed(){cancelVoice();if(input!=null)previous=input.getValue();super.removed();}
    private void run(int mode){
        String s=input.getValue().strip();s=Control.cfg.aliases.getOrDefault(s,s);
        if(s.isBlank()){info="请先输入任务";return;}
        if(mode!=2&&Sense.solo(minecraft)){
            if(s.matches("(?:回家|回基地|返回基地)")){
                Atlas.load(minecraft);
                if(Cartography.catalog.values().stream().filter(q->q.name().equals("家")).count()>1){
                    minecraft.gui.setScreen(new Cartography());return;
                }
            }
            if(s.matches("(?:帮我|给我)?(?:做|制作|合成)(?:一些|几个|几把|若干)?(?:钻石|下界合金|黄金|金)(?:镐|斧|剑|靴子|头盔|胸甲|护腿|苹果|工具|装备)")){
                minecraft.gui.setScreen(new Clarify(s));return;
            }
        }
        if(mode!=2&&s.matches("先回家|先回基地|只做一半|换成橡木|追加.+|(?:插入|删除|移到)第.+步.*")){
            try{
                var edited=Mission.edit(minecraft,s);
                onClose();Pilot.job=edited;
            }catch(Exception e){info=java.util.Objects.toString(e.getMessage(),"请先暂停可编辑的任务");}
            return;
        }
        if(SurvivalRun.matches(s)){minecraft.gui.setScreen(new RunScreen());return;}
        if(mode==0 && Action.local(s)==null && Directive.local(s).isEmpty()){
            info="请点「AI 执行」使用通用技能，回车仅执行本地口令";return;
        }
        onClose();
        if(mode==2)Pilot.mission(minecraft,s,true,true);
        else Pilot.start(minecraft,s,mode==1);
    }
    private void cancelVoice(){
        if(voice!=null){voice.cancelled=true;voice.released=true;voice=null;info="听写已取消";}
        held=false;
    }
    @Override public void tick(){
        super.tick();
        if(voice!=null&&!minecraft.isWindowActive())cancelVoice();
    }
    @Override public boolean keyReleased(KeyEvent e){
        if(e.key()==297&&held){
            held=false;
            if(voice!=null){voice.released=true;info="正在本机识别…";}
            return true;
        }
        return super.keyReleased(e);
    }
    @Override public boolean keyPressed(KeyEvent e){
        if(e.key()==297&&PushToTalk.enabled){
            if(held||voice!=null)return true;
            held=true;
            String original=input.getValue();
            info="正在听写，松开 F8 结束，最多 8 秒";
            var session=voice=new PushToTalk();
            session.start(text->minecraft.execute(()->{
                if(voice!=session||minecraft.gui.screen()!=this)return;
                voice=null;
                if(!input.getValue().equals(original)){info="输入已更改，已保留手动内容";return;}
                if(text.isBlank()||text.length()>240){info="未识别或内容过长，请检查 Windows 语音组件";return;}
                preset(text);info="请核对听写内容，再选择执行方式";
            }));
            return true;
        }
        if(e.key()==257 || e.key()==335){
            boolean ai=(e.modifiers()&2)!=0;
            if(ai&&!RunAdvisor.available(Pilot.brain)){info="请先设置模型和密钥";return true;}
            if(input.isFocused()){run(ai?1:0);return true;}
        }
        return super.keyPressed(e);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2;
        g.text(font,"方舟助手   /   "+Control.VERSION,x-144,y-94,0xff82efca);
        g.text(font,"J 急停  ·  K 面板",x+144-font.width("J 急停  ·  K 面板"),y-94,0xfff6d594);
        g.centeredText(font,font.plainSubstrByWidth(info,288),x,y+54,0xff8ce5ff);
        g.centeredText(font,font.plainSubstrByWidth(Journal.unhealthy()?"记忆写入失败，请检查磁盘":Pilot.status,286),x,y+68,0xffe7edea);
        g.centeredText(font,(Navigator.enhanced()?"Cheesecake 已接入":"内置寻路")+"  ·  AI 可读取环境与背包，任务保存在本机",x,y+82,0xffbabeba);
        g.centeredText(font,PushToTalk.enabled?"按住 F8 听写   ·   回车 本地   ·   Ctrl + 回车 AI":"回车 本地执行   ·   Ctrl + 回车 AI 执行   ·   J 急停",x,y+95,0xffbabeba);
    }
}
