package cn.craftpilot;

import com.google.gson.*;
import java.util.*;

/** A bounded composition language. The model selects the plan, never Minecraft commands. */
public record Design(String title, List<Cell> cells) {
    public record Cell(int x,int y,int z,String block,String stage) {}
    public static String prompt() {
        return """
            你是 Minecraft 建筑师，把用户要求设计成可施工的建筑群。只输出 JSON，禁止命令、说明和代码围栏。
            顶层 {"title":"中文建筑名","wall":"red_concrete","roof":"yellow_concrete","trim":"gold_block","parts":[{"type":"hall","x":0,"z":25,"w":15,"d":11,"h":6}]}。
            parts 1至12个，各组件可覆盖 wall、roof、trim。所有组件都从地面开始。每个组件的 x,z 是中心坐标，x 向右，z 从入口向后院增加。地块 x=-24..24，z=0..48。w,d 是占地宽和深（奇数3至31，含屋檐），h 是墙高3至15。房间宽深最少7。相邻建筑边缘至少隔2格，不要把多个建筑堆在同一点。可选 y 从0起表示垫高，悬空结构需下方支撑。
            type 只允许以下英语词。hall 中式重檐大殿，gate 通透门楼，pavilion 敞亭，house 斜屋顶房屋，tower 尖顶塔楼，dome 圆顶大厅，room 现代平顶房间，wall 有垛口的直墙（宽或深取1），arcade 柱廊，bridge 拱桥（沿较长方向），plaza 铺地，garden 花园，pool 蓝色镜池，box 实心长方体（可用1格宽深高），pillar 方柱。地面铺地可与建筑叠加。
            材料只能用 red_concrete, yellow_concrete, white_concrete, black_concrete, blue_concrete, cyan_concrete, orange_concrete, light_blue_concrete, red_terracotta, terracotta, sandstone, stone_bricks, cobblestone, deepslate_tiles, quartz_block, gold_block, dark_oak_planks, oak_planks, spruce_planks, copper_block, prismarine_bricks, glass, tinted_glass, sea_lantern。
            严格满足用户指定颜色、数量、布局与用途。皇宫需要中轴主殿、独立的入口门楼、左右对称配殿和庭院，红墙金顶，主殿大于配殿。多栋建筑时主殿宜宽17深13墙高7、配殿宽9深9墙高4，门楼深至少5；院落用plaza，避免围墙挡住门口。其他类型按其用途自由发挥，切勿一律套用皇宫设计。若只有单栋建筑，请让入口朝向 z 减小方向。不要添加用户没有要求的围墙。只给出紧凑的 JSON。
            """;
    }

    private static final Set<String> MATERIALS=Set.of(
        "stone","dirt","granite","diorite","andesite","deepslate","cobbled_deepslate","blackstone","basalt","polished_basalt","polished_blackstone","polished_granite","polished_diorite",
        "birch_planks","mangrove_planks","acacia_planks","cherry_planks","jungle_planks","pale_oak_planks","bamboo_planks","warped_planks","crimson_planks",
        "oak_log","spruce_log","dark_oak_log","jungle_log","birch_log","acacia_log","mangrove_log","cherry_log","pale_oak_log",
        "red_concrete","yellow_concrete","white_concrete","black_concrete","blue_concrete","cyan_concrete",
        "orange_concrete","light_blue_concrete","red_terracotta","terracotta","sandstone","stone_bricks",
        "cobblestone","deepslate_tiles","quartz_block","gold_block","dark_oak_planks","oak_planks",
        "spruce_planks","copper_block","prismarine_bricks","glass","tinted_glass","sea_lantern",
        "smooth_stone","polished_andesite","light_blue_stained_glass","green_concrete","lime_concrete",
        "brown_concrete","gray_concrete","light_gray_concrete","pink_concrete","purple_concrete","white_terracotta",
        "bricks","moss_block","iron_block","red_nether_bricks","chiseled_stone_bricks","smooth_quartz");
    private static final Set<String> KINDS=Set.of("hall","house","dome","tower","pavilion","gate","room",
        "wall","pillar","arcade","bridge","plaza","garden","pool","box");
    private static final Set<String> SMALL=Set.of("box","pillar","wall","bridge","garden","pool","plaza","arcade");
    private static final Set<String> GROUND=Set.of("garden","pool","plaza");
    private static final String BASE="地基与铺装", BODY="墙体与梁柱", ROOF="屋顶与檐口", LIGHT="采光与饰面";
    private static final Gson JSON=new GsonBuilder().setStrictness(Strictness.STRICT).create();
    public static boolean allowed(String name){return name!=null && MATERIALS.contains(name);}
    private static void require(boolean good,String why){if(!good)throw new IllegalArgumentException(why);}
    private static String str(JsonObject o,String k,String fallback) {
        if(!o.has(k)) return fallback;
        var v=o.get(k);
        require(v.isJsonPrimitive()&&v.getAsJsonPrimitive().isString(),"文本字段无效 "+k);
        return v.getAsString().strip();
    }
    private static String material(JsonObject o,String k,String fallback) {
        String result=str(o,k,fallback);
        if(result.startsWith("minecraft:"))result=result.substring(10);
        require(allowed(result),"不支持的建筑材料 "+k);
        return result;
    }
    private static int number(JsonObject o,String k,int min,int max,int fallback) {
        if(!o.has(k))return fallback;
        var n=o.get(k);
        require(n.isJsonPrimitive() && n.getAsJsonPrimitive().isNumber() && n.getAsString().matches("-?[0-9]{1,3}"),"数值字段无效 "+k);
        int v=n.getAsInt();
        require(v>=min&&v<=max,"建筑尺寸超限 "+k);
        return v;
    }
    private record Paint(String wall,String roof,String trim) {
        Paint override(JsonObject o){return new Paint(material(o,"wall",wall),material(o,"roof",roof),material(o,"trim",trim));}
    }
    private record Part(String kind,int x,int y,int z,int a,int b,int h,Paint paint) {
        boolean conflicts(Part p) {
            return y==p.y && Math.abs(x-p.x)<=a+p.a+1 && Math.abs(z-p.z)<=b+p.b+1;
        }
        Part fit(List<Part> occupied) {
            // Move a colliding footprint to the closest clear patch, preserving the front axis when possible.
            int score=Integer.MAX_VALUE;
            Part best=null;
            for(int cx=-24+a;cx<=24-a;cx++)for(int cz=b;cz<=48-b;cz++){
                int distance=(cx-x)*(cx-x)*(x==0?3:1)+(cz-z)*(cz-z)*(x==0?1:3);
                if(distance>=score)continue;
                var candidate=new Part(kind,cx,y,cz,a,b,h,paint);
                if(!SMALL.contains(kind)&&occupied.stream().anyMatch(candidate::conflicts))continue;
                best=candidate;score=distance;
            }
            require(best!=null,"建筑布局太密，请缩小单体或减少数量");
            return best;
        }
    }
    public static Design parse(String raw) {
        require(raw!=null && raw.length()<=32768,"蓝图文本过长或为空");
        try{
            var root=JSON.fromJson(raw.strip().replaceFirst("^\\x60{3}(?:json)?\\s*","").replaceFirst("\\s*\\x60{3}$",""),JsonObject.class);
            if(root!=null&&root.has("cells"))return BlueprintImport.readCells(root);
            require(root!=null && root.has("parts") && root.get("parts").isJsonArray(),"蓝图缺少 parts");
            String title=str(root,"title","未命名建筑").replaceAll("[\\p{Cc}\\p{Cf}§]","");
            require(!title.isBlank() && title.length()<=64,"建筑名称不合法");
            var paint=new Paint("stone_bricks","deepslate_tiles","quartz_block").override(root);
            var parts=root.getAsJsonArray("parts");
            require(parts.size()>0 && parts.size()<=12,"蓝图需包含 1 至 12 个组件");
            var occupied=new ArrayList<Part>();
            var all=new ArrayList<Part>();
            for(var item:parts){
                var o=item.getAsJsonObject();
                String kind=str(o,"type","");
                require(KINDS.contains(kind),"蓝图中有未知建筑组件");
                int min=SMALL.contains(kind)?1:kind.equals("gate")?5:7;
                int w=number(o,"w",1,49,kind.equals("pillar")?1:9);
                int d=number(o,"d",1,49,kind.equals("pillar")||kind.equals("wall")?1:9);
                int a=Math.max(min,w)/2,b=Math.max(min,d)/2;
                int h=number(o,"h",1,31,5);
                if(!SMALL.contains(kind))h=Math.max(3,h);
                Part p=new Part(kind,number(o,"x",-24,24,0),number(o,"y",0,31,0),
                    number(o,"z",0,48,24),a,b,h,paint.override(o)).fit(occupied);
                if(!SMALL.contains(kind))occupied.add(p);
                all.add(p);
            }
            // Keep a lone courtyard on the axis of aligned gates and halls. A model may describe
            // paving by its front corner even though the rest of the design uses centre points.
            var gate=occupied.stream().filter(p->p.kind.equals("gate")).findFirst().orElse(null);
            if(gate!=null && all.stream().filter(p->p.kind.equals("plaza")).count()==1){
                var main=occupied.stream().filter(p->p.kind.equals("hall") && p.x==gate.x && p.z>gate.z)
                    .max(Comparator.comparingInt(p->p.a*p.b)).orElse(null);
                if(main!=null)all.replaceAll(p->p.kind.equals("plaza")&&p.y==0?
                    new Part(p.kind,gate.x,0,(gate.z+main.z)/2,p.a,p.b,p.h,p.paint).fit(List.of()):p);
            }
            var out=new Grid();
            // Ground ornaments never obstruct a doorway, even if the model overlaps a plaza with a building.
            for(Part p:all)if(GROUND.contains(p.kind))out.draw(p);
            for(Part p:all)if(!GROUND.contains(p.kind)){
                if(!SMALL.contains(p.kind))out.clearPlanting(p);
                out.draw(p);
            }
            require(!out.cells.isEmpty(),"蓝图没有可放置的方块");
            var result=out.cells.values().stream().sorted(Comparator.comparingInt(Cell::y)
                .thenComparingInt(Cell::z).thenComparingInt(Cell::x)).toList();
            return new Design(title,result);
        }catch(JsonParseException|IllegalStateException|ClassCastException|NullPointerException ex){
            throw new IllegalArgumentException("建筑方案 JSON 格式无效",ex);
        }
    }

    private static final class Grid {
        final Map<Integer,Cell> cells=new HashMap<>();
        Part p;
        private int id(int x,int y,int z){return (y*49+z)*49+x+24;}
        private void put(int x,int y,int z,String block,String stage) {
            x+=p.x;y+=p.y;z+=p.z;
            require(x>=-24&&x<=24&&z>=0&&z<=48&&y>=0&&y<32,"建筑超出 49×49×32，请降低高度或规模");
            require(allowed(block),"蓝图材料不可用");
            cells.put(id(x,y,z),new Cell(x,y,z,block,stage));
            require(cells.size()<=25000,"蓝图超过 25000 个方块，请分区设计");
        }
        void clearPlanting(Part part){
            cells.values().removeIf(c->c.y>part.y && c.y<=part.y+2 && c.stage.equals(BASE)
                && Math.abs(c.x-part.x)<=part.a && Math.abs(c.z-part.z)<=part.b);
        }
        void draw(Part part) {
            p=part;
            for(int x=-p.a;x<=p.a;x++)for(int z=-p.b;z<=p.b;z++){
                switch(p.kind){
                    case "garden","plaza","pool" -> ground(x,z);
                    case "wall","pillar","box" -> solid(x,z);
                    case "bridge","arcade" -> corridor(x,z);
                    case "dome" -> dome(x,z);
                    default -> building(x,z);
                }
            }
        }
        private void ground(int x,int z){
            int i=Math.abs(x),j=Math.abs(z);
            boolean edge=i==p.a||j==p.b;
            String stone=edge?"polished_andesite":(i%5==0&&j%5==0)?"chiseled_stone_bricks":"smooth_stone";
            if(p.kind.equals("pool")){
                put(x,0,z,edge?"quartz_block":(i+j)%5==0?"sea_lantern":"light_blue_stained_glass",BASE);
            }else if(p.kind.equals("garden")&&!edge&&i>=2&&j>=2){
                put(x,0,z,"moss_block",BASE);
                if(i==p.a-1||j==p.b-1)put(x,1,z,(i+j)%7==0?"sea_lantern":"green_concrete",BASE);
            }else put(x,0,z,stone,BASE);
        }
        private void solid(int x,int z) {
            int along=p.a>=p.b?x:z;
            boolean wall=p.kind.equals("wall");
            boolean arch=wall && Math.max(p.a,p.b)>=4 && Math.abs(along)<=1;
            for(int y=0;y<p.h;y++){
                if(arch&&y<Math.min(p.h-1,3))continue;
                String b=p.kind.equals("box")?p.paint.wall:y==0||y==p.h-1?p.paint.trim:p.paint.wall;
                put(x,y,z,b,y==0?BASE:BODY);
            }
            if(wall&&Math.abs(along)%2==0)put(x,p.h,z,p.paint.roof,ROOF);
        }
        private void corridor(int x,int z) {
            boolean xx=p.a>=p.b;
            int u=Math.abs(xx?x:z),v=Math.abs(xx?z:x),r=Math.max(p.a,p.b),s=Math.min(p.a,p.b);
            boolean bridge=p.kind.equals("bridge");
            int y=bridge?Math.min(Math.min(p.h,4),(r-u)/2):0;
            put(x,y,z,"stone_bricks",BASE);
            boolean side=v==s&&s>0,post=side&&((r-u)%4==0||u==0);
            if(bridge){
                if(side)put(x,y+1,z,post?p.paint.trim:p.paint.wall,BODY);
                if(post)for(int i=0;i<y;i++)put(x,i,z,p.paint.wall,BODY);
            }else{
                if(post)for(int i=1;i<=p.h;i++)put(x,i,z,i==p.h?p.paint.trim:p.paint.wall,BODY);
                put(x,Math.max(3,p.h+1)+(s-v)/2,z,v==0?p.paint.trim:p.paint.roof,ROOF);
            }
        }
        private void dome(int x,int z) {
            int i=Math.abs(x),j=Math.abs(z);
            double rx=p.a+0.2,rz=p.b+0.2;
            double r2=x*x/(rx*rx)+z*z/(rz*rz);
            if(r2>1)return;
            boolean rim=(i+1)*(i+1)/(rx*rx)+(j+1)*(j+1)/(rz*rz)>1;
            put(x,0,z,rim?"stone_bricks":"smooth_quartz",BASE);
            if(rim)for(int y=1;y<=p.h;y++){
                if(z<0&&i<=1&&y<=Math.min(p.h-1,4))continue;
                boolean rib=i<=1||j<=1||Math.abs(i-j)<=1;
                String b=y==p.h?p.paint.trim:(!rib && y>=2 && y<=p.h-2)?"light_blue_stained_glass":p.paint.wall;
                put(x,y,z,b,BODY);
            }
            int radius=Math.min(p.a,p.b);
            int top=(int)Math.round(radius*Math.sqrt(1-r2));
            double nextR=Math.max((i+1)*(i+1)/(rx*rx)+j*j/(rz*rz),i*i/(rx*rx)+(j+1)*(j+1)/(rz*rz));
            int under=(int)Math.round(radius*Math.sqrt(Math.max(0,1-nextR)));
            for(int y=under;y<=top;y++)put(x,p.h+1+y,z,i==0||j==0?p.paint.trim:p.paint.roof,ROOF);
            if(i+j==0)put(0,p.h+2+top,0,"sea_lantern",LIGHT);
        }
        private void building(int x,int z) {
            int i=Math.abs(x),j=Math.abs(z),a=p.a,b=p.b,h=p.h;
            boolean palace=p.kind.equals("hall")||p.kind.equals("gate")||p.kind.equals("pavilion");
            boolean gate=p.kind.equals("gate"),open=p.kind.equals("pavilion"),tower=p.kind.equals("tower");
            boolean modern=p.kind.equals("room");
            boolean perimeter=i==a||j==b;
            boolean line=i==a-1&&j<b || j==b-1&&i<a;
            boolean front=j==b-1&&i<a;
            boolean door=front && (z<0||gate||palace) && i<=(a>=5||gate?1:0);
            boolean beam=front?i==a-1||((a-1-i)%4==0&&i>1):j==b-1||((b-1-j)%4==0&&j>1);
            put(x,0,z,perimeter?"stone_bricks":palace?"smooth_quartz":"oak_planks",BASE);
            for(int y=1;y<=h;y++){
                if(line){
                    if(door && y<=Math.min(h-1,4))continue;
                    if((open||gate) && !beam && y<h)continue;
                    boolean window=!beam && !door && y>=2 && y<h && (tower?y%4==2:(modern||y<h-1||h==3));
                    String mat=y==h?p.paint.trim:window?(modern?"light_blue_stained_glass":"glass"):p.paint.wall;
                    if(!palace && beam && !modern)mat=p.paint.trim;
                    if(tower&&y%5==0)mat=p.paint.trim;
                    put(x,y,z,mat,window?LIGHT:BODY);
                }else if(palace&&j==b&&i>1&&(a-1-i)%4==0&&i<a){
                    put(x,y,z,y==1||y==h?p.paint.trim:p.paint.wall,BODY);
                }
            }
            if(palace&&j==b&&i==2&&h>=4)put(x,h-1,z,"sea_lantern",LIGHT);
            if(i==0&&j==0 && h>=4){
                // Anchor the lamp to a ceiling beam. This also keeps open pavilions traversable.
                for(int u=1-a;u<a;u++)put(u,h,0,p.paint.trim,BODY);
                put(x,h-1,z,"sea_lantern",LIGHT);
            }
            if(modern){
                put(x,h+1,z,perimeter?p.paint.trim:p.paint.roof,ROOF);
                return;
            }
            int inset=Math.min(a-i,b-j);
            if(palace){
                // Horizontal eaves, a recessed clerestory and raised corners give each hall a distinct silhouette.
                int tier=Math.min(a,b)>=5&&h>=5?2:0;
                if(tier>0&&inset<=2){
                    put(x,h+1+inset/2,z,inset==0?p.paint.trim:p.paint.roof,ROOF);
                    if(inset==2)put(x,h+3,z,(i+j)%3==0?"glass":p.paint.wall,BODY);
                }
                if(tier>0&&inset==0){
                    if(i==a&&j==b)put(x,h+2,z,p.paint.trim,ROOF);
                    return;
                }
                int lift=tier==0?0:3;
                int slope=inset-(tier==0?0:1);
                int roofY=h+1+lift+slope;
                boolean ridge=inset==Math.min(a,b);
                if(slope>0)put(x,roofY-1,z,p.paint.roof,ROOF);
                put(x,roofY,z,ridge||slope==0?p.paint.trim:p.paint.roof,ROOF);
                if(i==a-(tier==0?0:1)&&j==b-(tier==0?0:1))put(x,roofY+1,z,p.paint.trim,ROOF);
                if(ridge && ((a>=b && i==a-b)||(b>a&&j==b-a)))put(x,roofY+1,z,p.paint.trim,ROOF);
            }else if(tower){
                for(int y=0;y<(inset==Math.min(a,b)?1:2);y++)
                    put(x,h+1+inset*2+y,z,inset==0||inset==Math.min(a,b)?p.paint.trim:p.paint.roof,ROOF);
            }else{
                int slope=Math.min(a,b)-(a<=b?i:j);
                boolean gable=a<=b?j==b-1:i==a-1;
                if(gable)for(int t=1;t<=slope;t++)put(x,h+t,z,p.paint.wall,BODY);
                put(x,h+1+slope,z,slope==0||slope==Math.min(a,b)?p.paint.trim:p.paint.roof,ROOF);
            }
        }
    }
}
