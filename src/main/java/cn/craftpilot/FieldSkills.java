package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import java.util.*;
import static cn.craftpilot.Workshop.count;

final class FieldSkills {
    private static final Set<String> CROPS=Set.of("wheat","carrot","potato","beetroot","nether_wart","sugar_cane","cactus");
    private static final Set<String> FARM_ANIMALS=Set.of("cow","sheep","pig","chicken","rabbit","goat","horse","donkey","llama","camel");
    static boolean valid(Directive d){
        int n=d.n();String id=d.item();
        if(n<1||n>64||id.isBlank())return false;
        return switch(d.op()){
            case "point"->n==1&&PointAction.names.containsValue(id);
            case "supply"->SupplyActions.valid(d);
            case "target"->n==1&&TargetWork.names.containsValue(id);
            case "machine"->n==1&&id.matches("[a-z0-9_]{1,18}__[a-z0-9_]{1,18}");
            case "rotation"->n==1&&id.equals("farm");
            case "village"->n==1&&(Set.of("cure","weaken","defense","books").contains(id)||Village.wants.containsValue(id));
            case "earn"->true;
            case "survey"->n==1&&Survey.names.containsValue(id);
            case "gear"->Gear.kits.containsKey(id)||Set.of("restore","mend").contains(id);
            case "care"->Set.of("milk","cow","pig","chicken","sheep","barter").contains(id);
            case "station"->StationWork.recipes.containsKey(id)||Set.of("grind","anvil","smith").contains(id);
            case "shelter"->id.equals("stone")&&n==1;
            case "offers"->id.equals("villager")&&n==1;
            case "trade"->d.x()>0&&d.x()<=64;
            case "mine"->Quarry.supports(id);
            case "smelt","fleet"->Smelter.output(id)!=null;
            case "home"->id.equals("base")&&n==1;
            case "pickup"->!id.equals("air");
            case "hunt"->Set.of("food","feather","string","arrow","ender_pearl","blaze_rod").contains(id);
            case "act"->n==1&&Set.of("eat","defend","torch","water","shore","return","retrieve","sleep").contains(id);
            case "find"->n==1&&!id.equals("air");
            case "farm"->FarmWork.crop.containsKey(id);
            case "sortbox","sort"->id.equals("bag")&&n==1;
            case "milk"->id.equals("cow")&&n<=8;
            case "shear"->id.equals("sheep")&&n<=8;
            case "follow"->n<=60&&id.matches("[a-z_]+");
            case "feed"->n<=8&&FARM_ANIMALS.contains(id);
            case "fish"->n<=8&&id.equals("fish");
            case "deposit","take"->true;
            default->false;
        };
    }
    static boolean allowed(String goal,Directive d){
        String g=goal.toLowerCase(Locale.ROOT);
        if(g.matches("(?s).*(禁止|不许|别|不要|不能|不准|without|do not|don't).*")&&
                Set.of("mine","hunt","farm","feed","deposit","take","fish").contains(d.op()))return false;
        return switch(d.op()){
            case "point","supply","machine","rotation","village","earn","survey","gear","care","station","target","trade","fleet","sortbox","haul"->Directive.local(goal).equals(List.of(d));
            case "shelter"->g.contains("避难所")&&!g.matches(".*(不要|不建|别|禁止).*");
            case "offers"->g.contains("报价");
            case "follow"->g.matches("(?s).*(跟随|跟着|跟上|跟踪|follow).*");
            case "pickup"->!g.matches(".*(不捡|不要捡|禁止拾取|别捡).*");
            case "mine"->g.matches("(?s).*(挖|矿|开采|采集|采石|收集|从零|白手起家|mine|dig|from scratch).*");
            case "hunt"->g.matches("(?s).*(猎|杀|狩|打怪|打蜘蛛|打鸡|打牛|获取食物|收集食物|hunt|kill).*");
            case "sort"->g.matches(".*(整理|排序|sort).*");
            case "milk"->g.matches(".*(挤奶|牛奶|milk).*");
            case "shear"->g.matches(".*(剪羊毛|shear).*");
            case "farm"->g.matches("(?s).*(收割|农田|收获|种田|收菜|农场|farm|harvest).*");
            case "feed"->g.matches("(?s).*(喂|繁殖|feed|breed).*");
            case "fish"->g.matches("(?s).*(钓|fish).*");
            case "deposit"->g.matches("(?s).*(放入|放进|存入|存进|存到|放到|寄存|deposit|store).*");
            case "take"->g.matches("(?s).*(取出|拿出|取回|从.*(箱|桶).*拿|take|withdraw).*");
            case "act"->!d.item().equals("sleep")||g.matches("(?s).*(睡|过夜|休息|sleep).*");
            default->true;
        };
    }
    static RunStep create(Minecraft m,Directive d){
        String id=d.item();int n=d.n();
        return switch(d.op()){
            case "supply"->SupplyActions.create(d);
            case "target"->id.equals("pass")?new Passage():new TargetWork(id);
            case "machine"->new Integration(id);
            case "rotation"->new Rotation();
            case "village"->new Village(id);
            case "earn"->new Trade(-1,id,n);
            case "survey"->new Survey(id);
            case "gear"->new Gear(id);
            case "care"->new Care(id,n);
            case "station"->new StationWork(id,n);
            case "shelter"->new Shelter();
            case "offers"->new Trade(0,"",0);
            case "trade"->new Trade(d.x(),id,n);
            case "mine"->new Quarry(id,n);
            case "fleet"->new Smelter.Fleet(id,n);
            case "smelt"->new Smelter(id,Smelter.output(id),n);
            case "hunt"->new Combat(id,n);
            case "home"->new Atlas.Travel(Atlas.at(m,"家"),1);
            case "pickup"->new Collect(id,n);
            case "find"->new Find(id,false);
            case "feed"->new Feed(id,n);
            case "fish"->new Fishing(n);
            case "deposit","take"->new Storage(id,n,d.op().equals("deposit"));
            case "haul","sortbox"->new Logistics(d);
            case "sort"->new BagOrder();
            case "milk","shear"->new FarmWork.Ranch(d.op().equals("milk"),n);
            case "farm"->new FarmWork(id,n);
            case "follow"->{
                if(!Navigator.enhanced())throw new IllegalStateException("该动作需要 Cheesecake 模组");
                yield CheesecakeWalk.activity(d.op(),id,n);
            }
            case "act"->switch(id){
                case "eat","defend"->new Combat(id,1);
                case "water"->new PoolCaster();
                case "shore"->new WaterCrossing(m.player.blockPosition());
                case "torch"->new PlaceLight();
                case "sleep"->new Find("bed",true);
                case "return"->require(Quarry.pendingReturn(m),"没有待恢复的矿道");
                case "retrieve"->require(Smelter.pendingRecovery(m),"附近没有待取回的熔炼批次");
                default->throw new IllegalStateException("未知交互");
            };
            default->throw new IllegalStateException("未知技能");
        };
    }
    private static RunStep require(RunStep step,String reason){if(step==null)throw new IllegalStateException(reason);return step;}
    static final class Collect implements RunStep {
        final String id;final int want;
        final Set<Integer> missed=new HashSet<>();
        DropPickup pickup;int ticks,wait;
        Collect(String id,int want){this.id=id;this.want=want;}
        public String status(){return pickup==null?"核对背包 · "+id:pickup.status();}
        public void cancel(Minecraft m){if(pickup!=null)pickup.cancel(m);}
        public boolean tick(Minecraft m){
            if(count(m,id)>=want){cancel(m);return true;}
            if(++ticks>1200)throw new IllegalStateException("拾取超时");
            var p=m.player;
            if(pickup==null){
                var e=DropPickup.choose(m,m.level.getEntitiesOfClass(ItemEntity.class,p.getBoundingBox().inflate(14,6,14),it->{
                    var name=SurvivalHands.item(it.getItem());
                    return it.isAlive()&&!missed.contains(it.getId())&&p.distanceToSqr(it)<225
                        &&(name.equals(id)||id.equals("log")&&name.endsWith("_log")||id.equals("planks")&&name.endsWith("_planks"));
                }));
                if(e==null){
                    if(++wait>12)throw new IllegalStateException("附近没有可拾取的 "+id);
                    return false;
                }
                wait=0;pickup=e;
            }
            try{if(pickup.tick(m))pickup=null;}
            catch(IllegalStateException ex){missed.add(pickup.item.getId());pickup.cancel(m);pickup=null;}
            return false;
        }
    }
    private static final class PlaceLight implements RunStep {
        final MineLight light=new MineLight();
        public String status(){return light.status();}
        public void cancel(Minecraft m){light.cancel(m);}
        public boolean tick(Minecraft m){
            if(light.placed())return true;
            if(!light.tick(m,null,true))throw new IllegalStateException("缺火把或没有安全放置点");
            return false;
        }
    }
    private static final class Find implements RunStep {
        final String id;final boolean sleep;Navigator path;BlockPos target;int wait;
        Find(String id,boolean sleep){this.id=id;this.sleep=sleep;}
        public String status(){return path!=null?path.status():sleep?"已上床休息":"已靠近 "+id;}
        public boolean ownsScreen(Minecraft m){return sleep&&wait>0&&m.player!=null&&m.player.isSleeping();}
        public void cancel(Minecraft m){if(path!=null)path.cancel(m);}
        public boolean tick(Minecraft m){
            if(sleep&&!Control.cfg.allowBed)throw new IllegalStateException("已在操作反馈中禁用床交互");
            if(sleep&&m.level.dimension()!=Level.OVERWORLD)throw new IllegalStateException("仅可在主世界使用床");
            if(target==null){
                var here=m.player.blockPosition();
                target=GateRoute.nearest(m,state->id.equals("bed")?state.getBlock() instanceof BedBlock:
                    !state.isAir()&&BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(id),
                    3,Set.of(),q->q.distSqr(here)<=48*48&&Math.abs(q.getY()-here.getY())<=10);
                if(target==null)throw new IllegalStateException("附近未找到 "+id);
                path=new Navigator(target,2);
            }
            if(path!=null){if(!path.tick(m))return false;path=null;}
            if(!sleep)return true;
            if(m.player.isSleeping())return true;
            if(wait++==0){
                var hit=SurvivalHands.trace(m,target,false);
                if(hit==null||!(m.level.getBlockState(target).getBlock() instanceof BedBlock))throw new IllegalStateException("无法触及床");
                SurvivalHands.use(m,hit);
            }
            if(wait>36)throw new IllegalStateException("未能入睡，请检查时间与周围威胁");
            return false;
        }
    }
    static final class Feed implements RunStep {
        final String species;final int want;int fed,ticks,wait,before;
        final Set<Integer> visited=new HashSet<>();
        Navigator nav;Animal animal;String food;
        Feed(String species,int n){this.species=species;want=n;}
        public String status(){return "喂食 "+species+" "+fed+"/"+want;}
        public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);}
        public boolean tick(Minecraft m){
            if(++ticks>1200)throw new IllegalStateException("喂食超时");
            var p=m.player;
            if(wait>0){
                if(count(m,food)<before){
                    fed++;wait=0;animal=null;return fed>=want;
                }
                if(--wait==0)animal=null;
                return false;
            }
            if(animal==null){
                animal=m.level.getEntitiesOfClass(Animal.class,p.getBoundingBox().inflate(16),a->a.isAlive()&&!a.isBaby()
                    &&Combat.id(a).equals(species)&&!visited.contains(a.getId())&&p.hasLineOfSight(a))
                    .stream().min(Comparator.comparingDouble(p::distanceToSqr)).orElseThrow(()->new IllegalStateException("没有可喂食的 "+species));
                visited.add(animal.getId());food=null;
                for(int i=0;i<36;i++){
                    var stack=p.getInventory().getItem(i);
                    if(animal.isFood(stack)&&stack.getCustomName()==null&&Workshop.usable(m,SurvivalHands.item(stack))>0){food=SurvivalHands.item(stack);break;}
                }
                if(food==null)throw new IllegalStateException("缺少动物接受的食物");
            }
            if(!animal.isAlive())throw new IllegalStateException("目标已离开");
            if(!p.isWithinEntityInteractionRange(animal,0)||!p.hasLineOfSight(animal)){
                if(nav==null)nav=new Navigator(animal.blockPosition(),1.5);
                if(nav.tick(m))nav=null;
                return false;
            }
            cancel(m);nav=null;
            if(!Combat.equip(m,food))return false;
            if(!animal.isFood(p.getMainHandItem())||p.getMainHandItem().getCustomName()!=null)throw new IllegalStateException("请准备普通饲料");
            before=count(m,food);Combat.face(m,animal.getBoundingBox().getCenter().subtract(p.getEyePosition()));
            m.gameMode.interact(p,animal,new EntityHitResult(animal),InteractionHand.MAIN_HAND);
            wait=12;return false;
        }
    }
}
