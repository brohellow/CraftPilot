package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** A hunt ends on inventory evidence. A disappearing mob is never a successful drop. */
final class Combat implements RunStep {
    private static final List<String> FOOD = List.of("cooked_beef","cooked_porkchop","golden_carrot",
        "cooked_mutton","cooked_chicken","cooked_salmon","cooked_cod","cooked_rabbit","bread",
        "baked_potato","pumpkin_pie","apple","carrot","beef","porkchop","mutton","rabbit",
        "melon_slice","sweet_berries","glow_berries","potato","cod","salmon","beetroot","dried_kelp");
    private static final List<String> WEAPONS = List.of("netherite_sword","diamond_sword","iron_sword",
        "stone_sword","copper_sword","netherite_axe","diamond_axe","iron_axe","stone_axe","copper_axe",
        "wooden_sword","golden_sword","wooden_axe","golden_axe");
    private static final Map<String,Set<String>> PREY = Map.of(
        "food",Set.of("cow","pig","sheep"),
        "ender_pearl",Set.of("enderman"),"blaze_rod",Set.of("blaze"),
        "string",Set.of("spider","cave_spider"),"feather",Set.of("chicken"),
        "arrow",Set.of("skeleton","stray","bogged","parched"));
    private static final Set<String> NEUTRAL = Set.of("zombified_piglin","piglin","guardian","elder_guardian");
    private final String goal;
    private final int want;
    private final Map<Integer,Integer> blocked = new HashMap<>();
    private final Shot shot = new Shot();
    private Navigator path;
    private DropPickup pickup;
    private Combat meal;
    private BlockPos dest;
    private Entity target;
    private String message="检查战斗环境";
    private int ticks, empty, beforeFood=-1, eatStart, quiet, lastHit=-100, waits;
    private boolean eating, retreat,shield;
    private int nextGuard,coverUntil;
    private Navigator cover;
    private boolean seekCover(Minecraft m,Entity threat){
        if(cover!=null){
            if(ticks>coverUntil||m.player.isUsingItem()){cover.cancel(m);cover=null;return false;}
            try{if(cover.tick(m)){cover.cancel(m);cover=null;}}catch(IllegalStateException blocked){cover.cancel(m);cover=null;}
            message="避开来袭射线，靠近掩体";return true;
        }
        if(threat==null||ticks<coverUntil+25||m.player.getHealth()>=14||m.player.distanceToSqr(threat)<25||
            !(threat instanceof Blaze||PREY.get("arrow").contains(id(threat)))||!m.player.onGround())return false;
        var here=m.player.blockPosition();var grid=new Navigator.Terrain(m.level);coverUntil=ticks;
        for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
            var q=here.relative(dir);
            if(!grid.stand(q)||!grid.transition(here,q)||q.distSqr(threat.blockPosition())<25)continue;
            if(!clear(m,threat.getEyePosition(),Vec3.atBottomCenterOf(q).add(0,1.5,0))&&!clear(m,threat.getEyePosition(),Vec3.atCenterOf(q))){
                lower(m);shot.cancel(m);stopPath(m);cover=new Navigator(q,0);coverUntil=ticks+24;return true;
            }
        }
        return false;
    }
    private void lower(Minecraft m){
        if(!shield)return;
        m.options.keyUse.setDown(false);shield=false;
        if(m.player!=null&&m.gameMode!=null&&m.player.isUsingItem()&&SurvivalHands.item(m.player.getUseItem()).equals("shield"))m.gameMode.releaseUsingItem(m.player);
    }

    Combat(String goal,int count){
        if(!PREY.containsKey(goal) && !goal.equals("defend") && !goal.equals("eat"))
            throw new IllegalArgumentException("未知战斗目标 "+goal);
        if(count<1 || count>4096)throw new IllegalArgumentException("无效目标数量");
        this.goal=goal;want=count;
    }
    public String status(){return message;}

    static int foodCount(Minecraft m){
        int sum=0;
        for(int i=0;i<36;i++){
            var stack=m.player.getInventory().getItem(i);
            if(FOOD.contains(SurvivalHands.item(stack)))sum+=stack.getCount();
        }
        return sum;
    }
    static int availableFood(Minecraft m){
        int n=0;for(String id:FOOD)n+=Math.max(0,Workshop.count(m,id)-Intent.reserve(id));return n;
    }
    static int returnMeals(Minecraft m){
        if(!Sense.solo(m))return 0;
        var base=Atlas.load(m).places.get("家");
        if(base==null)return m.level.dimension()==net.minecraft.world.level.Level.OVERWORLD?0:2;
        double distance=Math.sqrt(base.pos().distSqr(m.player.blockPosition()));
        return distance<=32?0:Math.min(8,(int)Math.ceil(distance/128.0));
    }
    static boolean canEat(Minecraft m){
        return m.player!=null && m.player.canEat(false) && availableFood(m)>0;
    }
    static String id(Entity e){
        var k=BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        return k.getNamespace().equals("minecraft") ? k.getPath() : k.toString();
    }
    private static boolean hostile(Minecraft m,Entity e){
        if(!(e instanceof Enemy) || !(e instanceof LivingEntity) || !e.isAlive() || !e.isPickable()
            || e.isInvisibleTo(m.player) || e.hasCustomName() || e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon)
            return false;
        if(e instanceof EnderMan man && !man.isCreepy())return false;
        if(NEUTRAL.contains(id(e)))return false;
        double max=(e instanceof Blaze || PREY.get("arrow").contains(id(e))) ? 14 : 8;
        return m.player.distanceToSqr(e)<=max*max && m.player.hasLineOfSight(e);
    }
    static Entity danger(Minecraft m){
        var p=m.player;
        return m.level.getEntities(p,p.getBoundingBox().inflate(14),e->hostile(m,e)).stream()
            .min(Comparator.comparingDouble(e->p.distanceToSqr(e)+Vitals.rank(e))).orElse(null);
    }
    static boolean threat(Minecraft m){return m.level!=null && m.player!=null && danger(m)!=null;}
    static void check(Minecraft m){
        if(!Sense.solo(m) || m.player==null || m.level==null || m.gameMode==null || m.player.isSpectator()
            || m.player.isCreative() || !m.player.isAlive())throw new IllegalStateException("战斗仅可在未开放局域网的单人生存世界中运行");
        if(m.gui.screen()!=null || m.player.containerMenu!=m.player.inventoryMenu)
            throw new IllegalStateException("请关闭界面再继续战斗");
    }
    static void face(Minecraft m,Vec3 d){
        m.player.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        m.player.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
    }
    static boolean clear(Minecraft m,Vec3 a,Vec3 b){
        return m.level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,m.player))
            .getType()==HitResult.Type.MISS;
    }
    static boolean equip(Minecraft m,String id){
        var p=m.player;
        if(SurvivalHands.item(p.getMainHandItem()).equals(id)&&!ProtectedStacks.locked(p.getMainHandItem()))return true;
        if(p.isUsingItem())return false;
        var inv=p.getInventory();
        for(int i=0;i<9;i++)if(SurvivalHands.item(inv.getItem(i)).equals(id)&&!ProtectedStacks.locked(inv.getItem(i))){
            inv.setSelectedSlot(i);return false;
        }
        for(int offset=0;offset<9;offset++){
            int slot=(inv.getSelectedSlot()+offset)%9;
            if(Control.cfg.protectedSlots.contains(slot)||ProtectedStacks.locked(inv.getItem(slot)))continue;
            Workshop.equip(id,slot+1).tick(m);
            return false;
        }
        throw new IllegalStateException("没有可用的快捷栏，请先解锁一格");
    }
    static String first(Minecraft m,List<String> choices){
        for(String item:choices)if(Workshop.count(m,item)>Intent.reserve(item))return item;
        return null;
    }
    static boolean melee(Minecraft m,Entity e){
        var p=m.player;
        if(Vitals.ally(e)
            || !e.isAlive() || !e.isPickable() || !p.isWithinEntityInteractionRange(e,0))return false;
        Vec3 eye=p.getEyePosition(), center=e.getBoundingBox().getCenter();
        Vec3 point=e.getBoundingBox().clip(eye,center).orElse(center);
        if(!clear(m,eye,point)||Vitals.blocked(m,e,eye,point))return false;
        if(!m.level.getEntities(p,e.getBoundingBox().inflate(1.2,.5,1.2),a->a!=e&&Vitals.ally(a)).isEmpty())
            throw new IllegalStateException("目标附近有友方，停止挥击");
        face(m,center.subtract(eye));
        String weapon=first(m,WEAPONS);
        if(weapon!=null && !equip(m,weapon))return true;
        if(p.isUsingItem() || p.getAttackStrengthScale(.5f)<.97f)return true;
        m.gameMode.attack(p,e);
        p.swing(InteractionHand.MAIN_HAND);
        return true;
    }
    private void stopPath(Minecraft m){
        if(pickup!=null){pickup.cancel(m);pickup=null;}
        if(path!=null)path.cancel(m);
        path=null;dest=null;
        if(retreat)m.options.keyDown.setDown(false);
        retreat=false;
    }
    public void cancel(Minecraft m){
        lower(m);stopPath(m);
        if(cover!=null){cover.cancel(m);cover=null;}
        shot.cancel(m);
        if(meal!=null){meal.cancel(m);meal=null;}
        if(eating){
            m.options.keyUse.setDown(false);
            if(m.player!=null && m.gameMode!=null && m.player.isUsingItem()
                && FOOD.contains(SurvivalHands.item(m.player.getUseItem())))m.gameMode.releaseUsingItem(m.player);
        }
        eating=false;
    }
    private boolean eat(Minecraft m){
        var p=m.player;
        if(beforeFood==-1)beforeFood=p.getFoodData().getFoodLevel();
        if(p.getFoodData().getFoodLevel()>beforeFood || !p.canEat(false)){
            cancel(m);message="饱食度 "+p.getFoodData().getFoodLevel()+"/20";return true;
        }
        if(ticks>110)throw new IllegalStateException("没有观察到饱食度增加，请检查食物和状态");
        if(eating){
            if(p.isUsingItem()){
                if(!FOOD.contains(SurvivalHands.item(p.getUseItem())))throw new IllegalStateException("进食物品被换走");
                m.options.keyUse.setDown(true);
                return false;
            }
            m.options.keyUse.setDown(false);
            if(ticks-eatStart<43)return false;
            eating=false;
        }
        String food=first(m,FOOD);
        if(food==null)throw new IllegalStateException("缺少可安全食用的食物");
        message="进食 "+food+" · 饱食度 "+beforeFood+"/20";
        if(!equip(m,food) || p.isUsingItem())return false;
        if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())return false;
        m.options.keyUse.setDown(true);eating=true;eatStart=ticks;return false;
    }
    private boolean wanted(Entity e){
        if(!e.isAlive() || Vitals.ally(e) || blocked.getOrDefault(e.getId(),0)>ticks)return false;
        if(e instanceof ItemEntity drop){
            String key=SurvivalHands.item(drop.getItem());
            return goal.equals("food") ? FOOD.contains(key) : goal.equals(key);
        }
        return e instanceof LivingEntity mob && !mob.isBaby() && PREY.get(goal).contains(id(e)) && e.isPickable();
    }
    private Entity find(Minecraft m){
        var p=m.player;
        var list=m.level.getEntities(p,p.getBoundingBox().inflate(48,20,48),
            e->wanted(e) && !e.isInvisibleTo(p) && p.hasLineOfSight(e));
        return list.stream().min(Comparator.comparingDouble(e->p.distanceToSqr(e)+(e instanceof ItemEntity ? 0:5000)
            +(e==target ? -24:0))).orElse(null);
    }
    private void follow(Minecraft m,Entity e,boolean drop){
        if(e instanceof ItemEntity item && (pickup!=null||m.player.distanceToSqr(e)<=16*16)){
            if(pickup==null){stopPath(m);pickup=new DropPickup(item);}
            try{
                if(pickup.tick(m))stopPath(m);
                else message="拾取 "+goal+" · "+pickup.status();
            }catch(IllegalStateException ex){
                stopPath(m);blocked.put(e.getId(),ticks+160);target=null;
            }
            return;
        }
        BlockPos q=e.blockPosition();
        if(e instanceof Blaze)for(int d=0;d<10 && m.level.getBlockState(q.below()).isAir();d++)q=q.below();
        if(path==null || dest.distSqr(q)>(drop?0:2)){
            stopPath(m);dest=q;path=new Navigator(dest,drop?10:1.5);
        }
        try{
            boolean done=path.tick(m);
            message=(drop?"拾取 "+goal:"接近 "+id(e))+" · "+path.status();
            if(done){
                stopPath(m);
                if(++waits>20){blocked.put(e.getId(),ticks+160);target=null;waits=0;}
            }
        }catch(IllegalStateException ex){
            stopPath(m);
            if(goal.equals("defend") && e instanceof EnderMan){message="守住位置，等待末影人靠近";return;}
            if(goal.equals("defend"))throw new IllegalStateException("无法靠近 "+id(e)+" · "+ex.getMessage());
            blocked.put(e.getId(),ticks+200);target=null;
        }
    }
    static boolean floor(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q) || !m.level.getWorldBorder().isWithinBounds(q)
            || !m.level.getBlockState(q).isAir() || !m.level.getBlockState(q.above()).isAir())return false;
        var below=m.level.getBlockState(q.below());
        return below.getFluidState().isEmpty() && below.isCollisionShapeFullBlock(m.level,q.below())
            && !below.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
    }
    public boolean tick(Minecraft m){
        check(m);ticks++;
        if(goal.equals("eat"))return eat(m);
        var p=m.player;
        if(ticks>12000)throw new IllegalStateException("战斗或收集超时 "+goal);
        boolean guard=goal.equals("defend");
        int have=goal.equals("food")?foodCount(m):guard?0:Workshop.count(m,goal);
        if(!guard && have>=want){cancel(m);message="背包已确认 "+goal+" "+have+"/"+want;return true;}
        Entity next=danger(m);
        // This ordinary progression candidate does not authorize hostile-mob combat.
        // A food hunt may not switch to defending/chasing a newly visible enemy inside this tick.
        if(RunRecorder.progression(m)&&goal.equals("food")&&next!=null)
            throw new IllegalStateException("自然狩猎遇到威胁，停止狩猎");
        if(seekCover(m,next))return false;
        if(shield&&(ticks>=nextGuard-9||next!=target||next==null||p.distanceToSqr(next)>36))lower(m);
        if(next!=null&&p.distanceToSqr(next)<36&&SurvivalHands.item(p.getOffhandItem()).equals("shield")
            &&(shield||ticks>=nextGuard&&(!p.isUsingItem()&&p.getAttackStrengthScale(.5f)<.8||next instanceof Creeper c&&c.getSwellDir()>0))){
            stopPath(m);shot.cancel(m);face(m,next.getBoundingBox().getCenter().subtract(p.getEyePosition()));
            if(!shield&&m.gameMode.useItem(p,InteractionHand.OFF_HAND).consumesAction()){shield=true;target=next;nextGuard=ticks+22;}
            if(shield){m.options.keyUse.setDown(true);message="举盾格挡";return false;}
        }
        if(next!=null && meal!=null){meal.cancel(m);meal=null;}
        if(!guard && next==null && (meal!=null || ((p.getFoodData().getFoodLevel()<=13 || p.getHealth()<14) && canEat(m)))){
            if(meal==null){stopPath(m);shot.cancel(m);meal=new Combat("eat",1);}
            if(meal.tick(m))meal=null;
            else message=meal.status();
            return false;
        }
        if(next==null && !guard)next=find(m);
        if(next!=target){
            stopPath(m);shot.cancel(m);target=next;waits=0;
        }
        if(next==null){
            message=guard?"确认周围安全":"寻找 "+goal+" · "+have+"/"+want;
            if(guard && ++quiet>=12){cancel(m);return true;}
            if(!guard && ++empty>50)throw new IllegalStateException("48 格内没有可达的 "+goal+" 来源，当前 "+have+"/"+want);
            return false;
        }
        empty=quiet=0;
        if(next instanceof ItemEntity){
            follow(m,next,true);return false;
        }
        double dist=p.distanceToSqr(next);
        if(next instanceof Creeper c && dist<25 && (c.getSwellDir()>0 || c.isIgnited() || ticks-lastHit<14)){
            stopPath(m);shot.cancel(m);
            Vec3 d=c.position().subtract(p.position()).multiply(1,0,1).normalize();
            face(m,d);
            if(floor(m,BlockPos.containing(p.position().subtract(d.scale(.7))))
                && floor(m,BlockPos.containing(p.position().subtract(d.scale(1.5))))){
                retreat=true;m.options.keyDown.setDown(true);message="躲避苦力怕";return false;
            }
        }
        if(retreat)stopPath(m);
        if(p.isWithinEntityInteractionRange(next,0)){
            shot.cancel(m);
            if(melee(m,next)){
                if(p.getAttackStrengthScale(.5f)<.12f)lastHit=ticks;
                stopPath(m);message="近战 "+id(next)+" · "+goal+" "+have+"/"+want;return false;
            }
        }
        if(!(next instanceof EnderMan) && (next instanceof Blaze || next instanceof Creeper ||
            (!goal.equals("arrow") && PREY.get("arrow").contains(id(next))))
            && dist<48*48 && shot.available(m) && shot.tick(m,next,next.getBoundingBox().getCenter(),Vec3.ZERO)){
            stopPath(m);message=(shot.cross?"弩箭瞄准 ":"弓箭瞄准 ")+id(next);return false;
        }
        shot.cancel(m);
        follow(m,next,false);return false;
    }

    /** Discrete drag and gravity, with line tests for each segment of the actual arc. */
    static final class Shot {
        private Entity drawing;
        private int cool,age;
        private boolean fired,cross;
        private static boolean ordinaryCharged(net.minecraft.world.item.ItemStack s){
            var charges=s.get(net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES);
            return charges!=null&&charges.items().size()==1&&charges.contains(net.minecraft.world.item.Items.ARROW);
        }
        private static boolean usable(net.minecraft.world.item.ItemStack s){
            return !s.isEmpty()&&!Vitals.worn(s)&&!ProtectedStacks.locked(s);
        }
        private static int crossSlot(Minecraft m){
            for(int i=0;i<9;i++){
                var s=m.player.getInventory().getItem(i);
                if(!s.is(net.minecraft.world.item.Items.CROSSBOW)||!usable(s))continue;
                if(ordinaryCharged(s))return i;
                if(net.minecraft.world.item.CrossbowItem.isCharged(s)||s.isEnchanted())continue;
                var ammo=m.player.getProjectile(s);
                if(ammo.is(net.minecraft.world.item.Items.ARROW)&&ammo.getComponentsPatch().isEmpty()
                    &&!ProtectedStacks.locked(ammo)&&Workshop.usable(m,"arrow")>0)return i;
            }
            return -1;
        }
        boolean available(Minecraft m){
            return crossSlot(m)>=0||Workshop.count(m,"bow")>0&&Workshop.usable(m,"arrow")>0;
        }
        boolean fired(){return fired;}
        void cancel(Minecraft m){
            if(drawing==null)return;
            m.options.keyUse.setDown(false);
            if(m.player!=null && m.player.isUsingItem() && Set.of("bow","crossbow").contains(SurvivalHands.item(m.player.getUseItem()))){
                // Changing the selected slot cancels a drawn bow without releasing a stray arrow.
                var inv=m.player.getInventory();inv.setSelectedSlot((inv.getSelectedSlot()+1)%9);
                m.player.stopUsingItem();
            }
            drawing=null;age=0;
        }
        static Vec3 aim(Vec3 offset,Vec3 velocity){
            double t=flight(offset,velocity);
            return t<0 ? null : launch(offset,velocity,t);
        }
        private static double flight(Vec3 offset,Vec3 velocity){return flight(offset,velocity,3);}
        private static double flight(Vec3 offset,Vec3 velocity,double speed){
            // Solve for the first, low flight-time root. F(t) = |v0| - 3.
            double lo=0,hi=.5;
            for(;hi<=62 && launch(offset,velocity,hi).lengthSqr()>speed*speed;hi+=.5)lo=hi;
            if(hi>62)return -1;
            for(int i=0;i<14;i++){
                double t=(lo+hi)/2;
                if(launch(offset,velocity,t).lengthSqr()>speed*speed)lo=t;else hi=t;
            }
            return hi;
        }
        private static Vec3 launch(Vec3 d,Vec3 v,double t){
            double scale=(1-Math.pow(.99,t))/.01;
            return d.add(v.scale(t)).add(0,5*(t-scale),0).scale(1/scale);
        }
        static Vec3 course(Minecraft m,Entity e,Vec3 goal,Vec3 lead){
            return courseFrom(m,e,m.player.getEyePosition().add(0,-.1,0),goal,lead);
        }
        static Vec3 courseFrom(Minecraft m,Entity e,Vec3 origin,Vec3 goal,Vec3 lead){
            return courseFrom(m,e,origin,goal,lead,3);
        }
        private static Vec3 courseFrom(Minecraft m,Entity e,Vec3 origin,Vec3 goal,Vec3 lead,double speed){
            Vec3 d=goal.subtract(origin);
            double t=flight(d,lead,speed);
            if(t<0)return null;
            Vec3 start=launch(d,lead,t);
            Vec3 at=origin,step=start;
            // Stop once we reach the predicted target. A block behind it must not mask a valid shot.
            for(int i=0;i<t;i++){
                Vec3 end=at.add(step.scale(Math.min(1,t-i)));
                if(lead.lengthSqr()<1e-8){
                    var hit=e.getBoundingBox().clip(at,end);
                    if(hit.isPresent())return clear(m,at,hit.get())&&!Vitals.blocked(m,e,at,hit.get()) ? start : null;
                }
                if(!clear(m,at,end)||Vitals.blocked(m,e,at,end))return null;
                at=end;step=step.scale(.99).add(0,-.05,0);
            }
            return start;
        }
        boolean tick(Minecraft m,Entity e,Vec3 target,Vec3 lead){
            fired=false;
            if(drawing!=null && drawing!=e)cancel(m);
            if(cool>0){cool--;return true;}
            if(!e.isAlive() || !available(m))return false;
            var p=m.player;
            int slot=crossSlot(m);
            if(drawing==null)cross=slot>=0;
            Vec3 aim=courseFrom(m,e,p.getEyePosition().add(0,-.1,0),target,lead,cross?3.15:3);
            if(aim==null){cancel(m);return false;}
            if(cross){
                if(slot<0){cancel(m);return false;}
                if(p.getInventory().getSelectedSlot()!=slot){
                    if(drawing!=null||p.isUsingItem()){cancel(m);return false;}
                    p.getInventory().setSelectedSlot(slot);return true;
                }
                var stack=p.getMainHandItem();face(m,aim);
                if(!p.onGround()||p.getDeltaMovement().horizontalDistance()>.08){cancel(m);return false;}
                if(ordinaryCharged(stack)){
                    if(p.isUsingItem())return true;
                    m.options.keyUse.setDown(false);
                    if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())return false;
                    drawing=null;fired=true;cool=8;return true;
                }
                if(drawing==null){
                    if(p.isUsingItem()||!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())return false;
                    drawing=e;age=0;m.options.keyUse.setDown(true);return true;
                }
                if(++age>65||!p.isUsingItem()||!p.getUseItem().is(net.minecraft.world.item.Items.CROSSBOW)){cancel(m);return false;}
                if(p.getTicksUsingItem()<net.minecraft.world.item.CrossbowItem.getChargeDuration(stack,p))return true;
                m.options.keyUse.setDown(false);m.gameMode.releaseUsingItem(p);drawing=null;cool=2;return true;
            }
            if(!equip(m,"bow"))return true;
            if(!usable(p.getMainHandItem())||!p.getProjectile(p.getMainHandItem()).is(net.minecraft.world.item.Items.ARROW)
                ||ProtectedStacks.locked(p.getProjectile(p.getMainHandItem()))){cancel(m);return false;}
            boolean inEnd=m.level.dimension()==net.minecraft.world.level.Level.END;
            // Looking up throughout a full draw can anger an enderman. Send aim for the
            // final ticks only, including a full movement packet before the release.
            if(inEnd && p.getTicksUsingItem()<18)p.setXRot(64);
            else face(m,aim);
            if(drawing==null){
                if(p.isUsingItem() || !p.onGround() || p.getDeltaMovement().horizontalDistance()>.08)return true;
                if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())return false;
                drawing=e;age=0;m.options.keyUse.setDown(true);return true;
            }
            if(++age>55 || !p.isUsingItem() || !SurvivalHands.item(p.getUseItem()).equals("bow")){
                cancel(m);return false;
            }
            if(p.getTicksUsingItem()<20 || !p.onGround() || p.getDeltaMovement().horizontalDistance()>.08)return true;
            m.options.keyUse.setDown(false);m.gameMode.releaseUsingItem(p);
            if(inEnd)p.setXRot(64);
            drawing=null;cool=5;fired=true;return true;
        }
    }
}
