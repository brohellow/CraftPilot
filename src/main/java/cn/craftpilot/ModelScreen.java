package cn.craftpilot;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class ModelScreen extends PilotScreen {
    private final Brain original=Pilot.brain==null?Brain.DEFAULT:Pilot.brain;
    private String secret=original.session(),env=original.keyEnv(),note="粘贴并获取会向上方地址发送 Key，请核对域名";
    private String address=original.endpoint(),selected=original.model();
    private boolean compatible=original.compatible();
    private List<String> catalog=List.of();
    private CompletableFuture<String> pending;
    private Brain probing;
    String capability(String id){
        try{return Control.cfg.capabilities.getOrDefault(Control.capabilityId(address,id),"");}catch(Exception e){return "";}
    }
    private CompletableFuture<List<String>> fetching;
    private EditBox model;
    private Button probe,refresh,pick,save;
    ModelScreen(){super(Component.literal("模型设置"));}
    ModelScreen(Brain profile){this();address=profile.endpoint();selected=profile.model();env=Brain.SESSION;secret="";
        compatible=profile.compatible();note="已载入档案，确认地址后重新粘贴 Key"; }
    private Button button(String text,int x,int y,int w,Runnable run){
        return addRenderableWidget(Button.builder(Component.literal(text),b->run.run()).bounds(x,y,w,20).build());
    }
    private EditBox field(String name,String value,int x,int y,int w,int max){
        var box=addRenderableWidget(new EditBox(font,x,y,w,20,Component.literal(name)));
        box.setMaxLength(max);box.setValue(value);return box;
    }
    void abortRequests(){if(pending!=null||fetching!=null){reset();note="请求已取消";updateButtons();}}
    @Override public void removed(){reset();super.removed();}
    private void reset(){
        if(pending!=null)pending.cancel(true);
        if(fetching!=null)fetching.cancel(true);
        pending=null;fetching=null;
    }
    private void clear(){
        reset();secret="";env=Brain.SESSION;catalog=List.of();updateButtons();
    }
    @Override protected void init(){
        int x=width/2-144,y=height/2-105;
        addRenderableWidget(Button.builder(Component.literal(compatible?"兼容模式":"流式模式"),b->{
            reset();compatible=!compatible;b.setMessage(Component.literal(compatible?"兼容模式":"流式模式"));
            note=compatible?"云端将等待完整响应，保存后生效":"云端将按流接收，保存后生效";updateButtons();
        }).bounds(x+208,y+2,80,20).build());
        var url=field("接口地址",address,x,y+27,288,512);
        model=field("模型 ID",selected,x,y+111,205,Brain.MODEL_LENGTH);
        model.setHint(Component.literal("从列表选择或手填模型 ID"));
        url.setResponder(s->{
            address=s;clear();model.setValue("");
            note="地址已更改，请核对域名后粘贴 Key";
        });
        model.setResponder(s->{
            selected=s;
            if(pending!=null){pending.cancel(true);pending=null;}
            if(fetching==null)note="验证所选会发送一次聊天请求，可能计费";
            updateButtons();
        });
        button("粘贴 Key 并获取",x,y+68,117,this::paste);
        refresh=button("获取模型",x+121,y+68,86,this::fetch);
        button("清除 Key",x+211,y+68,77,()->{clear();note="密钥已清除，保存后生效";});
        pick=button("选择模型",x+209,y+111,79,this::openPicker);
        probe=button("验证所选",x,y+167,86,this::probe);
        button("本机 Ollama",x+90,y+167,86,()->{
            clear();url.setValue(Brain.DEFAULT.endpoint());model.setValue(Brain.DEFAULT.model());
            note="已切到本机地址，点击获取模型查看已安装列表";
        });
        save=button("保存",x+180,y+167,52,this::save);
        button("取消",x+236,y+167,52,this::onClose);
        updateButtons();
    }
    private void updateButtons(){
        if(refresh==null)return;
        boolean idle=pending==null&&fetching==null;
        refresh.active=idle;pick.active=idle&&!catalog.isEmpty();
        probe.active=save.active=idle&&!selected.isBlank();
    }
    private Brain candidate(){return Brain.config(address,selected,env,original.maxSteps()).compatibility(compatible);}
    private void paste(){
        try{
            if(!Brain.chatUrl(address).startsWith("https://")){note="先填 HTTPS 地址，本机可直接获取模型";return;}
            String value=minecraft.keyboardHandler.getClipboard().strip();
            if(!value.matches("[!-~]{1,4096}")){note="剪贴板中没有有效的 Key";return;}
            clear();secret=value;fetch();
        }catch(RuntimeException ex){note="请先填写有效的 HTTPS 地址";}
    }
    private void fetch(){
        reset();catalog=List.of();
        try{
            fetching=Brain.models(address,env,secret);
            note="正在验证列表权限并获取模型…";
        }catch(RuntimeException ex){note="请检查接口 URL，远程仅支持 HTTPS";}
        updateButtons();
    }
    private void openPicker(){
        if(!catalog.isEmpty())minecraft.gui.setScreen(new ModelPicker(this,catalog,selected));
    }
    void choose(String id){
        if(!catalog.contains(id))return;
        model.setValue(id);selected=id;updateButtons();note="已选择模型，可验证所选或直接保存";
        minecraft.gui.setScreen(this);
    }
    private void probe(){
        try{
            var b=candidate();reset();note="正在验证所选模型的聊天和 JSON 响应…";
            probing=b;pending=b.probe(secret);
        }catch(RuntimeException e){note="请检查 URL 和模型 ID";}
        updateButtons();
    }
    @Override public void tick(){
        super.tick();
        if(fetching!=null&&fetching.isDone()){
            var done=fetching;fetching=null;
            try{
                catalog=done.join();
                note=catalog.isEmpty()?"未返回可选模型，可手填 ID 验证":"列表可读，共 "+catalog.size()+" 个模型，点击选择模型";
            }catch(RuntimeException e){note=ModelCatalog.problem(e);}
            updateButtons();
            if(!catalog.isEmpty()){openPicker();return;}
        }
        if(pending!=null&&pending.isDone()){
            try{
                boolean valid=RunAdvisor.parse(pending.join(),Set.of("progress"))!=null;
                Control.recordProbe(probing,valid?"JSON 已验证":"格式待核对");
                note=valid?"所选模型验证通过，已收到指定格式":"模型有响应，返回格式不符";
            }catch(RuntimeException e){note=Brain.problem(e);Control.recordProbe(probing,note);}
            pending=null;updateButtons();
        }
    }
    private void save(){
        try{
            var b=candidate();
            b.save(FabricLoader.getInstance().getConfigDir().resolve("craftpilot.json"));
            Control.remember(b);Brain.useKey(b.endpoint(),secret);Pilot.load();onClose();
        }catch(java.io.IOException e){note="无法写入配置文件";}
        catch(RuntimeException e){note="请检查地址与模型名，远程仅支持 HTTPS";}
    }
    @Override public void onClose(){reset();secret="";minecraft.gui.setScreen(new Panel());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2-144,y=height/2-105;
        g.text(font,"模型设置",x,y,0xff82efca);
        g.text(font,"接口 URL  ·  支持 /v1 或完整聊天接口",x,y+14,0xffe5eeff);
        String host;
        try{host=URI.create(Brain.chatUrl(address)).getHost();}catch(RuntimeException e){host="请填写正确的地址";}
        String key=!secret.isEmpty()?"已粘贴":Brain.ENV.equals(env)&&original.ready()&&!original.loopback()?"环境变量":"未设置";
        g.text(font,font.plainSubstrByWidth("Key "+key+"  /  "+host,288),x,y+53,0xff8ce5ff);
        g.text(font,catalog.isEmpty()?"模型 ID  ·  可先获取列表":"模型 ID  ·  列表中有 "+catalog.size()+" 个模型",x,y+97,0xffe5eeff);
        g.centeredText(font,font.plainSubstrByWidth(note,288),width/2,y+138,0xffffcb82);
        g.centeredText(font,ModelTransport.last().isEmpty()?"获取列表不发聊天请求，验证所选可能计费。":font.plainSubstrByWidth(ModelTransport.last(),288),width/2,y+152,0xffbacacc);
        g.centeredText(font,"粘贴的 Key 仅本次游戏有效，更改地址需重填。",width/2,y+196,0xffbacacc);
    }
}
