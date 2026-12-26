package cn.craftpilot;

import java.util.*;
import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;

final class Cartography extends PilotScreen{
    record Marker(String dimension,String name,int x,int y,int z){
        BlockPos pos(){return new BlockPos(x,y,z);}
    }
    static String saveId="";
    static Path file;
    static boolean readOnly;
    static final Map<String,Marker> catalog=new TreeMap<>();
    static String dimension(Minecraft m){return m.level.dimension().identifier().toString();}
    static void enter(Minecraft m){
        var id=Journal.saveId(m);
        if(!id.equals(saveId)){
            catalog.clear();saveId=id;readOnly=false;
            file=Journal.HOME.resolve("maps").resolve(id+".json");
            if(Files.isRegularFile(file))try{
                if(Files.size(file)>1_200_000)throw new java.io.IOException();
                for(var v:Journal.JSON.fromJson(Files.readString(file),Marker[].class)){
                    if(v!=null&&v.name!=null&&v.dimension!=null&&catalog.size()<3072)catalog.put(v.dimension+"|"+v.name,v);
                }
            }catch(Exception e){readOnly=true;Pilot.LOG.warning("跨维度目录无法读取，已保留原件");}
        }
        String dim=dimension(m);
        catalog.values().removeIf(v->dim.equals(v.dimension));
        Atlas.data.places.forEach((name,v)->{
            if(v.block().isEmpty()&&!name.startsWith("禁区")&&!name.startsWith("危险"))
                catalog.put(dim+"|"+name,new Marker(dim,name,v.x(),v.y(),v.z()));
        });
        persist();
    }
    static void persist(){if(!readOnly&&file!=null)Journal.save(file,catalog.values().toArray());}
    static void note(Minecraft m,String name,BlockPos q){
        String dim=dimension(m);catalog.put(dim+"|"+name,new Marker(dim,name,q.getX(),q.getY(),q.getZ()));persist();
    }
    static void remove(Minecraft m,String name){if(catalog.remove(dimension(m)+"|"+name)!=null)persist();}
    private int x,y,page,scale=2;
    private boolean list;
    private String note="北朝上 · 绿色地表，蓝色地下，金色路标，红色危险";
    private List<Marker> rows=List.of();
    Cartography(){super(Component.literal("个人地图"));}
    void btn(int left,int top,int w,String name,Runnable action){
        var b=addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(name,w-6)),k->{
            try{action.run();}catch(Exception e){note=Objects.toString(e.getMessage(),"操作未完成");}
        }).bounds(x+left,y+top,w,20).build());
        b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(name)));
    }
    private void refresh(){clearWidgets();init();}
    @Override protected void init(){
        var a=Atlas.load(minecraft);x=width/2-148;y=height/2-105;
        btn(0,185,66,"返回",this::onClose);
        btn(70,185,102,list?"查看地图":"多维度路标",()->{list=!list;page=0;refresh();});
        if(list){
            String dim=dimension(minecraft);var here=minecraft.player.blockPosition();
            rows=catalog.values().stream().sorted(Comparator.comparing(Marker::name).thenComparing(Marker::dimension)).toList();
            int pages=Math.max(1,(rows.size()+5)/6);page=Math.min(page,pages-1);
            for(int i=0;i<6&&page*6+i<rows.size();i++){
                var v=rows.get(page*6+i);
                boolean local=dim.equals(v.dimension);
                String label=v.name+" · "+v.dimension.replace("minecraft:","")+" · "+(local?(int)Math.sqrt(here.distSqr(v.pos()))+" 格":"需切换维度")+" · "+v.pos().toShortString();
                btn(0,23+i*23,296,label,()->{
                    if(!local)throw new IllegalStateException("请先抵达 "+v.dimension+"，再选择同名路标");
                    var q=Atlas.at(minecraft,v.name);
                    if(!q.equals(v.pos())||Atlas.forbidden(q))throw new IllegalStateException("路标失效或超出允许区域");
                    var job=new Mission(minecraft,"返回路标");job.direct(new Atlas.Travel(q,0));minecraft.gui.setScreen(null);Pilot.job=job;
                });
            }
            btn(176,185,120,(page+1)+"/"+pages+"  下一页",()->{page=(page+1)%pages;refresh();});
            note=readOnly?"目录只读，原文件已保留":"同名按维度分列，仅在当前维度计算距离";
        }else{
            btn(179,23,117,"范围 "+(scale*160)+" 格",()->{scale=scale==8?1:scale*2;refresh();});
            btn(179,48,117,"边界 "+(a.radius==0?"关":a.radius+" 格"),()->{
                int r=switch(a.radius){case 0->32;case 32->64;case 64->128;case 128->256;default->0;};
                Atlas.fence(minecraft,r);refresh();note=r==0?"已清除探索边界":"以脚下为中心，限制本地导航与采矿";
            });
            btn(179,73,117,"手动行走记录 "+(Control.cfg.mapIdle?"开":"关"),()->{Control.cfg.mapIdle=!Control.cfg.mapIdle;Control.save();refresh();});
            btn(179,98,117,"复制本维路标",()->{
                var points=catalog.values().stream().filter(v->v.dimension.equals(dimension(minecraft))).limit(48).toList();
                minecraft.keyboardHandler.setClipboard(Journal.JSON.toJson(Map.of("version",1,"dimension",dimension(minecraft),"points",points)));
                note="已复制 "+points.size()+" 条路标，包含绝对坐标";
            });
            btn(176,185,120,"回到最近安全点",()->{
                var route=Recovery.exits(minecraft);
                if(route.isEmpty())throw new IllegalStateException("没有可复核的落脚点");Recovery.retreat(minecraft,route.getFirst());
            });
        }
    }
    private void draw(GuiGraphicsExtractor g,BlockPos p,int r,int color){
        int u=(p.getX()-minecraft.player.getBlockX())/scale,v=(p.getZ()-minecraft.player.getBlockZ())/scale;
        if(Math.abs(u)>80-r||Math.abs(v)>66-r)return;
        g.fill(x+83+u-r,y+91+v-r,x+84+u+r,y+92+v+r,color);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        g.text(font,"方舟 / 个人地图  ·  "+dimension(minecraft),x,y+3,0xff86efcb);
        if(!list){
            g.fill(x,y+23,x+167,y+160,0xeb10242a);
            for(int i=-60;i<=60;i+=20){
                g.fill(x+83+i,y+23,x+84+i,y+160,0x403f6e70);
                g.fill(x,y+91+i,x+167,y+92+i,0x403f6e70);
            }
            var data=Atlas.data;
            for(var q:data.visited.values())draw(g,q.pos(),Math.max(1,3/scale),q.block().equals("地表")?0xff4baf83:0xff609ac7);
            for(var q:data.trail)draw(g,q.pos(),1,0xffc2ffee);
            data.places.forEach((k,v)->draw(g,v.pos(),2,k.startsWith("禁区")||k.startsWith("危险")?0xfff37562:0xfff7d782));
            draw(g,minecraft.player.blockPosition(),2,0xffffffff);
            g.text(font,"已记录 "+data.visited.size()+" 个区域",x+179,y+128,0xffc8f1e4);
            g.text(font,"路标 "+data.places.size(),x+179,y+143,0xffc8f1e4);
        }
        g.text(font,font.plainSubstrByWidth(note,296),x,y+166,0xffefdbac);
    }
    @Override public void onClose(){minecraft.gui.setScreen(new Dashboard(1));}
}
