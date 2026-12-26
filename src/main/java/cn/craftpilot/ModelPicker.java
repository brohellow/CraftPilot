package cn.craftpilot;

import java.util.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Client-side search only. Picking an ID never initiates a chat request. */
final class ModelPicker extends PilotScreen {
    private final ModelScreen parent;
    private final List<String> all;
    private final String current;
    private final Button[] rows=new Button[5];
    private Button back,next;
    private List<String> matches;
    private String query="";
    private int page;
    ModelPicker(ModelScreen parent,List<String> all,String current){
        super(Component.literal("选择模型"));
        this.parent=parent;this.all=all;this.current=current;
        matches=all;page=Math.max(0,all.indexOf(current))/rows.length;
    }
    @Override protected void init(){
        int x=width/2-144,y=height/2-104;
        var search=addRenderableWidget(new EditBox(font,x,y+31,288,20,Component.literal("搜索模型")));
        search.setMaxLength(Brain.MODEL_LENGTH);search.setValue(query);
        search.setHint(Component.literal("输入名称筛选模型"));setInitialFocus(search);
        search.setResponder(s->{
            query=s;String lower=s.strip().toLowerCase(Locale.ROOT);
            matches=lower.isEmpty()?all:all.stream().filter(id->id.toLowerCase(Locale.ROOT).contains(lower)).toList();
            page=0;renderChoices();
        });
        for(int i=0;i<rows.length;i++){
            final int row=i;
            rows[i]=addRenderableWidget(Button.builder(Component.empty(),b->{
                int index=page*rows.length+row;
                if(index<matches.size())parent.choose(matches.get(index));
            }).bounds(x,y+55+row*22,288,20).build());
        }
        back=addRenderableWidget(Button.builder(Component.literal("上一页"),b->{page--;renderChoices();}).bounds(x,y+183,85,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回设置"),b->onClose()).bounds(x+89,y+183,110,20).build());
        next=addRenderableWidget(Button.builder(Component.literal("下一页"),b->{page++;renderChoices();}).bounds(x+203,y+183,85,20).build());
        renderChoices();
    }
    private void renderChoices(){
        for(int i=0;i<rows.length;i++){
            int at=page*rows.length+i;
            var row=rows[i];row.visible=row.active=at<matches.size();
            if(!row.visible)continue;
            String id=matches.get(at),name=(id.equals(current)?"[当前]  ":"")+id;
            String status=parent.capability(id);
            if(!status.isBlank())name=(status.startsWith("JSON")?"[已验] ":"[复核] ")+name;
            row.setMessage(Component.literal(font.width(name)>274?font.plainSubstrByWidth(name,262)+"…":name));
            String hint=id.toLowerCase(Locale.ROOT).matches(".*(embedding|rerank|tts|whisper|image).*")?"名称提示可能不支持聊天":"聊天能力待单独验证";
            row.setTooltip(Tooltip.create(Component.literal(id+" · "+(status.isBlank()?hint:status))));
        }
        back.active=page>0;next.active=(page+1)*rows.length<matches.size();
    }
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2-104;
        g.centeredText(font,"已获取 "+all.size()+" 个模型  ·  点击选择",x,y,0xff82efca);
        g.centeredText(font,"列表可读，聊天权限可在选定后单独验证",x,y+15,0xffbacacc);
        if(matches.isEmpty())g.centeredText(font,"没有匹配的模型，请更换关键词",x,y+101,0xffffcb82);
        int pages=Math.max(1,(matches.size()+rows.length-1)/rows.length);
        g.centeredText(font,"匹配 "+matches.size()+" 个  ·  第 "+(page+1)+" / "+pages+" 页",x,y+168,0xff8ce5ff);
    }
}
