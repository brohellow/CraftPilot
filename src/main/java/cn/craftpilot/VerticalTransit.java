package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;

/** Only climb a continuous, inspected column. Downward water travel needs a dry side exit above the magma. */
final class VerticalTransit implements RunStep{
    final boolean up,water;
    final String mode;
    Direction face;BlockPos start,foot,exit;int age,still;double lastY;
    VerticalTransit(String id){mode=id;water=id.startsWith("bubble");up=id.endsWith("up");}
    public String status(){return (water?"水电梯":"沿藤蔓")+(up?"上行":"下行")+(exit==null?"":" · 出口 Y "+exit.getY());}
    public void cancel(Minecraft m){m.options.keyUp.setDown(false);m.options.keyJump.setDown(false);m.options.keyShift.setDown(false);}
    boolean valid(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q)||Atlas.forbidden(q))return false;
        var state=m.level.getBlockState(q);
        if(water)return state.is(Blocks.BUBBLE_COLUMN)&&state.getValue(BubbleColumnBlock.DRAG_DOWN)!=up;
        return state.is(Blocks.VINE)&&state.getValue(VineBlock.getPropertyForFace(face));
    }
    void plan(Minecraft m){
        var p=m.player;start=p.blockPosition().immutable();lastY=p.getY();face=p.getDirection();
        if(!water&&!valid(m,start))for(var d:Direction.Plane.HORIZONTAL){face=d;if(valid(m,start))break;}
        if(!valid(m,start))throw new IllegalStateException(water?"请先进入方向匹配的气泡柱":"请先站在贴墙的藤蔓内");
        foot=start;
        for(int i=0;i<48;i++){
            var next=up?foot.above():foot.below();
            if(!valid(m,next))break;
            foot=next;
        }
        if(valid(m,up?foot.above():foot.below()))throw new IllegalStateException("通道超出 48 格的单段范围");
        if(Math.abs(start.getY()-foot.getY())<1)throw new IllegalStateException("未观察到连续的垂直通道");
        var grid=new Navigator.Terrain(m.level);
        if(up&&!grid.open(foot.above()))throw new IllegalStateException("顶端受阻");
        if(water){
            var level=up?foot.above():foot.above(1);
            for(int shift=0;shift<2&&exit==null;shift++)for(var d:Direction.Plane.HORIZONTAL){
                var q=level.below(up?shift:0).relative(d);
                if(grid.stand(q)&&grid.open(q.above(2))&&!Atlas.forbidden(q)){exit=q;face=d;break;}
            }
        }else if(up)exit=foot.above().relative(face);
        else if(grid.stand(foot))exit=foot;
        else for(var d:Direction.Plane.HORIZONTAL){var b=foot.relative(d);if(grid.stand(b)){exit=b;break;}}
        if(exit==null||!grid.stand(exit)||Atlas.forbidden(exit))throw new IllegalStateException("通道没有已核实的干燥出口");
    }
    public boolean tick(Minecraft m){
        if(++age>440)throw new IllegalStateException("通道超时，请接管");
        if(start==null)plan(m);
        var p=m.player;var pos=p.blockPosition();
        if(p.onGround()&&pos.equals(exit)&&!p.isInWater()){cancel(m);return true;}
        if(p.fallDistance>1.25||p.isInLava()||Atlas.forbidden(pos)||!new Navigator.Terrain(m.level).stand(exit))
            throw new IllegalStateException("出口已变化或出现落差，请接管");
        if(Math.abs(lastY-p.getY())<.02)still++;else still=0;lastY=p.getY();
        if(still>40)throw new IllegalStateException("垂直通道受阻");
        if(p.getAirSupply()<120&&p.isUnderWater()){
            m.options.keyUp.setDown(false);m.options.keyJump.setDown(true);return false;
        }
        boolean near=up?p.getY()>=exit.getY()-1.2:p.getY()<=exit.getY()+.55;
        if(!near&&!valid(m,pos)&&!valid(m,pos.above()))throw new IllegalStateException("垂直通道不再连续");
        Vec3 target=near?Vec3.atBottomCenterOf(exit):Vec3.atBottomCenterOf(new BlockPos(start.getX(),pos.getY(),start.getZ()));
        var d=target.subtract(p.position());
        if(near||water&&d.horizontalDistance()>.16)p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        else if(!water)p.setYRot(face.toYRot());
        m.options.keyJump.setDown(up&&near);
        m.options.keyUp.setDown(near?d.horizontalDistance()>.12:water?d.horizontalDistance()>.18:up);
        return false;
    }
}
