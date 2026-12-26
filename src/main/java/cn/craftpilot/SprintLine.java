package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;

/** Direct movement on a verified flat corridor. Never jump over a gap. */
final class SprintLine {
    private final BlockPos goal;
    private final double radius;
    private final Keys controls=new Keys();
    private int jumpAge=20,stall;
    private double best=Double.MAX_VALUE;
    private String mode="直行";

    SprintLine(BlockPos goal,double radius){this.goal=goal;this.radius=radius;}
    static boolean canRun(Minecraft m){
        var p=m.player;
        return p.getFoodData().getFoodLevel()>9 && p.getHealth()>8 && !p.isUsingItem() && !p.isShiftKeyDown()
            && !p.isCreative() && !p.hasEffect(MobEffects.BLINDNESS) && !p.hasEffect(MobEffects.SPEED)
            && !p.hasEffect(MobEffects.JUMP_BOOST);
    }
    // Sample the swept player footprint with a margin for travel between samples.
    static boolean clear(Navigator.Grid grid,double x,double z,BlockPos goal,double range,boolean jump){
        return clear(grid,x,z,goal.getX()+.5-x,goal.getZ()+.5-z,goal.getY(),range,jump);
    }
    static boolean clear(Navigator.Grid grid,double x,double z,double dx,double dz,int y,double range,boolean jump){

        double distance=Math.hypot(dx,dz);
        int samples=Math.max(1,(int)Math.ceil(Math.min(range,distance)*5));
        double scale=Math.min(1,range/Math.max(.001,distance))/samples;
        int prevX=0,prevZ=0,prevU=0,prevV=0;
        for(int i=0;i<=samples;i++){
            double px=x+dx*i*scale,pz=z+dz*i*scale;
            int a=(int)Math.floor(px-.4),b=(int)Math.floor(pz-.4),u=(int)Math.floor(px+.4),v=(int)Math.floor(pz+.4);
            if(i>0&&a==prevX&&b==prevZ&&u==prevU&&v==prevV)continue;
            prevX=a;prevZ=b;prevU=u;prevV=v;
            for(int xx=a;xx<=u;xx++)for(int zz=b;zz<=v;zz++){
                BlockPos q=new BlockPos(xx,y,zz);
                if(!grid.stand(q) || jump&&(!grid.open(q.above(2))||!grid.open(q.above(3))))return false;
            }
        }
        return true;
    }
    static final class Keys {
        private boolean sprintKey,forward,jumpKey;
        void set(Minecraft m,boolean walk,boolean run,boolean jump){
            if(walk||forward)m.options.keyUp.setDown(walk);
            if(jump||jumpKey)m.options.keyJump.setDown(jump);
            forward=walk;jumpKey=jump;
            var key=m.options.keySprint;
            if(run && !key.isDown()){key.setDown(true);sprintKey=true;}
            if(!run && sprintKey){
                if(key.isDown())key.setDown(m.options.toggleSprint().get());
                sprintKey=false;
                if(m.player!=null)m.player.setSprinting(false);
            }
        }
        void stop(Minecraft m){set(m,false,false,false);}
    }
    void stop(Minecraft m){controls.stop(m);}
    String status(){return mode+" · 剩余约 "+Math.round(best)+" 格";}
    private boolean safeBrake(Minecraft m,double dx,double dz,double length){
        var grid=new Navigator.Terrain(m.level);var p=m.player;
        for(int i=1;i<=4;i++){
            var q=BlockPos.containing(p.getX()+dx/length*i,p.getY(),p.getZ()+dz/length*i);
            for(var b:java.util.List.of(q,q.north(),q.south(),q.west(),q.east()))
                if(!grid.stand(b)||m.level.getBlockState(b.below()).hasBlockEntity())return false;
        }
        return true;
    }
    boolean advance(Minecraft m,Navigator.Grid grid){
        var p=m.player;
        double dx=goal.getX()+.5-p.getX(),dz=goal.getZ()+.5-p.getZ();
        double distance=Math.hypot(dx,dz),left=distance-radius;
        if(distance<best-.05){best=distance;stall=0;}
        if(++stall>24 || p.horizontalCollision || p.onGround()&&p.blockPosition().getY()!=goal.getY()
            || !clear(grid,p.getX(),p.getZ(),goal,7,false))return false;
        if(distance<.25)return false;
        p.setYRot((float)Math.toDegrees(Math.atan2(-dx,dz)));
        boolean run=left>=3 && canRun(m)&&safeBrake(m,dx,dz,distance);
        boolean jump=run && ++jumpAge>=12 && left>=7 && p.onGround() && p.isSprinting()
            && p.getFoodData().getFoodLevel()>=14 && p.getDeltaMovement().horizontalDistance()>.1
            && clear(grid,p.getX(),p.getZ(),goal,7,true);
        if(jump)jumpAge=0;
        controls.set(m,true,run,jump);
        mode=!run?"步行接近":jump||!p.onGround()?"疾跑跳跃":"疾跑";
        return true;
    }
}
