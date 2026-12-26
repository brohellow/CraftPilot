package cn.craftpilot;
import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import java.io.*;
import java.util.stream.*;
import java.util.zip.*;
import net.minecraft.nbt.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Imports passive solid geometry only. No block entities, commands, players, streams or absolute paths. */
final class BlueprintImport extends Screen {
    static final Path ROOT=Journal.HOME.resolve("imports");
    private final Map<String,String> mapping=new TreeMap<>();
    private int page;
    private List<Path> files=List.of();
    private Draft draft;
    private String note="读取本机 CraftPilotMemory/imports 下的 .schem 或 .nbt";
    private CompletableFuture<Draft> pending;
    private static final List<String> options=List.of("stone_bricks","cobblestone","oak_planks","glass","white_concrete","oak_log","spruce_planks","dark_oak_planks","quartz_block","sandstone","terracotta","bricks","sea_lantern","跳过");
    record Point(int x,int y,int z,String id,String axis){}
    record Draft(String title,List<Point> cells){}
    BlueprintImport(){super(Component.literal("导入结构蓝图"));}
    static void check(boolean pass){if(!pass)throw new IllegalArgumentException("尺寸、调色板或坐标无效");}
    static String normalize(String material){
        String v=material.split("\\[",2)[0].replaceFirst("^minecraft:","");
        if(!v.matches("[a-z0-9_:/.-]{1,100}"))throw new IllegalArgumentException("无效材料名称");return v;
    }
    static void add(List<Point> points,int x,int y,int z,String block){
        String id=normalize(block);if(Set.of("air","void_air","cave_air","structure_void").contains(id))return;
        check(points.size()<25000&&x>=0&&x<49&&z>=0&&z<49&&y>=0&&y<32);
        var axis=java.util.regex.Pattern.compile("(?:\\[|,)axis=([xyz])(?:,|\\])").matcher(block);
        points.add(new Point(x,y,z,id,axis.find()?axis.group(1):""));
    }
    static Draft load(Path p){
        try{
            if(!p.normalize().getParent().equals(ROOT)||Files.isSymbolicLink(p)||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.size(p)>4_000_000)
                throw new IllegalArgumentException("仅支持 4 MB 内的本地结构文件");
            var doc=NbtIo.readCompressed(p,NbtAccounter.create(16_000_000));
            var data=doc.getCompound("Schematic").orElse(doc);
            var points=new ArrayList<Point>();int width;
            if(data.contains("palette")&&data.contains("blocks")){
                var size=data.getListOrEmpty("size");width=size.getIntOr(0,-1);int h=size.getIntOr(1,-1),depth=size.getIntOr(2,-1);
                check(width>=1&&width<=49&&h>=1&&h<=32&&depth>=1&&depth<=49);
                var palette=data.getListOrEmpty("palette");var blocks=data.getListOrEmpty("blocks");
                check(!palette.isEmpty()&&palette.size()<=4096&&blocks.size()<=width*h*depth);
                for(int i=0;i<blocks.size();i++){
                    var entry=blocks.getCompoundOrEmpty(i);var pos=entry.getListOrEmpty("pos");
                    int n=entry.getIntOr("state",-1);check(n>=0&&n<palette.size());
                    int x=pos.getIntOr(0,-1),y=pos.getIntOr(1,-1),z=pos.getIntOr(2,-1);
                    check(x>=0&&x<width&&y>=0&&y<h&&z>=0&&z<depth);
                    var material=palette.getCompoundOrEmpty(n);
                    String axis=material.getCompoundOrEmpty("Properties").getStringOr("axis","");
                    add(points,x,y,z,material.getStringOr("Name","")+(axis.matches("[xyz]")?"[axis="+axis+"]":""));
                }
            }else{
                int version=data.getIntOr("Version",-1);check(version==2||version==3);
                width=data.getIntOr("Width",-1);int h=data.getIntOr("Height",-1),depth=data.getIntOr("Length",-1);
                check(width>=1&&width<=49&&h>=1&&h<=32&&depth>=1&&depth<=49);
                var section=version==3?data.getCompoundOrEmpty("Blocks"):data;
                var palette=section.getCompoundOrEmpty("Palette");check(palette.keySet().size()<=4096);
                var entries=new HashMap<Integer,String>();
                for(String name:palette.keySet()){
                    int bin=palette.getIntOr(name,-1);check(bin>=0&&entries.put(bin,name)==null);
                }
                byte[] raw=section.getByteArray(version==3?"Data":"BlockData").orElseThrow();int index=0;
                for(int i=0;i<width*h*depth;i++){
                    int n=0,shift=0,b;
                    do{check(index<raw.length&&shift<28);b=raw[index++]&255;n|=(b&127)<<shift;shift+=7;}while((b&128)!=0);
                    check(entries.containsKey(n));add(points,i%width,i/(width*depth),i/width%depth,entries.get(n));
                }
                check(index==raw.length);
            }
            check(!points.isEmpty());return new Draft(p.getFileName().toString(),points);
        }catch(Exception e){throw new IllegalStateException("仅读取 49×49×32 内的 Sponge v2/v3 或原版结构，最多 25000 块");}
    }
    static Design readCells(JsonObject root){
        var list=root.getAsJsonArray("cells");var cells=new ArrayList<Design.Cell>();var used=new BitSet(49*49*32);
        check(list.size()>0&&list.size()<=25000);
        for(var el:list){
            var a=el.getAsJsonArray();check(a.size()==4||a.size()==5);
            for(int i=0;i<3;i++)check(a.get(i).isJsonPrimitive()&&a.get(i).getAsJsonPrimitive().isNumber()&&a.get(i).getAsString().matches("-?[0-9]{1,2}"));
            int x=a.get(0).getAsInt(),y=a.get(1).getAsInt(),z=a.get(2).getAsInt();var id=normalize(a.get(3).getAsString());
            check(x>=-24&&x<=24&&z>=0&&z<=48&&y>=0&&y<32&&Design.allowed(id));
            int i=(y*49+z)*49+x+24;check(!used.get(i));used.set(i);String axis=a.size()==5?a.get(4).getAsString():"";
            check(axis.isEmpty()||axis.matches("[xyz]"));
            cells.add(new Design.Cell(x,y,z,id,axis.isEmpty()?"导入结构":"导入结构·"+axis));
        }
        cells.sort(Comparator.comparingInt(Design.Cell::y).thenComparingInt(Design.Cell::z).thenComparingInt(Design.Cell::x));
        return new Design("导入结构",List.copyOf(cells));
    }
    void open(){
        var root=new JsonObject();var list=new JsonArray();root.add("cells",list);
        int center=(draft.cells().stream().mapToInt(Point::x).max().orElseThrow()+draft.cells().stream().mapToInt(Point::x).min().orElseThrow())/2;
        for(var p:draft.cells()){
            String id=mapping.getOrDefault(p.id,p.id);if(id.equals("跳过"))continue;
            var a=new JsonArray();a.add(p.x-center);a.add(p.y);a.add(p.z);a.add(id);if(id.equals(p.id)&&!p.axis.isEmpty())a.add(p.axis);list.add(a);
        }
        var design=readCells(root);
        Site.preview(minecraft,"导入结构",root.toString(),design);
        minecraft.gui.setScreen(new PlanView(Site.latest));
    }
    void button(int x,int y,int w,String label,Runnable task){
        var b=addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(label,w-8)),v->{
            try{task.run();}catch(Exception e){note="无法预览，请检查坐标和材料，至少保留一个方块";}
        }).bounds(width/2-144+x,height/2+y,w,20).build());
        b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(label)));
    }
    protected void init(){
        button(0,78,69,"返回",this::onClose);
        if(pending!=null)return;
        if(draft==null){
            try{
                Files.createDirectories(ROOT);
                try(var stream=Files.list(ROOT)){
                    files=stream.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&p.getFileName().toString().matches("(?i).+\\.(nbt|schem)"))
                        .limit(128).sorted().toList();
                }
            }catch(IOException e){note="无法列出导入目录";return;}
            button(145,78,143,"复制导入目录",()->{minecraft.keyboardHandler.setClipboard(ROOT.toAbsolutePath().toString());note="目录已复制，放入文件后重新打开本页";});
        }else button(145,78,143,"确认替换并预览",this::open);
        int n=draft==null?files.size():mapping.size(),pages=Math.max(1,(n+4)/5);
        page=Math.min(page,pages-1);
        if(pages>1)button(73,78,70,(page+1)+"/"+pages+" 翻页",()->{page=(page+1)%pages;rebuildWidgets();});
        var keys=new ArrayList<>(mapping.keySet());
        for(int i=0;i<5&&i+page*5<n;i++){
            int row=i+page*5;
            if(draft==null){
                var path=files.get(row);
                button(0,-54+22*i,288,path.getFileName().toString(),()->{pending=CompletableFuture.supplyAsync(()->load(path));note="读取结构中";rebuildWidgets();});
            }else{
                String id=keys.get(row);
                button(0,-54+22*i,288,id+" → "+mapping.get(id),()->{mapping.put(id,options.get((options.indexOf(mapping.get(id))+1)%options.size()));rebuildWidgets();});
            }
        }
    }
    public void tick(){
        if(pending==null||!pending.isDone())return;
        try{
            draft=pending.join();page=0;
            for(var p:draft.cells())if(!Design.allowed(p.id))mapping.putIfAbsent(p.id,"跳过");
            note=mapping.isEmpty()?"材料均受支持，保留柱体轴向":"点击各行选择替代品，未知材料默认跳过";
        }catch(Exception e){note="文件不兼容或过大 · 49×49×32 以内，最多 25000 块";}
        pending=null;rebuildWidgets();
    }
    public void onClose(){if(pending!=null)pending.cancel(true);minecraft.gui.setScreen(new Dashboard(17));}
    public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float t){
        super.extractRenderState(g,x,y,t);int u=width/2,v=height/2;
        g.centeredText(font,draft==null?"导入原版结构或 Sponge 蓝图 · "+files.size()+" 个文件":"结构 "+draft.cells.size()+" 块 · "+mapping.size()+" 种材料需确认",u,v-96,0xff87f2d0);
        g.centeredText(font,"保留柱体轴向 · 忽略实体、容器内容和其余状态",u,v-77,0xffffd08d);
        g.centeredText(font,font.plainSubstrByWidth(note,288),u,v+59,0xffc3f6ee);
    }
}
