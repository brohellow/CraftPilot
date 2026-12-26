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
    static final String[] NAMES={"拨杆照明","踏板自动门","延时灯","物品输送","双炉组","竹子收获单元","室内工作区","石砖步道","收集观察区","单通道过滤仓"};
    static final String[] HELP={"操作拨杆，观察末端红石灯","踩压力板，单扇铁门开启","按石按钮，两级中继器延时","上桶投料，下桶收货","顶桶原料，侧桶燃料，底桶成品","观察者检测第三节，活塞收割，前排漏斗收集","留出正面通道，侧置光源和储物桶","在平坦地面铺设两格宽步道","带照明的护栏与物品收集口，不生成生物","先在过滤漏斗放41个目标与4格各1个占位品，再试投"};
    record Part(int x,int y,int z,BlockState state){}
    final List<Part> parts=new ArrayList<>();int kind,rotate;BlockPos origin;Direction face;
    String note="";Button build;int blocked;boolean armed;
    Machines(){super(Component.literal("设施预览"));}
    BlockPos at(Part p){return origin.relative(face.getClockWise(),p.x).relative(face,p.z).above(p.y);}
    void add(int x,int y,int z,Block b){add(x,y,z,b.defaultBlockState());}
    void add(int x,int y,int z,BlockState b){parts.add(new Part(x,y,z,b));}
    void hopper(int x,int y,int z,Direction d){add(x,y,z,HOPPER.defaultBlockState().setValue(HopperBlock.FACING,d));}
    void design(){
        parts.clear();face=minecraft.player.getDirection();for(int i=0;i<rotate;i++)face=face.getClockWise();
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
            case 6->{add(-1,0,0,CRAFTING_TABLE);add(1,0,0,BARREL);add(-1,0,1,FURNACE);add(1,0,1,STONE_BRICKS);add(1,1,1,LANTERN);}
            case 7->{for(int i=0;i<12;i++)for(int x=-1;x<=0;x++)add(x,0,i,STONE_BRICKS);}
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
        parts.sort(Comparator.comparingInt(Part::y));blocked=0;
        for(var p:parts){
            var q=at(p);var level=minecraft.level;
            if(!level.isInWorldBounds(q)||!level.isLoaded(q)||!level.getWorldBorder().isWithinBounds(q)||Atlas.forbidden(q)||!level.getBlockState(q).isAir()
              ||p.y==0&&!level.getBlockState(q.below()).isFaceSturdy(level,q.below(),Direction.UP))blocked++;
        }
        note="基点 "+origin.toShortString()+" · "+face.getName()+" · "+parts.size()+" 块 · 冲突 "+blocked;
    }
    void btn(int dx,int w,String name,Runnable task){addRenderableWidget(Button.builder(Component.literal(name),b->task.run()).bounds(width/2-144+dx,height/2+78,w,20).build());}
    protected void init(){
        Atlas.load(minecraft);design();armed=false;
        btn(0,45,"返回",this::onClose);btn(48,47,"上一项",()->{kind=Math.floorMod(kind-1,NAMES.length);rebuildWidgets();});
        btn(98,47,"下一项",()->{kind=(kind+1)%NAMES.length;rebuildWidgets();});
        btn(148,42,"旋转",()->{rotate=(rotate+1)%4;rebuildWidgets();});
        build=addRenderableWidget(Button.builder(Component.literal("创造施工"),b->{
            if(!armed){armed=true;b.setMessage(Component.literal("确认放置"));return;}
            if(blocked>0||!minecraft.player.isCreative()||!Sense.solo(minecraft))return;
            var order=new Assembly(parts.stream().map(p->new Cell(at(p),p.state)).toList());
            var job=new Mission(minecraft,"设施 "+NAMES[kind]);job.direct(order);onCloseGame();Pilot.job=job;
        }).bounds(width/2+49,height/2+78,95,20).build());build.active=blocked==0&&minecraft.player.isCreative()&&Sense.solo(minecraft);
    }
    void onCloseGame(){super.onClose();}
    public void onClose(){minecraft.gui.setScreen(new Dashboard(11));}
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);int x=width/2,y=height/2;
        g.centeredText(font,"设施  "+(kind+1)+"/"+NAMES.length+"  ·  "+NAMES[kind],x,y-100,0xff82efca);
        g.centeredText(font,HELP[kind],x,y-83,0xffeff5f0);
        g.fill(x-144,y-67,x+144,y+40,0xcc101f24);
        for(var p:parts){
            var q=at(p).subtract(origin);int scale=kind==7?6:kind==9?10:13;
            int u=x+q.getX()*scale-q.getZ()*scale/2,v=y+7+q.getZ()*scale/3-p.y*scale;
            int color=p.state.is(HOPPER)?0xff83a9ba:p.state.is(BARREL)?0xffeec07f:p.state.is(REDSTONE_WIRE)?0xffef5350:p.state.is(GLASS)?0xff83e0e9:0xff999e9a;
            g.fill(u,v,u+scale-1,v+scale-1,color);
            if(mx>=u&&mx<u+scale&&my>=v&&my<v+scale)g.setTooltipForNextFrame(p.state.getBlock().getName(),mx,my);
        }
        g.centeredText(font,note,x,y+47,0xfface8f5);g.centeredText(font,"仅在空地放置 · 不清场 · J 中断",x,y+61,0xffffcf8e);
    }
    record Cell(BlockPos pos,BlockState state){}
    static final class Assembly implements RunStep {
        final List<Cell> cells;volatile boolean stopped;int cursor;java.util.concurrent.CompletableFuture<String> future;
        Assembly(List<Cell> list){cells=list;}
        public String status(){return "设施施工 "+cursor+"/"+cells.size();}
        public void cancel(Minecraft m){stopped=true;}
        public boolean tick(Minecraft m){
            if(!Sense.solo(m)||!m.player.isCreative())throw new IllegalStateException("仅限单人创造");
            if(future!=null){
                if(!future.isDone())return false;
                String result=future.join();if(!result.isEmpty())throw new IllegalStateException(result);
                cursor++;future=null;
            }
            if(cursor==cells.size())return true;
            var server=m.getSingleplayerServer();var dim=m.level.dimension();var user=m.player.getUUID();
            int index=cursor;var c=cells.get(index);
            future=server.submit(()->{
                var w=server.getLevel(dim);var p=server.getPlayerList().getPlayer(user);
                if(stopped||server.isPublished()||w==null||p==null||!p.isCreative()||p.level()!=w)return "环境变化";
                var q=c.pos;
                if(!w.isLoaded(q)||!w.getWorldBorder().isWithinBounds(q)||!w.getBlockState(q).isAir()||
                    !w.getEntities((net.minecraft.world.entity.Entity)null,new net.minecraft.world.phys.AABB(q),e->e.isAlive()).isEmpty())return "设施位置被占用";
                if(!c.state.canSurvive(w,q))return "元件缺少支撑";
                if(!w.setBlock(q,c.state,2))return "未能放置";
                if(index==cells.size()-1)for(var part:cells){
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
