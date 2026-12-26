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
    private boolean confirm,pickupArmed,saved;
    private String warning="";
    private final BitSet unfinished=new BitSet(2401);
    private final BitSet lacking=new BitSet(2401);
    private final Map<Integer,String> gaps=new HashMap<>();
    private final Map<String,Integer> usable=new HashMap<>();
    private Button build;
    public void tick(){
        site.survey(minecraft);
        if(site.surveyed()&&!saved){
            saved=true;
            for(int i=0;i<site.pieces.size();i++)if(site.unfinished(i)){
                var c=site.design.cells().get(i);unfinished.set(c.z()*49+24+(site.data.mirror()?-c.x():c.x()));
            }
            for(var id:site.amounts.keySet())usable.put(id,Workshop.usable(minecraft,id));
            if(!minecraft.player.isCreative()){
                var available=new HashMap<>(usable);
                for(int i=0;i<site.pieces.size();i++)if(site.unfinished(i)){
                    var c=site.design.cells().get(i);
                    int col=c.z()*49+24+(site.data.mirror()?-c.x():c.x());
                    if(available.merge(c.block(),-1,Integer::sum)<0){
                        lacking.set(col);gaps.putIfAbsent(col,"缺 "+c.block()+" · "+site.pieces.get(i).pos().toShortString());
                    }
                }
                if(!lacking.isEmpty())warning="橙色缺料 "+lacking.cardinality()+" 列 · 悬停看首处坐标；暗色已完成";
            }
            site.saveShortage(minecraft);
        }
        if(build!=null){
            build.active=site.surveyed()&&!site.remaining.isEmpty()&&Sense.solo(minecraft)&&site.clear();
            if(site.complete&&build.active)build.setMessage(Component.literal("仅补空缺方块"));
        }
    }
    private void transform(boolean rotate){site.change(minecraft,rotate);minecraft.gui.setScreen(new PlanView(Site.latest));}
    PlanView(Site site){
        super(Component.literal("建筑蓝图"));this.site=site;
        site.resetSurvey();for(var c:site.design.cells())top[(site.data.mirror()?-c.x():c.x())+24][c.z()]=c;
        list=site.amounts.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed()).toList();
    }
    protected void init(){
        int x=width/2,y=height/2;
        if(!minecraft.player.isCreative()){
            addRenderableWidget(Button.builder(Component.literal("按清单备料"),b->{
                if(!site.clear()){warning="请先完成勘察并排除冲突";return;}
                if(!pickupArmed){pickupArmed=true;b.setMessage(Component.literal("确认取料"));warning="仅从登记出货箱取清单物资，每轮最多 36 批";return;}
                try{
                    var supply=new BuildSupply(minecraft,site);var task=new Mission(minecraft,"建筑备料");
                    task.direct(supply);onClose();Pilot.job=task;
                }catch(Exception e){warning=Objects.toString(e.getMessage(),"请先登记出货箱");}
            }).bounds(x-60,y-106,58,18).build());
            addRenderableWidget(Button.builder(Component.literal(site.useStairs?"临时阶梯 开":"临时阶梯 关"),b->{
                site.useStairs=!site.useStairs;b.setMessage(Component.literal(site.useStairs?"临时阶梯 开":"临时阶梯 关"));
                warning=site.useStairs?"允许用普通泥土搭临时阶梯，完工后尝试回收":"不会搭设临时阶梯";
            }).bounds(x+1,y-106,72,18).build());
        }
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
        build=addRenderableWidget(Button.builder(Component.literal(site.complete?"已完工":site.checked>0?"继续原址施工":"按此蓝图施工"),b->{onClose();Pilot.construct(minecraft,site);}).bounds(x+58,y+77,90,20).build());
        build.active=false;
        boolean fresh=!site.complete&&site.checked==0&&!site.hasPlaced();
        addRenderableWidget(Button.builder(Component.literal("旋转"),b->transform(true)).bounds(x-148,y-106,42,18).build()).active=fresh;
        addRenderableWidget(Button.builder(Component.literal("镜像"),b->transform(false)).bounds(x-104,y-106,42,18).build()).active=fresh;
        if(minecraft.player.isCreative())addRenderableWidget(Button.builder(Component.literal("撤销"),b->{
            if(!confirm){confirm=true;warning="仅撤回本次进世界后放置、未被改动的项目块";b.setMessage(Component.literal("确定撤销"));return;}
            var j=new Mission(minecraft,site.data.request());j.undo(minecraft,site);onClose();Pilot.job=j;
        }).bounds(x-60,y-106,58,18).build()).active=site.hasPlaced()&&minecraft.player.isCreative();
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
        
        String title=font.plainSubstrByWidth(site.dimensions()+(minecraft.player.isCreative()?"  ·  "+site.pieces.size()+" 块":""),minecraft.player.isCreative()?146:72);
        g.text(font,title,x+148-font.width(title),y-102,0xfff9d693);
        int start=site.data.mirror()?-site.maxX:site.minX;int w=site.maxX-site.minX+1,h=site.maxZ-site.minZ+1;
        int scale=Math.min(8,Math.min(132/w,116/h));
        g.fill(x-148,y-85,x-8,y+35,0xcc0e2023);
        for(int u=start;u<start+w;u++)for(int v=site.minZ;v<=site.maxZ;v++){
            var c=top[u+24][v];if(c==null)continue;
            int px=x-78-w*scale/2+(u-start)*scale,py=y-25-h*scale/2+(site.maxZ-v)*scale;
            int col=lacking.get(v*49+24+u)?0xffff793d:rgb(c.block());
            g.fill(px,py,px+scale,py+scale,col);
            if(saved&&!unfinished.get(v*49+24+u))g.fill(px,py,px+scale,py+scale,0xbb153237);
            if((u+v)%2==0)g.fill(px,py,px+scale,py+scale,0x13000000);
            if(mx>=px&&mx<px+scale&&my>=py&&my<py+scale)
                g.setTooltipForNextFrame(Component.literal(gaps.getOrDefault(v*49+24+u,BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:"+c.block())).getName().getString()+" · 高 "+(c.y()+1))),mx,my);
        }
        g.text(font,"材料  "+(page+1)+"/"+((list.size()+6)/7),x,y-83,0xffb2e8e1);
        for(int i=0;i<7 && page*7+i<list.size();i++){
            var a=list.get(page*7+i);int line=y-67+14*i;
            g.fill(x,line,x+6,line+7,rgb(a.getKey()));
            String label=BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:"+a.getKey())).getName().getString();
            int need=saved?site.remaining.getOrDefault(a.getKey(),0):a.getValue(),have=usable.getOrDefault(a.getKey(),0);
            String n=minecraft.player.isCreative()?String.valueOf(need):have+"/"+need;
            g.text(font,font.plainSubstrByWidth(label,Math.max(18,133-font.width(n))),x+9,line,0xffeeeae3);
            g.text(font,n,x+147-font.width(n),line,!minecraft.player.isCreative()&&have<need?0xffffaa86:0xff94e5ce);
            if(mx>=x&&mx<=x+147&&my>=line-1&&my<=line+11){
                var q=site.firstMissing.get(a.getKey());
                g.setTooltipForNextFrame(Component.literal(label+" · 余需 "+need+" / 总计 "+a.getValue()+(q==null?"":" · 首处 "+q.toShortString())),mx,my);
            }
        }
        String dir=switch(site.face){case NORTH->"北";case SOUTH->"南";case EAST->"东";default->"西";};
        g.centeredText(font,"入口基准 "+site.origin.toShortString()+"  ·  向"+dir+"延伸  ·  进度 "+site.checked+"/"+site.pieces.size(),x,y+43,0xfff2f3ee);
        g.centeredText(font,font.plainSubstrByWidth(warning.isBlank()?site.surveyLine():warning,290),x,y+59,0xffffd096);
    }
}
