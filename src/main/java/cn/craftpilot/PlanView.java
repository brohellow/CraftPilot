package cn.craftpilot;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/** Read the compiled cells directly, so the preview and bill of materials match the build. */
final class PlanView extends Screen {
    private final Site site;
    private final Design.Cell[][] top=new Design.Cell[49][49];
    private final List<Map.Entry<String,Integer>> list;
    private int page;
    PlanView(Site site){
        super(Component.literal("建筑蓝图"));this.site=site;
        for(var c:site.design.cells())top[c.x()+24][c.z()]=c;
        list=site.amounts.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed()).toList();
    }
    protected void init(){
        int x=width/2,y=height/2;
        addRenderableWidget(Button.builder(Component.literal("返回"),b->minecraft.gui.setScreen(new Panel())).bounds(x-148,y+77,36,20).build());
        addRenderableWidget(Button.builder(Component.literal("材料翻页"),b->{page=(page+1)%((list.size()+6)/7);}).bounds(x-109,y+77,52,20).build()).active=list.size()>7;
        addRenderableWidget(Button.builder(Component.literal("重新选址"),b->{
            Site.preview(minecraft,site.data.request(),site.data.raw(),site.design);
            minecraft.gui.setScreen(new PlanView(Site.latest));
        }).bounds(x+1,y+77,54,20).build()).active=site.checked==0&&!site.complete;
        addRenderableWidget(Button.builder(Component.literal("历史蓝图"),b->{
            var older=Site.previous(minecraft,site);
            if(older==site)b.setMessage(Component.literal("暂无其他"));
            else minecraft.gui.setScreen(new PlanView(older));
        }).bounds(x-54,y+77,52,20).build());
        var build=addRenderableWidget(Button.builder(Component.literal(site.complete?"已完工":site.checked>0?"继续原址施工":"按此蓝图施工"),b->{onClose();Pilot.construct(minecraft,site);}).bounds(x+58,y+77,90,20).build());
        build.active=!site.complete&&minecraft.player.isCreative()&&Sense.solo(minecraft);
    }
    private static int rgb(String id){
        if(id.contains("gold")||id.contains("yellow"))return 0xffffce4a;
        if(id.contains("red"))return 0xffcc4741;
        if(id.contains("blue")||id.contains("prismarine")||id.contains("glass"))return 0xff559fd5;
        if(id.contains("stone")||id.contains("andesite"))return 0xff989da1;
        if(id.contains("green")||id.contains("moss"))return 0xff76a569;
        if(id.contains("planks")||id.contains("copper"))return 0xffc58c5b;
        if(id.contains("black")||id.contains("deepslate"))return 0xff4c5364;
        return 0xffefe2ce;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2;
        g.text(font,font.plainSubstrByWidth(site.design.title(),155),x-148,y-102,0xff96f2dc);
        g.text(font,site.dimensions()+"  ·  "+site.pieces.size()+" 块",x+148-font.width(site.dimensions()+"  ·  "+site.pieces.size()+" 块"),y-102,0xfff9d693);
        int w=site.maxX-site.minX+1,h=site.maxZ-site.minZ+1;
        int scale=Math.min(8,Math.min(132/w,116/h));
        g.fill(x-148,y-85,x-8,y+35,0xcc0e2023);
        for(int u=site.minX;u<=site.maxX;u++)for(int v=site.minZ;v<=site.maxZ;v++){
            var c=top[u+24][v];if(c==null)continue;
            int px=x-78-w*scale/2+(u-site.minX)*scale,py=y-25-h*scale/2+(site.maxZ-v)*scale;
            int col=rgb(c.block());
            g.fill(px,py,px+scale,py+scale,col);
            if((u+v)%2==0)g.fill(px,py,px+scale,py+scale,0x13000000);
            if(mx>=px&&mx<px+scale&&my>=py&&my<py+scale)
                g.setTooltipForNextFrame(Component.literal(BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:"+c.block())).getName().getString()+" · 高 "+(c.y()+1)),mx,my);
        }
        g.text(font,"材料  "+(page+1)+"/"+((list.size()+6)/7),x,y-83,0xffb2e8e1);
        for(int i=0;i<7 && page*7+i<list.size();i++){
            var a=list.get(page*7+i);int line=y-67+14*i;
            g.fill(x,line,x+6,line+7,rgb(a.getKey()));
            String label=BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:"+a.getKey())).getName().getString();
            g.text(font,font.plainSubstrByWidth(label,106),x+9,line,0xffeeeae3);
            String n=a.getValue().toString();g.text(font,n,x+147-font.width(n),line,0xffffdf9b);
        }
        String dir=switch(site.face){case NORTH->"北";case SOUTH->"南";case EAST->"东";default->"西";};
        g.centeredText(font,"入口基准 "+site.origin.toShortString()+"  ·  向"+dir+"延伸  ·  进度 "+site.checked+"/"+site.pieces.size(),x,y+43,0xfff2f3ee);
        g.centeredText(font,"单人创造批量放置，仅填空气。J 暂停，已建部分保留。",x,y+59,0xffffd096);
    }
}
