package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

final class Shelter implements RunStep {
    final List<BlockPos> wall=new ArrayList<>();BlockPos center,exit;Direction face;int at,age,delay;boolean sent;
    final MineLight torch=new MineLight();
    public String status(){return "避难所 "+at+"/"+wall.size()+" · 保留正面出口";}
    public void cancel(Minecraft m){torch.cancel(m);}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>700||!p.onGround()||p.isCreative()||p.isInWater())throw new IllegalStateException("避难所需要稳定地面");
        if(delay-->0)return false;
        if(center==null){
            center=p.blockPosition().immutable();face=p.getDirection();exit=center.relative(face);
            var grid=new Navigator.Terrain(m.level);
            for(int y=0;y<3;y++)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var q=center.offset(x,y,z);
                if(y<2&&(x==0&&z==0||exit.above(y).equals(q)))continue;
                if(y==0&&!grid.stand(q)||!m.level.getBlockState(q).isAir()||!m.level.getEntities(p,new AABB(q),e->e.isAlive()).isEmpty()||Atlas.forbidden(q))
                    throw new IllegalStateException("周围 3×3 不是空地");
                wall.add(q);
            }
            if(!grid.stand(exit)||!grid.stand(exit.relative(face))||Workshop.usable(m,"cobblestone")<wall.size()||Workshop.usable(m,"torch")<1||
                Workshop.usable(m,"oak_door")<1)throw new IllegalStateException("需要 23 圆石、橡木门、火把及畅通出口");
            wall.remove(center.above(2));wall.add(center.above(2));
        }
        if(!center.equals(p.blockPosition()))throw new IllegalStateException("站位已改变");
        if(at<wall.size()){
            var q=wall.get(at);
            if(sent){
                if(!m.level.getBlockState(q).is(Blocks.COBBLESTONE))throw new IllegalStateException("避难所放置未确认");
                at++;sent=false;return false;
            }
            if(!m.level.getBlockState(q).isAir()||!m.level.getEntities(p,new AABB(q),e->e.isAlive()).isEmpty())throw new IllegalStateException("施工格已被占用");
            if(!Combat.equip(m,"cobblestone"))return false;
            var hit=SurvivalBuild.support(m,q);
            if(hit==null)throw new IllegalStateException("无法触及避难所支点");
            use(m,hit);delay=4;sent=true;return false;
        }
        if(!m.level.getBlockState(exit).is(Blocks.OAK_DOOR)){
            if(sent||!m.level.getBlockState(exit).isAir()||!m.level.getBlockState(exit.above()).isAir())throw new IllegalStateException("出口无法装门");
            if(!Combat.equip(m,"oak_door"))return false;
            var hit=trace(m,exit.below(),true);if(hit==null)throw new IllegalStateException("门槛被遮挡");
            use(m,hit);sent=true;delay=5;return false;
        }
        if(torch.placed()){Atlas.mark(m,"避难所",center,false);return true;}
        if(!torch.tick(m,center,true))throw new IllegalStateException("请检查避难所照明");
        return false;
    }
}
