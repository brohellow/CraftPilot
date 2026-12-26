package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import java.util.*;

/** Flight inside the loaded corridor. Ground launch requires an open runway, safe reserve and two landing areas. */
final class Glide implements RunStep {
    final BlockPos dest;
    BlockPos alternate,target,launch;
    int age,last=-100,phase,airborne,pads,launchTicks;
    int initialRockets;
    String info="检查着陆区";
    Navigator.Terrain terrain;
    boolean launched;
    final List<BlockPos> candidates=new ArrayList<>();
    Glide(Directive d){
        dest=new BlockPos(d.x(),d.y(),d.z());
        for(int r:new int[]{8,12,16})for(int x=-r;x<=r;x+=r)for(int z=-r;z<=r;z+=r)if(x!=0||z!=0)candidates.add(dest.offset(x,0,z));
    }
    public String status(){return info;}
    public void cancel(Minecraft m){m.options.keyJump.setDown(false);m.options.keyUp.setDown(false);}
    boolean pad(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||!terrain.stand(q))return false;
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var b=q.offset(x,0,z);if(!terrain.stand(b))return false;
            for(int h=2;h<=5;h++)if(!terrain.open(b.above(h)))return false;
        }
        return true;
    }
    private boolean rockets(Minecraft m,int n){
        var stack=m.player.getMainHandItem();var fire=stack.get(DataComponents.FIREWORKS);
        return SurvivalHands.item(stack).equals("firework_rocket")&&stack.getCount()>=n&&fire!=null&&fire.explosions().isEmpty()
            &&fire.flightDuration()<=2&&!ProtectedStacks.locked(stack)&&stack.getCount()-n>=Intent.reserve("firework_rocket");
    }
    private boolean runway(Minecraft m,Vec3 direction){
        var p=m.player;
        for(int n=0;n<=18;n++){
            var v=p.position().add(direction.scale(n));
            var q=BlockPos.containing(v);if(n<=5&&!terrain.stand(q))return false;
            for(int i=-1;i<=1;i++){
                var b=BlockPos.containing(v.x+direction.z*i,v.y,v.z-direction.x*i);
                if(Atlas.forbidden(b)||!m.level.isLoaded(b))return false;
                for(int y=0;y<=Math.min(12,4+n/2);y++)if(!terrain.open(b.above(y)))return false;
            }
        }
        return true;
    }
    boolean corridor(Minecraft m,Vec3 goal){
        var p=m.player;var delta=goal.subtract(p.position());double range=delta.horizontalDistance();
        for(int i=0;i<=range;i+=2){
            var q=BlockPos.containing(p.position().add(delta.scale(i/Math.max(1,range))));
            if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q)||Atlas.forbidden(q))return false;
        }
        return true;
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++age>1500||p.isInLava()||p.isInWater()||p.isPassenger()||p.isCreative()||Combat.threat(m))throw new IllegalStateException("滑翔条件已变化，请接管");
        if(terrain==null)terrain=new Navigator.Terrain(m.level);
        if(launched&&p.onGround()){
            cancel(m);
            if(target.distSqr(p.blockPosition())>36||!terrain.stand(p.blockPosition()))throw new IllegalStateException("偏离着陆点，请核对位置");
            info=target.equals(dest)?"已安全着陆":"已在备用点着陆";Atlas.mark(m,"滑翔落点",p.blockPosition(),false);return true;
        }
        var wings=p.getItemBySlot(EquipmentSlot.CHEST);
        if(!SurvivalHands.item(wings).equals("elytra")||wings.getMaxDamage()-wings.getDamageValue()<20)
            throw new IllegalStateException("请穿戴耐久充足的鞘翅");
        if(phase==0){
            if(launch==null){
                launch=p.blockPosition().immutable();
                if(!p.onGround()&&!p.isFallFlying())throw new IllegalStateException("需地面站稳或已进入滑翔状态");
                double flight=Vec3.atBottomCenterOf(dest).subtract(p.position()).horizontalDistance();
                initialRockets=Math.max(2,(int)Math.ceil(flight/64.0)+1);
                if(!rockets(m,initialRockets)||flight>224||!pad(m,dest)||!corridor(m,Vec3.atBottomCenterOf(dest)))
                    throw new IllegalStateException("需 "+initialRockets+" 枚无爆炸短程烟花和 224 格内已加载的平坦着陆区");
                if(p.onGround()&&(flight<48||Math.abs(dest.getY()-launch.getY())>8))throw new IllegalStateException("地面起飞仅支持 48 至 224 格且高差不超过 8 格");
            }
            long begin=System.nanoTime();
            while(pads<candidates.size()){
                BlockPos q=candidates.get(pads++);
                if(pad(m,q)&&corridor(m,Vec3.atBottomCenterOf(q))){alternate=q;break;}
                if(!p.isFallFlying()&&System.nanoTime()-begin>1_500_000L)break;
            }
            Perf.record(m,"landing",begin,pads);
            if(alternate==null){if(pads<candidates.size())return false;throw new IllegalStateException("未确认备用着陆点");}
            target=dest;phase=p.isFallFlying()?2:1;
            if(phase==1){
                var vector=Vec3.atBottomCenterOf(dest).subtract(p.position());var axis=new Vec3(vector.x,0,vector.z).normalize();
                if(!p.onGround()||!runway(m,axis)||p.getHealth()<16)throw new IllegalStateException("起飞区需要无遮挡、前方平坦及充足生命值");
                p.setYRot((float)Math.toDegrees(Math.atan2(-axis.x,axis.z)));p.setXRot(-22);
                Atlas.mark(m,"滑翔起点",launch,false);info="已核实两个落点，准备起飞";
            }
        }
        if(phase==1){
            if(++launchTicks>18)throw new IllegalStateException("未确认展开鞘翅，不消耗烟花");
            if(!p.isFallFlying()){
                m.options.keyJump.setDown(launchTicks==1||!p.onGround()&&p.getDeltaMovement().y<-.02&&launchTicks%2==1);
                if(launchTicks>5&&p.onGround())throw new IllegalStateException("起飞未奏效，请检查头顶净空");
                return false;
            }
            cancel(m);phase=2;
        }
        if(!p.isFallFlying())throw new IllegalStateException("鞘翅状态已改变，请接管");
        launched=true;airborne++;
        if(age%8==0&&!pad(m,target)){
            if(target.equals(alternate)||!pad(m,alternate))throw new IllegalStateException("着陆区已变化，请接管");
            target=alternate;
        }
        var d=Vec3.atBottomCenterOf(target).subtract(p.position());double dist=d.horizontalDistance();
        var ahead=p.getEyePosition().add(p.getDeltaMovement().scale(6));
        if(dist>8&&(!Combat.clear(m,p.getEyePosition(),ahead)||!corridor(m,ahead)))throw new IllegalStateException("前方有障碍或禁区，请接管");
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
        float turn=Mth.wrapDegrees(yaw-p.getYRot());
        p.setYRot(p.getYRot()+Mth.clamp(turn,-8,8));
        boolean boost=dist>40&&age-last>45&&Math.abs(turn)<14&&(p.getDeltaMovement().horizontalDistance()<.95||d.y> -5)&&rockets(m,2);
        float pitch=dist<8?-10:Mth.clamp((float)-Math.toDegrees(Math.atan2(d.y,Math.max(dist,1))),-12,25);
        if(boost||age-last<=11)pitch=-22;
        p.setXRot(pitch);
        if(boost){
            var aim=p.getEyePosition().add(p.getLookAngle().scale(22));
            if(Combat.clear(m,p.getEyePosition(),aim)&&corridor(m,aim)){
                if(m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())last=age;
            }
        }
        if(age%5==0)Navigator.showLine(p.blockPosition(),target);
        info=(target.equals(dest)?"滑翔进近":"备用降落")+" · 距目标 "+Math.round(dist)+" 格";return false;
    }
}
