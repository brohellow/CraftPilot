package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;
import static net.minecraft.world.level.block.Blocks.*;

final class Machines extends Screen {
    static final String[] NAMES={"拨杆照明","踏板自动门","延时灯","物品输送","双炉组","竹子收获单元","室内工作区","石砖步道","收集观察区","单通道过滤仓","暗室与经验收集口"};
    static final String[] HELP={"操作拨杆，观察末端红石灯","踩压力板，单扇铁门开启","按石按钮，两级中继器延时","上桶投料，下桶收货","顶桶原料，侧桶燃料，底桶成品","观察者检测第三节，活塞收割，前排漏斗收集","留出正面通道，侧置光源和储物桶","在平坦地面铺设两格宽步道","带照明的护栏与物品收集口，不生成生物","先在过滤漏斗放41个目标与4格各1个占位品，再试投","仅独立沙盒 · 退至 24 格外等待自然生成，手动击杀"};
    record Part(int x,int y,int z,BlockState state){}
    final List<Part> parts=new ArrayList<>();int kind,rotate;BlockPos origin;Direction face;
    String note="",bounds="",detail="";
    String port(Part p){
        return switch(kind){
            case 0,2->p.z==0&&p.y==1?"输入":p.z==4&&p.y==1?"输出":"";
            case 1->p.state.is(IRON_DOOR)?"输出":"输入";
            case 3->p.y==2?"输入":p.y==0?"输出":"";
            case 4->p.state.is(BARREL)?(p.y==4?"原料输入":p.y==3?"燃料输入":"成品输出"):"";
            case 5->p.state.is(OBSERVER)?"检测输入":p.state.is(BARREL)?"竹子输出":"";
            case 9->p.state.is(BARREL)?(p.y==5?"输入":p.y==4?"旁路输出":"命中输出"):"";
            default->"";
        };
    }
    boolean access(BlockPos base){
        var start=minecraft.player.blockPosition();var grid=new Navigator.Terrain(minecraft.level);
        var seen=new HashSet<BlockPos>();var queue=new ArrayDeque<BlockPos>();queue.add(start);
        var entrance=base.relative(face,-1);
        while(!queue.isEmpty()&&seen.size()<128){
            var q=queue.removeFirst();if(!seen.add(q))continue;
            if(q.equals(entrance))return true;
            for(var dir:Direction.Plane.HORIZONTAL){
                var v=q.relative(dir);
                if(seen.contains(v)||start.distSqr(v)>121||!grid.stand(v))continue;
                if(v.equals(base.relative(face.getClockWise()))||v.equals(base.relative(face.getCounterClockWise()))
                    ||v.equals(base.relative(face).relative(face.getClockWise()))||v.equals(base.relative(face).relative(face.getCounterClockWise())))continue;
                queue.add(v);
            }
        }
        return false;
    }
    Button build;int blocked,fill,cut,protectedCount;boolean armed;
    final Map<String,Integer> bill=new TreeMap<>();
    final Set<BlockPos> conflicts=new HashSet<>();
    boolean sandbox(){return Boolean.getBoolean("pilot.sandbox")&&minecraft.gameDirectory.getName().startsWith("pilot-sandbox-");}
    boolean room(BlockPos base){
        var w=minecraft.level;var grid=new Navigator.Terrain(w);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=2;z++){
            var q=base.relative(face,z).relative(face.getClockWise(),x);
            if(!grid.stand(q)||!w.getBlockState(q).isAir()||!w.getBlockState(q.above()).isAir()||Atlas.forbidden(q)
                ||!w.getEntities(minecraft.player,new net.minecraft.world.phys.AABB(q).expandTowards(0,1,0),e->e.isAlive()).isEmpty())return false;
            for(var d:Direction.Plane.HORIZONTAL){
                var block=w.getBlockState(q.relative(d)).getBlock();
                if(block instanceof DoorBlock||block instanceof TrapDoorBlock||block instanceof FenceGateBlock)return false;
            }
        }
        return true;
    }
    boolean findRoom(){
        var here=minecraft.player.blockPosition();
        for(int ahead=2;ahead<=7;ahead++)for(int side:new int[]{0,1,-1,2,-2,3,-3}){
            var candidate=here.relative(minecraft.player.getDirection(),ahead).relative(face.getClockWise(),side);
            if(room(candidate)&&access(candidate)){origin=candidate;return true;}
        }
        return false;
    }
    Machines(){super(Component.literal("设施预览"));}
    BlockPos at(Part p){return origin.relative(face.getClockWise(),p.x).relative(face,p.z).above(p.y);}
    void add(int x,int y,int z,Block b){add(x,y,z,b.defaultBlockState());}
    void add(int x,int y,int z,BlockState b){parts.add(new Part(x,y,z,b));}
    void hopper(int x,int y,int z,Direction d){add(x,y,z,HOPPER.defaultBlockState().setValue(HopperBlock.FACING,d));}
    void design(){
        parts.clear();bill.clear();conflicts.clear();blocked=fill=cut=protectedCount=0;face=minecraft.player.getDirection();for(int i=0;i<rotate;i++)face=face.getClockWise();
        origin=minecraft.player.blockPosition().relative(minecraft.player.getDirection(),6);
        var left=face.getCounterClockWise();
        switch(kind){
            case 0,2->{
                for(int z=0;z<5;z++)add(0,0,z,STONE_BRICKS);
                add(0,1,0,(kind==0?LEVER:STONE_BUTTON).defaultBlockState().setValue(ATTACH_FACE,AttachFace.FLOOR));
                for(int z=1;z<4;z++)add(0,1,z,kind==2&&z<=2?REPEATER.defaultBlockState().setValue(HORIZONTAL_FACING,face.getOpposite()).setValue(DELAY,4):REDSTONE_WIRE.defaultBlockState());
                add(0,1,4,REDSTONE_LAMP);
            }
            case 1->{
                add(0,0,0,STONE_PRESSURE_PLATE);
                var door=IRON_DOOR.defaultBlockState().setValue(HORIZONTAL_FACING,face);add(0,0,1,door);add(0,1,1,door.setValue(DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER));add(0,0,2,STONE_PRESSURE_PLATE);
            }
            case 3->{add(0,0,0,BARREL);hopper(0,1,0,Direction.DOWN);add(0,2,0,BARREL);}
            case 4->{
                for(int x:new int[]{-2,1}){
                    add(x,0,0,BARREL);hopper(x,1,0,Direction.DOWN);add(x,2,0,FURNACE.defaultBlockState().setValue(HORIZONTAL_FACING,face.getOpposite()));
                    hopper(x,3,0,Direction.DOWN);add(x,4,0,BARREL);hopper(x+1,2,0,left);add(x+1,3,0,BARREL);
                }
            }
            case 5->{
                add(0,0,0,BARREL);hopper(0,1,0,Direction.DOWN);add(0,0,1,DIRT);add(0,1,1,BAMBOO_SAPLING);
                add(0,0,2,STONE);add(0,1,2,STONE);add(0,2,2,PISTON.defaultBlockState().setValue(FACING,face.getOpposite()));
                add(0,3,2,OBSERVER.defaultBlockState().setValue(FACING,face.getOpposite()));add(0,2,3,STONE);add(0,3,3,REDSTONE_WIRE);
                for(int x:new int[]{-1,1})for(int z=0;z<=1;z++)for(int y=0;y<=3;y++)add(x,y,z,GLASS);
                for(int y=0;y<=3;y++)add(0,y,-1,GLASS);
            }
            case 6->{if(!findRoom())blocked++;add(-1,0,0,CRAFTING_TABLE);add(1,0,0,BARREL);add(-1,0,1,FURNACE);add(1,0,1,STONE_BRICKS);add(1,1,1,LANTERN);}
            case 7->{
                var w=minecraft.level;
                for(int z=0;z<12;z++)for(int x=-1;x<=0;x++){
                    var v=origin.relative(face,z).relative(face.getClockWise(),x);
                    if(!w.isLoaded(v)||!w.getWorldBorder().isWithinBounds(v)){blocked++;conflicts.add(v);continue;}
                    for(int h=1;h<3;h++)if(w.getBlockState(v.above(h)).isAir()&&Atlas.forbidden(v.above(h))){blocked++;protectedCount++;conflicts.add(v);}
                    int depth=0;
                    while(depth<4&&w.isLoaded(v.below(depth+1))&&w.getBlockState(v.below(depth+1)).isAir())depth++;
                    if(!w.getBlockState(v.below(depth+1)).isFaceSturdy(w,v.below(depth+1),Direction.UP))blocked++;
                    for(int d=depth;d>0;d--){add(x,-d,z,COBBLESTONE);fill++;}
                    for(int h=0;h<3;h++)if(!w.getBlockState(v.above(h)).isAir()){
                        cut++;conflicts.add(v);if(h>0){blocked++;if(Atlas.forbidden(v.above(h)))protectedCount++;}
                    }
                    add(x,0,z,STONE_BRICKS);
                }
            }
            case 10->{
                if(!sandbox())blocked++;
                for(int x=0;x<=1;x++){add(x,0,0,BARREL);hopper(x,1,0,Direction.DOWN);}
                for(int z=1;z<=8;z++)for(int x=-3;x<=4;x++){
                    boolean wall=x==-3||x==4||z==8;
                    add(x,0,z,STONE_BRICKS);add(x,1,z,STONE_BRICKS);add(x,4,z,STONE_BRICKS);
                    if(wall){add(x,2,z,STONE_BRICKS);add(x,3,z,STONE_BRICKS);}
                }
                for(int x=-3;x<=4;x++){
                    if(x!=0&&x!=1){add(x,0,0,STONE_BRICKS);add(x,1,0,STONE_BRICKS);add(x,2,0,STONE_BRICKS);}
                    else add(x,2,0,STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.TOP));
                    add(x,3,0,STONE_BRICKS);add(x,4,0,STONE_BRICKS);
                }
            }
            case 9->{
                add(0,0,0,STONE_BRICKS);add(0,1,0,BARREL);hopper(0,2,0,Direction.DOWN);hopper(0,3,0,left);
                hopper(0,4,0,left);add(-1,4,0,BARREL);add(0,5,0,BARREL);
                add(0,0,2,STONE_BRICKS);add(0,1,2,STONE_BRICKS);
                add(0,0,3,STONE_BRICKS);add(0,0,4,STONE_BRICKS);add(0,1,4,STONE_BRICKS);
                add(0,1,3,REPEATER.defaultBlockState().setValue(HORIZONTAL_FACING,face));
                add(0,1,1,REDSTONE_WALL_TORCH.defaultBlockState().setValue(HORIZONTAL_FACING,face.getOpposite()));
                add(0,2,1,STONE_BRICKS);add(0,2,2,STONE_BRICKS);add(0,2,3,STONE_BRICKS);
                add(0,3,1,COMPARATOR.defaultBlockState().setValue(HORIZONTAL_FACING,face.getOpposite()));
                add(0,3,2,REDSTONE_WIRE);add(0,3,3,REDSTONE_WIRE);add(0,2,4,REDSTONE_WIRE);
            }
            case 8->{add(0,0,0,BARREL);hopper(0,1,0,Direction.DOWN);for(int x:new int[]{-1,1}){add(x,0,0,STONE_BRICKS);add(x,1,0,GLASS);add(x,2,0,SEA_LANTERN);}}
        }
        parts.sort(Comparator.comparingInt(Part::y).thenComparingInt(p->p.state.is(REDSTONE_WALL_TORCH)?1:0));
        int firstY=Integer.MAX_VALUE,lastY=Integer.MIN_VALUE,minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        Set<BlockPos> bases=new HashSet<>();
        for(var p:parts)bases.add(at(p));
        for(var p:parts){
            firstY=Math.min(firstY,p.y);lastY=Math.max(lastY,p.y);
            minX=Math.min(minX,p.x);maxX=Math.max(maxX,p.x);minZ=Math.min(minZ,p.z);maxZ=Math.max(maxZ,p.z);
            if(!p.state.is(IRON_DOOR)||p.y!=1){
                String id=p.state.is(BAMBOO_SAPLING)?"bamboo":net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.state.getBlock().asItem()).getPath();
                if(p.state.is(REDSTONE_WIRE))id="redstone";
                if(p.state.is(REDSTONE_WALL_TORCH))id="redstone_torch";
                bill.merge(id,1,Integer::sum);
            }
        }
        bounds=(maxX-minX+1)+"×"+(maxZ-minZ+1)+"×"+(lastY-firstY+1);
        detail=kind==7?"填 "+fill+" · 需挖 "+cut+" · 占位不自动开挖":"绿为输入 · 黄为输出 · 悬停看坐标 · J 中断";
        for(var p:parts){
            var q=at(p);var level=minecraft.level;
            boolean forbidden=Atlas.forbidden(q);if(forbidden)protectedCount++;
            if(!level.isInWorldBounds(q)||!level.isLoaded(q)||!level.getWorldBorder().isWithinBounds(q)||forbidden||!level.getBlockState(q).isAir()
              ||p.y<=0&&!bases.contains(q.below())&&!level.getBlockState(q.below()).isFaceSturdy(level,q.below(),Direction.UP)
              ||!level.getEntities((net.minecraft.world.entity.Entity)null,new net.minecraft.world.phys.AABB(q),e->e.isAlive()).isEmpty()){conflicts.add(q);blocked++;}
        }
        note=bounds+"  "+face.getName()+" · 基点 "+origin.toShortString()+" · 冲突 "+blocked+" · 保护 "+protectedCount;
        if(kind==5&&!Integration.checkComponents().isEmpty()){blocked++;note="版本检查未通过，已禁止竹子设施施工";}
        if(kind==5&&blocked==0)detail="26.2 · 核对用料后试建 · 请定期巡检出料桶";
        if(kind==10&&!sandbox())note="仅允许在独立沙盒预览并试建，不在正式世界建造";
        if(kind==6&&blocked>0)note="未找到不挡门、可通行的 3×4 室内空地";
    }
    void btn(int dx,int w,String name,Runnable task){addRenderableWidget(Button.builder(Component.literal(name),b->task.run()).bounds(width/2-144+dx,height/2+78,w,20).build());}
    protected void init(){
        Atlas.load(minecraft);design();armed=false;
        addRenderableWidget(Button.builder(Component.literal("电路检查"),b->minecraft.gui.setScreen(new CircuitPanel(this))).bounds(width/2-144,height/2-105,60,18).build());
        var materials=addRenderableWidget(Button.builder(Component.literal("复制用料"),b->{
            minecraft.keyboardHandler.setClipboard(Journal.JSON.toJson(bill));note="已复制建材清单 · "+bill.size()+" 种材料";
        }).bounds(width/2+84,height/2-105,60,18).build());
        materials.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(bill.toString())));
        btn(0,45,"返回",this::onClose);btn(48,47,"上一项",()->{kind=Math.floorMod(kind-1,NAMES.length);rebuildWidgets();});
        btn(98,47,"下一项",()->{kind=(kind+1)%NAMES.length;rebuildWidgets();});
        btn(148,42,"旋转",()->{rotate=(rotate+1)%4;rebuildWidgets();});
        build=addRenderableWidget(Button.builder(Component.literal("创造施工"),b->{
            if(!armed){armed=true;b.setMessage(Component.literal("确认放置"));detail="需 "+bill.size()+" 类材料 · 悬停复制用料核对 · 再点放置";return;}
            if(blocked>0||!minecraft.player.isCreative()||!Sense.solo(minecraft))return;
            if(kind==10&&!sandbox()||kind==6&&(!room(origin)||!access(origin))){note="房间通道或场地发生变化，请重新勘察";return;}
            var unit=new FacilityCheck.Unit(kind,origin.getX(),origin.getY(),origin.getZ(),face.get2DDataValue());
            var order=new Assembly(parts.stream().map(p->new Cell(at(p),p.state)).toList(),unit);
            var job=new Mission(minecraft,"设施 "+NAMES[kind]);job.direct(order);onCloseGame();Pilot.job=job;
        }).bounds(width/2+49,height/2+78,95,20).build());build.active=blocked==0&&minecraft.player.isCreative()&&Sense.solo(minecraft);
    }
    void onCloseGame(){super.onClose();}
    public void onClose(){minecraft.gui.setScreen(new Dashboard(11));}
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);int x=width/2,y=height/2;
        g.centeredText(font,"设施  "+(kind+1)+"/"+NAMES.length+"  ·  "+NAMES[kind],x,y-100,0xff82efca);
        g.centeredText(font,font.plainSubstrByWidth(HELP[kind],288),x,y-83,0xffeff5f0);
        g.fill(x-144,y-67,x+144,y+40,0xcc101f24);
        for(var p:parts){
            var q=at(p).subtract(origin);int scale=kind==7?6:kind==9?10:kind==10?8:13;
            int u=x+q.getX()*scale-q.getZ()*scale/2,v=y+7+q.getZ()*scale/3-p.y*scale;
            if(kind==7)v=y-6+q.getZ()*scale/3-p.y*scale;
            int color=p.state.is(HOPPER)?0xff83a9ba:p.state.is(BARREL)?0xffeec07f:p.state.is(REDSTONE_WIRE)?0xffef5350:p.state.is(GLASS)?0xff83e0e9:0xff999e9a;
            if(conflicts.contains(at(p)))color=0xffef493d;
            else if(port(p).endsWith("输入"))color=0xff83efbf;
            else if(port(p).endsWith("输出"))color=0xffffc147;
            if(v<y-67||v+scale>y+40||u<x-144||u+scale>x+144)continue;
            g.fill(u,v,u+scale-1,v+scale-1,color);
            if(mx>=u&&mx<u+scale&&my>=v&&my<v+scale)g.setTooltipForNextFrame(Component.literal(port(p)+" "+p.state.getBlock().getName().getString()+" · "+at(p).toShortString()),mx,my);
        }
        g.centeredText(font,font.plainSubstrByWidth(note,288),x,y+47,0xfface8f5);g.centeredText(font,font.plainSubstrByWidth(detail,288),x,y+61,0xffffcf8e);
    }
    record Cell(BlockPos pos,BlockState state){}
    static final class Assembly implements RunStep {
        final List<Cell> cells;volatile boolean stopped;int cursor;java.util.concurrent.CompletableFuture<String> future;
        final FacilityCheck.Unit unit;
        Assembly(List<Cell> list,FacilityCheck.Unit unit){cells=list;this.unit=unit;}
        public String status(){return "设施施工 "+cursor+"/"+cells.size();}
        public void cancel(Minecraft m){stopped=true;}
        public boolean tick(Minecraft m){
            if(!Sense.solo(m)||!m.player.isCreative())throw new IllegalStateException("仅限单人创造");
            if(future!=null){
                if(!future.isDone())return false;
                String result=future.join();if(!result.isEmpty())throw new IllegalStateException(result);
                cursor++;future=null;
            }
            if(cursor==cells.size()){
                if(Set.of(3,4,5,8,9,10).contains(unit.kind()))Journal.save(FacilityCheck.path(Journal.world(m)),unit);
                return true;
            }
            var server=m.getSingleplayerServer();var dim=m.level.dimension();var user=m.player.getUUID();
            int index=cursor;var c=cells.get(index);
            if(Atlas.forbidden(c.pos))throw new IllegalStateException("设施位置已被保护");
            future=server.submit(()->{
                var w=server.getLevel(dim);var p=server.getPlayerList().getPlayer(user);
                if(stopped||server.isPublished()||w==null||p==null||!p.isCreative()||p.level()!=w)return "环境变化";
                var q=c.pos;
                if(!w.isLoaded(q)||!w.getWorldBorder().isWithinBounds(q)||!w.getBlockState(q).isAir()||
                    !w.getEntities((net.minecraft.world.entity.Entity)null,new net.minecraft.world.phys.AABB(q),e->e.isAlive()).isEmpty())return "设施位置被占用";
                if(!c.state.canSurvive(w,q))return "元件缺少支撑";
                if(stopped)return "已中止施工";
                if(!w.setBlock(q,c.state,2))return "未能放置";
                if(index==cells.size()-1)for(var part:cells){
                    if(stopped)return "已中止施工";
                    var now=w.getBlockState(part.pos);
                    if(!now.is(part.state.getBlock()))return "元件状态变化，请检查支撑";
                    var next=Block.updateFromNeighbourShapes(now,w,part.pos);
                    if(!next.isAir()&&!next.equals(now))w.setBlockAndUpdate(part.pos,next);
                    w.updateNeighborsAt(part.pos,now.getBlock(),null);
                }
                return "";
            });return false;
        }
    }
}
