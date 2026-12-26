package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.*;
import static net.minecraft.world.level.block.Blocks.*;

/** Read-only local graph with an optional, narrowly-scoped one-wire repair. */
final class CircuitPanel extends Screen {
    private final Machines parent;
    private final List<String> lines=new ArrayList<>();
    private final List<Node> nodes=new ArrayList<>();
    private final List<BlockPos> gaps=new ArrayList<>();
    private final List<String> warnings=new ArrayList<>();
    private BlockPos root;int page;private boolean confirm,report,trialArmed;
    private String note="";
    private record Node(BlockPos q,int power,String name){}
    CircuitPanel(Machines parent){super(Component.literal("红石检查"));this.parent=parent;}
    private static boolean circuit(BlockState s){
        return s.isSignalSource()||s.is(REDSTONE_WIRE)||s.is(REDSTONE_LAMP)||s.is(PISTON)||s.is(STICKY_PISTON)||s.is(IRON_DOOR)||s.is(HOPPER);
    }
    private static boolean gap(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!m.level.getWorldBorder().isWithinBounds(q)||!m.level.getBlockState(q).isAir()
            ||!m.level.getBlockState(q.below()).isFaceSturdy(m.level,q.below(),Direction.UP)||m.level.getBlockState(q.below()).hasBlockEntity()
            ||!m.level.getEntities(m.player,new AABB(q),e->e.isAlive()).isEmpty())return false;
        int x=0,z=0;
        for(var d:Direction.Plane.HORIZONTAL){
            var state=m.level.getBlockState(q.relative(d));
            if(state.is(REDSTONE_WIRE)){if(d.getAxis()==Direction.Axis.X)x++;else z++;}
            else if(!state.isAir())return false;
        }
        return x==2&&z==0||x==0&&z==2;
    }
    private void scan(){
        nodes.clear();lines.clear();gaps.clear();warnings.clear();page=0;confirm=false;report=false;
        var m=minecraft;
        if(!(m.hitResult instanceof BlockHitResult hit)||hit.getType()!=HitResult.Type.BLOCK||!circuit(m.level.getBlockState(hit.getBlockPos()))){
            note="请先对准电路元件或红石线，再打开本页";return;
        }
        root=hit.getBlockPos().immutable();var queue=new ArrayDeque<BlockPos>();var seen=new HashSet<BlockPos>();queue.add(root);
        while(!queue.isEmpty()&&nodes.size()<96){
            var q=queue.removeFirst();if(!seen.add(q)||root.distSqr(q)>16*16||!m.level.isLoaded(q))continue;
            var s=m.level.getBlockState(q);if(!circuit(s))continue;
            int power=s.hasProperty(BlockStateProperties.POWER)?s.getValue(BlockStateProperties.POWER):
                s.hasProperty(BlockStateProperties.POWERED)?(s.getValue(BlockStateProperties.POWERED)?15:0):m.level.getBestNeighborSignal(q);
            String desc=q.subtract(root).toShortString()+" · "+s.getBlock().getName().getString()+"  "+power;
            if(s.hasProperty(BlockStateProperties.HORIZONTAL_FACING))desc+=" "+s.getValue(BlockStateProperties.HORIZONTAL_FACING).getName();
            if(s.hasProperty(BlockStateProperties.DELAY))desc+=" 延时"+s.getValue(BlockStateProperties.DELAY);
            if(s.hasProperty(BlockStateProperties.LOCKED)&&s.getValue(BlockStateProperties.LOCKED))desc+=" 已锁定";
            if(s.is(REDSTONE_WIRE)&&power==0&&m.level.hasNeighborSignal(q))desc+=" 检查输入";
            if(s.is(REPEATER)||s.is(COMPARATOR)){
                var facing=s.getValue(BlockStateProperties.HORIZONTAL_FACING);
                var input=q.relative(facing);var output=q.relative(facing.getOpposite());
                desc+=" · 入 "+input.subtract(root).toShortString()+" 出 "+output.subtract(root).toShortString();
                if(s.is(REPEATER)&&s.getValue(BlockStateProperties.LOCKED))warnings.add("锁定中继器 "+q.toShortString()+" · 检查侧面供电");
                else if(s.is(REPEATER)&&power==0&&m.level.getSignal(input,facing)>0)warnings.add("有输入无输出 "+q.toShortString()+" · 等待延时后复查");
                else if(s.is(REPEATER)&&power==0&&m.level.getBlockState(output).is(REDSTONE_WIRE)&&m.level.getBlockState(output).getValue(BlockStateProperties.POWER)>0)
                    warnings.add("输出侧带电 "+q.toShortString()+" · 复核中继器朝向");
            }
            if(s.is(REDSTONE_WIRE)&&power==0){
                for(var d:Direction.Plane.HORIZONTAL){
                    var v=q.relative(d);var near=m.level.getBlockState(v);
                    if(!near.is(REDSTONE_WIRE)||near.getValue(BlockStateProperties.POWER)<=0)continue;
                    String issue=near.getValue(BlockStateProperties.POWER)==1?"信号衰减至零，可在上游加中继器":"检查连接方向和高度";
                    warnings.add(v.toShortString()+" → "+q.toShortString()+" · "+issue);break;
                }
            }
            nodes.add(new Node(q,power,desc));lines.add(desc);
            for(var d:Direction.values()){
                var v=q.relative(d);queue.add(v);
                if(d.getAxis().isHorizontal()){
                    if(s.is(REDSTONE_WIRE)&&gap(m,v)&&!gaps.contains(v)){gaps.add(v);queue.add(v.relative(d));}
                    if(m.level.getBlockState(v.above()).is(REDSTONE_WIRE))queue.add(v.above());
                    if(m.level.getBlockState(v.below()).is(REDSTONE_WIRE))queue.add(v.below());
                }
            }
        }
        for(var q:gaps)warnings.add("疑似断点 "+q.toShortString()+" · 可补一格线");
        if(!warnings.isEmpty())lines.addAll(0,warnings);
        note=gaps.isEmpty()?"元件 "+nodes.size()+" · 建议 "+warnings.size()+" · 悬停看位置与信号":"疑似断线 "+gaps.size()+" 处 · 首处 "+gaps.getFirst().toShortString()+" · 核对后再补";
    }
    private void button(int dx,int w,String label,Runnable task){
        var b=addRenderableWidget(Button.builder(Component.literal(label),v->{try{task.run();}catch(Exception e){note="该操作当前不可用";}}).bounds(width/2-144+dx,height/2+78,w,20).build());
        b.setTooltip(Tooltip.create(Component.literal(label)));
    }
    protected void init(){
        if(lines.isEmpty()&&!report)scan();
        button(0,43,"返回",this::onClose);
        button(46,48,"电路图",()->{scan();rebuildWidgets();});
        button(97,60,"上次巡检",()->{
            report=true;confirm=false;trialArmed=false;page=0;lines.clear();
            try{
                var file=Journal.project(Journal.world(minecraft)).resolve("facility-check.json");
                if(java.nio.file.Files.size(file)>32768)throw new IllegalStateException();
                lines.addAll(List.of(Journal.JSON.fromJson(java.nio.file.Files.readString(file),String[].class)));
                note="括号内为相对首轮的变化，空格为完全空槽数";
            }catch(Exception e){note="暂无巡检记录";}rebuildWidgets();
        });
        if(report){
            var last=FacilityCheck.last(minecraft);
            if(last!=null&&last.kind()==9&&minecraft.player.isCreative()){
                addRenderableWidget(Button.builder(Component.literal(trialArmed?"确认试投":"单件试投"),b->{
                    if(!trialArmed){trialArmed=true;note="创造生成一件手持样品投入上桶，核对双路，不自动清除";rebuildWidgets();return;}
                    try{
                        var probe=new SorterTrial(minecraft,last);
                        var job=new Mission(minecraft,"分类仓单件试投");job.direct(probe);super.onClose();Pilot.job=job;
                    }catch(IllegalStateException e){note=e.getMessage();}
                }).bounds(width/2+78,height/2-108,66,18).build());
            }
            button(160,72,"启动巡检",()->{
                var u=FacilityCheck.last(minecraft);
                if(u==null||!Set.of(3,4,5,8,9,10).contains(u.kind())){note="请先建造可监测的设施";return;}
                var job=new Mission(minecraft,"设施巡检");job.direct(new FacilityCheck(minecraft,u));super.onClose();Pilot.job=job;
            });
        }else if(!gaps.isEmpty()){
            button(160,72,confirm?"确认补一格":"补一格线",()->{
                if(!confirm){confirm=true;note="只补 "+gaps.getFirst().toShortString()+" 的红石线，可能触发设备";rebuildWidgets();return;}
                var q=gaps.getFirst();
                if(!gap(minecraft,q)||!Sense.solo(minecraft)){note="现场已变化，取消补线";return;}
                var job=new Mission(minecraft,"补一格红石线");job.direct(new Wire(q));super.onClose();Pilot.job=job;
            });
        }
        int count=report?10:6;
        if(lines.size()>count)button(235,53,"翻页",()->{page=(page+1)%((lines.size()+count-1)/count);});
    }
    public void onClose(){minecraft.gui.setScreen(parent);}
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);int x=width/2,y=height/2;
        g.centeredText(font,report?"本机设施记录":"红石俯视图 · 绿色有信号，灰色无信号，橙色疑似断线",x,y-100,0xff83ecd7);
        if(!report){
            g.fill(x-144,y-86,x+144,y-22,0xdd142326);
            for(var n:nodes){
                var q=n.q().subtract(root);int u=x+q.getX()*7,v=y-54+q.getZ()*7/4;
                int color=n.power()>0?0xff53f390:0xff8e9ca8;
                g.fill(u-2,v-1,u+3,v+2,color);
                if(Math.abs(mx-u)<4&&Math.abs(my-v)<3)g.setTooltipForNextFrame(Component.literal(n.name()),mx,my);
            }
            for(var p:gaps){var q=p.subtract(root);int u=x+q.getX()*7,v=y-54+q.getZ()*7/4;g.fill(u-2,v-2,u+3,v+3,0xffffb347);}
        }
        int n=report?10:6;
        for(int i=0;i<n&&page*n+i<lines.size();i++){
            var text=lines.get(page*n+i);int v=y+(report?-82:-18)+i*(report?13:12);
            g.text(font,font.plainSubstrByWidth(text,288),x-144,v,0xffdff5f2);
            if(mx>=x-144&&mx<x+144&&my>=v&&my<v+10)g.setTooltipForNextFrame(Component.literal(text),mx,my);
        }
        g.centeredText(font,font.plainSubstrByWidth(note,288),x,y+60,0xffffcf82);
    }
    static final class Wire implements RunStep {
        private final BlockPos q;private int age;private boolean sent;
        Wire(BlockPos q){this.q=q;}
        public String status(){return "核对指定位置的红石线";}
        public boolean tick(Minecraft m){
            if(++age>50||Combat.threat(m)||!m.player.onGround()||!Sense.solo(m))throw new IllegalStateException("补线条件发生变化");
            if(sent)return m.level.getBlockState(q).is(REDSTONE_WIRE);
            if(!gap(m,q)||Workshop.usable(m,"redstone")<1)throw new IllegalStateException("需要可用红石粉与空置断点");
            var hit=SurvivalHands.trace(m,q.below(),true);if(hit==null)throw new IllegalStateException("请站在能触及断点的位置");
            if(!SurvivalBuild.equip(m,"redstone"))return false;
            SurvivalHands.use(m,hit);sent=true;return false;
        }
    }
}
