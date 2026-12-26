package cn.craftpilot;

import java.net.URI;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class ModelScreen extends Screen {
    private final Brain original=Pilot.brain==null?Brain.DEFAULT:Pilot.brain;
    private String secret=original.session(),env=original.keyEnv(),note="粘贴的 Key 仅本次游戏有效，重启后需重填";
    private EditBox url,model;
    private CompletableFuture<String> pending;
    private Button probe;
    ModelScreen(){super(Component.literal("模型设置"));}
    private Button button(String text,int x,int y,int w,Runnable run){
        return addRenderableWidget(Button.builder(Component.literal(text),b->run.run()).bounds(x,y,w,20).build());
    }
    private EditBox field(String name,String value,int x,int y,int max){
        var box=addRenderableWidget(new EditBox(font,x,y,288,20,Component.literal(name)));
        box.setMaxLength(max);box.setValue(value);return box;
    }
    private void reset(){
        if(pending!=null)pending.cancel(true);
        pending=null;note="请确认接口域名和模型 ID";
    }
    private void clear(){reset();secret="";env=Brain.SESSION;}
    @Override protected void init(){
        int x=width/2-144,y=height/2-100;
        url=field("接口地址",url==null?original.endpoint():url.getValue(),x,y+29,512);
        model=field("模型 ID",model==null?original.model():model.getValue(),x,y+66,128);
        url.setResponder(s->clear());model.setResponder(s->reset());
        button("粘贴 Key",x,y+106,92,()->{
            try{
                var b=candidate();
                if(!b.endpoint().startsWith("https://")){note="仅允许向 HTTPS 地址发送 Key";return;}
                String value=minecraft.keyboardHandler.getClipboard().strip();
                if(!value.matches("[!-~]{1,4096}")){note="剪贴板中没有有效的 Key";return;}
                clear();secret=value;note="Key 已暂存，请核对域名后保存";
            }catch(RuntimeException ex){note="请先填写 HTTPS 地址和模型 ID";}
        });
        button("清除 Key",x+96,y+106,92,()->{clear();note="保存后生效";});
        button("本机 Ollama",x+192,y+106,96,()->{clear();url.setValue(Brain.DEFAULT.endpoint());model.setValue(Brain.DEFAULT.model());});
        probe=button("测试连接",x,y+165,92,this::probe);
        button("保存",x+96,y+165,92,this::save);
        button("取消",x+192,y+165,96,this::onClose);
    }
    private Brain candidate(){return Brain.config(url.getValue(),model.getValue(),env,original.maxSteps());}
    private void probe(){
        try{
            var b=candidate();reset();note="请求中，仅向此地址发送格式检查";
            pending=b.probe(secret);
        }catch(RuntimeException e){note="请检查 URL 和模型 ID";}
    }
    @Override public void tick(){
        super.tick();
        if(pending!=null&&pending.isDone()){
            try{note=RunAdvisor.parse(pending.join(),Set.of("progress"))!=null?"连接正常，已收到指定格式":"接口有响应，返回格式不符";}
            catch(RuntimeException e){note=Brain.problem(e);}
            pending=null;
        }
        probe.active=pending==null;
    }
    private void save(){
        try{
            var b=candidate();
            b.save(FabricLoader.getInstance().getConfigDir().resolve("craftpilot.json"));
            Brain.useKey(b.endpoint(),secret);Pilot.load();onClose();
        }catch(java.io.IOException e){note="无法写入配置文件";}
        catch(RuntimeException e){note="请检查地址与模型名，远程仅支持 HTTPS";}
    }
    @Override public void onClose(){reset();secret="";minecraft.gui.setScreen(new Panel());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2-144,y=height/2-100;
        g.centeredText(font,"模型设置",width/2,y,0xff82efca);
        g.text(font,"接口 URL  ·  支持 /v1 或完整聊天接口",x,y+16,0xffe5eeff);
        g.text(font,"模型 ID  ·  按服务商提供的名称填写",x,y+53,0xffe5eeff);
        String host;
        try{host=URI.create(candidate().endpoint()).getHost();}catch(RuntimeException e){host="地址或模型名有误";}
        String key=!secret.isEmpty()?"已粘贴":Brain.ENV.equals(env)&&original.ready()&&!original.loopback()?"环境变量":"未设置";
        g.text(font,font.plainSubstrByWidth("Key "+key+"  /  "+host,288),x,y+92,0xff8ce5ff);
        g.centeredText(font,font.plainSubstrByWidth(note,288),width/2,y+133,0xffffcb82);
        g.centeredText(font,"远程调用可能计费。更改地址后需重新粘贴。",width/2,y+148,0xffbacacc);
        g.centeredText(font,"保存不会发请求。请勿在 URL 或任务中填密钥。",width/2,y+193,0xffbacacc);
    }
}
