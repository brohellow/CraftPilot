package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.boss.enderdragon.*;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.entity.projectile.hurtingprojectile.DragonFireball;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.*;

/** Ordinary survival controls only. Losing sight of the dragon never completes this step. */
final class EndFight implements RunStep {
    private final EndApproach arrival=new EndApproach();
    private final Combat.Shot bow=new Combat.Shot();
    private final Map<Integer,Integer> retries=new HashMap<>(), holdUntil=new HashMap<>();
    private boolean landed,evading,falling;
    private int ticks,missing,angle,relocations,waitForHit,shots,walkFailures,escapeTicks,waterAge,nextCheck;
    private int skirtUntil;
    private Vec3 skirt;
    private BlockPos water,shelter;
    private int wetTicks,waterCooldown;
    private String message="检查主岛和返回传送门",travel;
    private Navigator path;
    private BlockPos destination;
    private Combat interrupt;
    private EndCrystal crystal;
    private String phase="";
    private void changePhase(Minecraft m,String name){
        if(phase.equals(name))return;
        if(!phase.isEmpty()){stopWalk(m);bow.cancel(m);crystal=null;aim=null;skirt=null;skirtUntil=0;waitForHit=0;nextCheck=0;relocations=0;walkFailures=0;}
        phase=name;
        if(Pilot.run!=null&&Pilot.run.j.recorder!=null)Pilot.run.j.recorder.stage(m,Pilot.run.j,"END_"+name);
    }
    private Vec3 aim;

    public String status(){return message;}
    public boolean mining(){return !landed && arrival.mining();}
    private void stopWalk(Minecraft m){
        if(path!=null)path.cancel(m);
        path=null;destination=null;
        if(evading)m.options.keyUp.setDown(false);
        evading=false;
    }
    public void cancel(Minecraft m){
        stopWalk(m);arrival.cancel(m);bow.cancel(m);
        if(interrupt!=null)interrupt.cancel(m);
        interrupt=null;
    }
    private static boolean exit(Minecraft m){
        if(!m.level.isLoaded(new BlockPos(0,64,0)))return false;
        for(int y=35;y<=97;y++)for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++){
            BlockPos q=new BlockPos(x,y,z);
            if(m.level.getBlockState(q).is(Blocks.END_PORTAL))return true;
        }
        return false;
    }
    private static double radius(Vec3 v){return Math.hypot(v.x,v.z);}
    /** Repel angry endermen while we eat and recover, then retrieve the source when it is safe. */
    private boolean repel(Minecraft m){
        var p=m.player;
        if(shelter==null){
            if(waterCooldown>ticks||!p.onGround()||!Combat.threat(m)||Workshop.count(m,"water_bucket")==0)return false;
            stopWalk(m);bow.cancel(m);
            if(interrupt!=null){interrupt.cancel(m);interrupt=null;}
            if(!Combat.equip(m,"water_bucket"))return true;
            var floor=p.blockPosition().below();
            if(!m.level.getBlockState(floor).isCollisionShapeFullBlock(m.level,floor))return false;
            p.setXRot(90);
            var target=SurvivalHands.trace(m,floor,true);
            if(target==null)return false;
            SurvivalHands.face(m,target);
            if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())return false;
            shelter=floor.above();wetTicks=0;message="在脚下放水躲避末影人";return true;
        }
        wetTicks++;p.setXRot(72);
        if(wetTicks<6)return true;
        if(!m.level.getFluidState(shelter).isSource()||wetTicks>180){
            shelter=null;waterCooldown=ticks+10;return false;
        }
        if(interrupt==null && wetTicks<115 && Combat.canEat(m) && (p.getHealth()<18||p.getFoodData().getFoodLevel()<17))
            interrupt=new Combat("eat",1);
        if(interrupt!=null){
            if(interrupt.tick(m)){interrupt.cancel(m);interrupt=null;}
            message="水中恢复饱食度";return true;
        }
        if(wetTicks<48 || (Combat.threat(m)&&wetTicks<125)){message="等待末影人离开水面";return true;}
        if(Workshop.count(m,"bucket")==0||!Combat.equip(m,"bucket"))return true;
        var goal=Vec3.atCenterOf(shelter);
        Combat.face(m,goal.subtract(p.getEyePosition()));
        var hit=m.level.clip(new ClipContext(p.getEyePosition(),goal,ClipContext.Block.OUTLINE,ClipContext.Fluid.SOURCE_ONLY,p));
        if(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(shelter) &&
                m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction()){
            shelter=null;waterCooldown=ticks+15;
        }
        return true;
    }
    private boolean breakFall(Minecraft m){
        var p=m.player;Vec3 velocity=p.getDeltaMovement();
        if(!falling && !p.onGround() && !p.isInWater() && (velocity.y>.56 || p.fallDistance>2.7)){
            falling=true;stopWalk(m);bow.cancel(m);
            if(interrupt!=null){interrupt.cancel(m);interrupt=null;}
            water=null;waterAge=0;
        }
        if(!falling)return false;
        message="被击飞，瞄准落点";
        if(water!=null){
            waterAge++;
            boolean source=m.level.getFluidState(water).isSource();
            if(waterAge>35 || waterAge>5 && !source && (p.onGround() || p.isInWater())){
                falling=false;water=null;return false;
            }
            if(waterAge>3 && source && (p.isInWater() || p.onGround())){
                message="安全落水，回收水桶";
                if(Workshop.count(m,"bucket")==0 || !Combat.equip(m,"bucket"))return true;
                Combat.face(m,Vec3.atCenterOf(water).subtract(p.getEyePosition()));
                var hit=m.level.clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(water),
                    ClipContext.Block.OUTLINE,ClipContext.Fluid.SOURCE_ONLY,p));
                if(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(water))
                    m.gameMode.useItem(p,InteractionHand.MAIN_HAND);
            }
            return true;
        }
        if(p.onGround() || p.isInWater()){falling=false;return false;}
        if(Workshop.count(m,"water_bucket")==0 || !Combat.equip(m,"water_bucket"))return true;
        if(velocity.y>=0 || p.fallDistance<=2)return true;
        Vec3 eye=p.getEyePosition();
        Vec3 point=eye.add(velocity.x*1.2,-p.blockInteractionRange(),velocity.z*1.2);
        Combat.face(m,point.subtract(eye));
        var hit=m.level.clip(new ClipContext(eye,point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        if(hit.getType()==HitResult.Type.BLOCK && hit.getDirection()==Direction.UP &&
            eye.distanceTo(hit.getLocation())<=p.blockInteractionRange() &&
            m.level.getBlockState(hit.getBlockPos().above()).isAir() &&
            m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction()){
            water=hit.getBlockPos().above();message="在落点放水";
        }
        return true;
    }
    private static BlockPos surface(Minecraft m,Vec3 near,int radius){
        BlockPos middle=BlockPos.containing(near),best=null;
        double score=Double.MAX_VALUE;
        for(var pos:BlockPos.withinManhattan(middle,radius,0,radius)){
            if(!m.level.isLoaded(pos))continue;
            BlockPos q=m.level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,pos);
            if(q.getY()<40 || q.getY()>81 || !Combat.floor(m,q) ||
                !m.level.getBlockState(q.below()).is(Blocks.END_STONE))continue;
            double cost=Vec3.atBottomCenterOf(q).distanceToSqr(near);
            if(cost<score){best=q;score=cost;}
        }
        return best;
    }
    private void go(Minecraft m,BlockPos q,double range,String label){
        if(q==null||Atlas.forbidden(q)||!m.level.isLoaded(q)){stopWalk(m);if(++walkFailures>=6)throw new IllegalStateException("丢失安全落脚点，停止追逐");return;}
        if(path!=null && destination.distSqr(q)<=4 && label.equals(travel))return;
        stopWalk(m);bow.cancel(m);
        path=new Navigator(q,range);destination=q;travel=label;
    }
    private void move(Minecraft m){
        if(path==null)return;
        m.player.setXRot(40); // keep the crosshair below neutral endermen's faces
        try{
            if(path.tick(m)){stopWalk(m);walkFailures=0;}
            else message=travel+" · "+path.status();
        }catch(IllegalStateException ex){
            stopWalk(m);
            if(++walkFailures>=6)throw new IllegalStateException("末地主岛移动受阻 · "+ex.getMessage());
        }
    }
    private static Entity hazard(Minecraft m){
        var p=m.player;
        for(var e:m.level.getEntities(p,p.getBoundingBox().inflate(13),e->e instanceof AreaEffectCloud || e instanceof DragonFireball)){
            if(e instanceof AreaEffectCloud cloud && Math.abs(p.getY()-e.getY())<3
                && p.distanceToSqr(e)<Math.pow(cloud.getRadius()+2.5,2))return e;
            if(e instanceof DragonFireball && p.distanceToSqr(e)<144 && e.getDeltaMovement().dot(p.position().subtract(e.position()))>0)return e;
        }
        return null;
    }
    private boolean dodge(Minecraft m){
        var p=m.player;
        Entity danger=hazard(m);
        if(danger==null && (skirt==null || ticks>skirtUntil)){
            escapeTicks=0;
            if(evading)stopWalk(m);
            return false;
        }
        if(interrupt!=null){interrupt.cancel(m);interrupt=null;}
        bow.cancel(m);stopWalk(m);
        if(++escapeTicks>150)throw new IllegalStateException("龙息持续封锁周围落脚点");
        Vec3 away=danger==null?skirt:p.position().subtract(danger.position()).multiply(1,0,1).normalize();
        if(danger instanceof DragonFireball)away=new Vec3(-away.z,0,away.x);
        if(away.lengthSqr()<.01)away=new Vec3(1,0,0);
        var here=p.position();
        Vec3 choice=null;
        double best=Double.NEGATIVE_INFINITY;
        for(int a:new int[]{0,30,-30,60,-60,90,-90,120,-120,180}){
            Vec3 d=away.yRot((float)Math.toRadians(a));
            boolean safe=true;
            for(double dist=.35;dist<=1.85;dist+=.3)
                if(Atlas.forbidden(BlockPos.containing(here.add(d.scale(dist))))||!Combat.floor(m,BlockPos.containing(here.add(d.scale(dist))))){safe=false;break;}
            if(!safe)continue;
            double score=d.dot(away);
            if(danger!=null && radius(here)>15)
                score-=.88*d.dot(here.multiply(1,0,1).normalize());
            if(danger!=null && score<0 && Math.abs(a)>100)continue;
            if(score>best){best=score;choice=d;}
        }
        if(choice!=null){
            if(danger!=null){skirt=choice;skirtUntil=ticks+10;}
            Combat.face(m,choice);p.setXRot(40);
            evading=true;m.options.keyUp.setDown(true);message="躲避龙息和龙火球";return true;
        }
        if(danger==null){skirt=null;return false;}
        message="龙息附近没有连续的安全地面";
        return true;
    }
    private static boolean caged(Minecraft m,EndCrystal c){
        return m.level.getBlockState(c.blockPosition().east(2)).is(Blocks.IRON_BARS);
    }
    private Vec3 cornerShot(Minecraft m,EndCrystal c,Vec3 eye){
        double dx=eye.x-c.getX(),dz=eye.z-c.getZ();
        if(Math.abs(Math.abs(dx)-Math.abs(dz))>1.3)return null;
        // A guarded spike is round, the cage square. Only accept an arc that enters
        // under a corner of the cage and clears the actual obsidian collision shape.
        for(double rise:new double[]{.55,.85,.3,1.1,.1,1.4,1.7}){
            Vec3 point=c.position().add(Math.copySign(.9,dx),rise,Math.copySign(.9,dz));
            if(Combat.Shot.courseFrom(m,c,eye,point,Vec3.ZERO)!=null)return point;
        }
        return null;
    }
    private BlockPos cornerStance(Minecraft m,List<EndCrystal> crystals){
        BlockPos best=null;double cost=Double.MAX_VALUE;
        for(var c:crystals){
            if(!caged(m,c) || retries.getOrDefault(c.getId(),0)>=8)continue;
            for(int x:new int[]{-1,1})for(int z:new int[]{-1,1})for(int r:new int[]{11,12,10,13,9,14,8}){
                BlockPos col=c.blockPosition().offset(x*r,0,z*r);
                if(!m.level.isLoaded(col))continue;
                BlockPos q=m.level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,col);
                double d=m.player.blockPosition().distSqr(q);
                if(d>=cost || d<2 || d>92*92 || q.getY()<40 || q.getY()>76 || !Combat.floor(m,q))continue;
                Vec3 eye=Vec3.atBottomCenterOf(q).add(0,1.52,0);
                if(cornerShot(m,c,eye)==null)continue;
                best=q;cost=d;
            }
        }
        return best;
    }
    private Vec3 clearSpot(Minecraft m,EndCrystal c){
        if(caged(m,c))return cornerShot(m,c,m.player.getEyePosition().add(0,-.1,0));
        var origin=c.getBoundingBox().getCenter();
        Vec3 near=m.player.position().subtract(origin).multiply(1,0,1).normalize();
        for(double y:new double[]{.66,0,-.75}){
            for(double side:new double[]{0,.68,-.68}){
                Vec3 point=origin.add(near.scale(.45)).add(side*near.z,y,-side*near.x);
                if(Combat.Shot.course(m,c,point,Vec3.ZERO)!=null)return point;
            }
        }
        return null;
    }
    private boolean chooseCrystal(Minecraft m,List<EndCrystal> crystals){
        if(crystal!=null && crystal.isAlive() && crystals.contains(crystal) && ticks>=holdUntil.getOrDefault(crystal.getId(),0))
            return true;
        crystal=null;aim=null;
        crystals.sort(Comparator.comparingDouble(c->m.player.distanceToSqr(c)+retries.getOrDefault(c.getId(),0)*2000));
        for(var c:crystals){
            if(m.player.distanceToSqr(c)<15*15 || m.player.distanceToSqr(c)>94*94
                || ticks<holdUntil.getOrDefault(c.getId(),0) || retries.getOrDefault(c.getId(),0)>=8)continue;
            var point=clearSpot(m,c);
            if(point!=null){aim=point;crystal=c;return true;}
        }
        return false;
    }
    private boolean destroyCrystal(Minecraft m,List<EndCrystal> crystals){
        if(crystals.isEmpty() || !bow.available(m))return false;
        if(waitForHit>ticks){message="等待水晶命中反馈 · 已射 "+shots+" 箭";return true;}
        if(chooseCrystal(m,crystals)){
            stopWalk(m);
            if(bow.tick(m,crystal,aim,Vec3.ZERO)){
                message="射击末影水晶 · 可见 "+crystals.size()+" · 已射 "+shots+" 箭";
                if(bow.fired()){
                    int n=retries.merge(crystal.getId(),1,Integer::sum);
                    int flight=(int)Math.ceil(m.player.distanceTo(crystal)/2.2)+5;
                    holdUntil.put(crystal.getId(),ticks+flight+(n%2==0?280:0));waitForHit=ticks+flight;
                    shots++;crystal=null;
                }
                return true;
            }
            holdUntil.put(crystal.getId(),ticks+100);crystal=null;bow.cancel(m);
        }
        if(path!=null && "从铁笼下角瞄准".equals(travel)){move(m);return true;}
        if(ticks>=nextCheck && relocations<18){
            nextCheck=ticks+80;
            BlockPos target=cornerStance(m,crystals);
            if(target!=null){go(m,target,0,"从铁笼下角瞄准");relocations++;move(m);return true;}
        }
        if(relocations>=10)return false;
        if(path==null){
            double a=(++angle)*Math.PI*.4;
            var spot=surface(m,new Vec3(Math.cos(a)*24,63,Math.sin(a)*24),4);
            go(m,spot,1.5,"换角度瞄准水晶");relocations++;
        }
        move(m);return true;
    }
    private void perch(Minecraft m,EnderDragon dragon){
        bow.cancel(m);
        if(Combat.melee(m,dragon.head)){
            stopWalk(m);message="近战攻击龙头 · 剩余生命 "+(int)Math.ceil(dragon.getHealth());return;
        }
        if(path==null || !travel.equals("接近落地龙头") || ticks%15==0){
            var q=surface(m,dragon.head.position(),5);
            go(m,q,.9,"接近落地龙头");
        }
        move(m);
    }
    private void engage(Minecraft m,EnderDragon dragon){
        var p=m.player;
        var phase=dragon.getPhaseManager().getCurrentPhase();
        if(phase.isSitting()){perch(m,dragon);return;}
        if(path!=null && travel.equals("接近落地龙头"))stopWalk(m);
        double dist=p.distanceToSqr(dragon.head);
        if(phase.getPhase()!=EnderDragonPhase.LANDING && dist<64*64 && dist>8*8 && bow.available(m)){
            var head=dragon.head;
            Vec3 v=head.position().subtract(head.oldPosition());
            if(v.lengthSqr()>2.25)v=dragon.position().subtract(dragon.oldPosition());
            if(v.lengthSqr()<2.25 && bow.tick(m,head,head.getBoundingBox().getCenter(),v.scale(.84))){
                stopWalk(m);if(bow.fired())shots++;
                message="追踪飞行中的末影龙 · 生命 "+(int)Math.ceil(dragon.getHealth())+" · 已射 "+shots+" 箭";
                return;
            }
        }
        bow.cancel(m);
        if(radius(p.position())>13 && path==null){
            double a=Math.atan2(p.getZ(),p.getX())+walkFailures*.45;
            go(m,surface(m,new Vec3(Math.cos(a)*8,63,Math.sin(a)*8),4),1.4,"前往中央祭坛附近");
        }
        if(path!=null)move(m);
        else{p.setXRot(42);message="等待末影龙落地 · 生命 "+(int)Math.ceil(dragon.getHealth());}
    }
    public boolean tick(Minecraft m){
        Combat.check(m);
        if(!m.level.dimension().equals(Level.END))throw new IllegalStateException("需要先进入末地");
        if(++ticks>48000)throw new IllegalStateException("末地战斗超时，尚未观察到击杀或返回传送门");
        if(ticks%30==1 && exit(m)){
            changePhase(m,"EXIT");cancel(m);message="已确认中央返回传送门激活";return true;
        }
        if(!landed){
            // Dragon fireballs can arrive before the fighter reaches the island.
            if(!arrival.onBridge() && (hazard(m)!=null || evading)){
                arrival.cancel(m);
                if(dodge(m))return false;
            }
            if(ticks<15 || !arrival.tick(m)){message=arrival.status();return false;}
            landed=true;
        }
        if(breakFall(m) || dodge(m) || repel(m))return false;
        var p=m.player;
        if(interrupt==null){
            if(Combat.threat(m))interrupt=new Combat("defend",1);
            else if((p.getFoodData().getFoodLevel()<=16 || p.getHealth()<16) && Combat.canEat(m))
                interrupt=new Combat("eat",1);
            if(interrupt!=null){stopWalk(m);bow.cancel(m);}
        }
        if(interrupt!=null){
            if(interrupt.tick(m)){interrupt.cancel(m);interrupt=null;}
            else message="末地应急 · "+interrupt.status();
            return false;
        }
        EnderDragon dragon=null;
        List<EndCrystal> crystals=new ArrayList<>();
        for(Entity e:m.level.entitiesForRendering()){
            if(e instanceof EnderDragon d)dragon=d;
            if(e instanceof EndCrystal c && c.isAlive() && radius(c.position())<54)crystals.add(c);
        }
        if(dragon!=null&&dragon.isAlive()&&dragon.getPhaseManager().getCurrentPhase().getPhase()!=EnderDragonPhase.DYING){
            boolean sitting=dragon.getPhaseManager().getCurrentPhase().isSitting();
            changePhase(m,!crystals.isEmpty()&&(!sitting||radius(p.position())>18)?"CRYSTAL":sitting?"PERCH":"FLIGHT");
        }
        if(dragon==null||!dragon.isAlive())changePhase(m,crystals.isEmpty()?"REACQUIRE":"CRYSTAL");
        else if(dragon.getPhaseManager().getCurrentPhase().getPhase()==EnderDragonPhase.DYING)changePhase(m,"DYING");
        if(dragon!=null && dragon.dragonDeathTime>0 && dragon.getHealth()<=0){
            cancel(m);message="已观察到末影龙死亡动画";return true;
        }
        if(dragon==null && !crystals.isEmpty() && destroyCrystal(m,crystals))return false;
        if(dragon==null || !dragon.isAlive() || dragon.getPhaseManager().getCurrentPhase().getPhase()==EnderDragonPhase.DYING){
            bow.cancel(m);
            if(++missing>900)throw new IllegalStateException("没有观察到末影龙或已激活的返回传送门，请确认主岛正在加载");
            message="等待末影龙或返回传送门出现";
            if(dragon==null && radius(p.position())>18){
                if(path==null)go(m,surface(m,new Vec3(8,63,0),6),2,"接近主岛中心");
                move(m);
            }else stopWalk(m);
            return false;
        }
        missing=0;
        if((!dragon.getPhaseManager().getCurrentPhase().isSitting() || radius(p.position())>18)
            && destroyCrystal(m,crystals))return false;
        engage(m,dragon);
        return false;
    }
}
