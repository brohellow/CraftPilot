package cn.craftpilot;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

/**
 * Client only. One crafting operation at a time, including its prerequisites.
 * Coordinates are real menu slot indices. A click sequence never spans a tick
 * with items on the cursor, and the server's result must match before taking it.
 */
final class Workshop implements RunStep {
    private static final String TABLE="crafting_table";
    private static final Set<String> WOOD=Set.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","crimson","warped");
    private static final Map<String,String> TOOL_SHAPES=Map.of(
        "pickaxe","MMM/ S / S ", "axe","MM/MS/ S", "hoe","MM/ S/ S", "sword","M/M/S", "shovel","M/S/S");
    private static final Map<String,String> MATERIALS=Map.of(
        "wooden","planks","stone","stone_material","iron","iron_ingot","diamond","diamond","golden","gold_ingot","copper","copper_ingot");
    private static final Map<String,Integer> YIELDS=new ConcurrentHashMap<>();
    private static final Map<String,Optional<Recipe>> GAME_RECIPES=new ConcurrentHashMap<>();
    private record Recipe(String output,String material,String shape,Map<Character,String> ingredients) {
        Recipe(String output,String material,String shape){this(output,material,shape,Map.of());}
        String ingredient(char c){
            if(!ingredients.isEmpty())return ingredients.get(c);
            return switch(c){
                case 'M' -> material;
                case 'S' -> "stick";
                case 'F' -> "feather";
                case 'I' -> "iron_ingot";
                case 'P' -> "blaze_powder";
                case 'A' -> "apple";
                default -> throw new IllegalArgumentException("未知配方符号 "+c);
            };
        }
        boolean bench(){String[] rows=shape.split("/");return rows.length>2 || rows[0].length()>2;}
        int need(char token){return (int)shape.chars().filter(c->c==token).count();}
    }
    private record Cell(int index,String item){}
    private static String clean(String item){
        if(item==null)throw new IllegalStateException("未指定物品");
        String id=item.strip().toLowerCase(Locale.ROOT).replaceFirst("^minecraft:","");
        if(!id.matches("[a-z0-9_]{1,64}"))throw new IllegalStateException("物品名称无效");
        return id;
    }
    private static Recipe recipe(String id){
        if(id.equals("planks"))return new Recipe(id,"log","M");
        if(id.endsWith("_planks")){
            String species=id.substring(0,id.length()-7);
            if(WOOD.contains(species))return new Recipe(id,species+(Set.of("crimson","warped").contains(species)?"_stem":"_log"),"M");
        }
        var direct=switch(id){
            case "honey_block"->new Recipe("honey_block","honey_bottle","MM/MM");
            case "cake"->new Recipe("cake","","aaa/bcb/ddd",Map.of('a',"milk_bucket",'b',"sugar",'c',"egg",'d',"wheat"));
            case "stick" -> new Recipe(id,"planks","M/M");
            case TABLE -> new Recipe(id,"planks","MM/MM");
            case "chest" -> new Recipe(id,"planks","MMM/M M/MMM");
            case "furnace" -> new Recipe(id,"stone_material","MMM/M M/MMM");
            case "torch" -> new Recipe(id,"fuel","M/S");
            case "fishing_rod" -> new Recipe(id,"string","  S/ SM/S M");
            case "shears" -> new Recipe(id,"iron_ingot"," M/M ");
            case "iron_bars" -> new Recipe(id,"iron_ingot","MMM/MMM");
            case "rail" -> new Recipe(id,"iron_ingot","M M/MSM/M M");
            case "paper" -> new Recipe(id,"sugar_cane","MMM");
            case "golden_apple" -> new Recipe(id,"gold_ingot","MMM/MAM/MMM");
            case "hay_block" -> new Recipe(id,"wheat","MMM/MMM/MMM");
            case "ladder" -> new Recipe(id,"stick","M M/MMM/M M");
            case "bowl" -> new Recipe(id,"planks","M M/ M ");
            case "bow" -> new Recipe(id,"string"," SM/S M/ SM");
            case "arrow" -> new Recipe(id,"flint","M/S/F");
            case "iron_helmet" -> new Recipe(id,"iron_ingot","MMM/M M");
            case "iron_chestplate" -> new Recipe(id,"iron_ingot","M M/MMM/MMM");
            case "iron_leggings" -> new Recipe(id,"iron_ingot","MMM/M M/M M");
            case "iron_boots" -> new Recipe(id,"iron_ingot","M M/M M");
            case "flint_and_steel" -> new Recipe(id,"flint","MI");
            case "blaze_powder" -> new Recipe(id,"blaze_rod","M");
            case "ender_eye" -> new Recipe(id,"ender_pearl","MP");
            case "bucket" -> new Recipe(id,"iron_ingot","M M/ M ");
            case "shield" -> new Recipe(id,"planks","MIM/MMM/ M ");
            case "bread" -> new Recipe(id,"wheat","MMM");
            case "stone_bricks" -> new Recipe(id,"stone","MM/MM");
            case "bricks" -> new Recipe(id,"brick","MM/MM");
            case "sandstone" -> new Recipe(id,"sand","MM/MM");
            case "glass_pane" -> new Recipe(id,"glass","MMM/MMM");
            default -> null;
        };
        if(direct!=null)return direct;
        String[] tool=id.split("_",2);
        if(tool.length==2 && MATERIALS.containsKey(tool[0]) && TOOL_SHAPES.containsKey(tool[1]))
            return new Recipe(id,MATERIALS.get(tool[0]),TOOL_SHAPES.get(tool[1]));
        return GAME_RECIPES.computeIfAbsent(id,Workshop::readGameRecipe).orElse(null);
    }
    // Read only ordinary grid recipes from the installed game. No downloaded scripts or copied game data.
    private static String material(String name){
        return switch(name){
            case "#minecraft:planks"->"planks";
            case "#minecraft:coals"->"fuel";
            case "#minecraft:oak_logs","#minecraft:spruce_logs","#minecraft:birch_logs","#minecraft:dark_oak_logs","#minecraft:cherry_logs","#minecraft:acacia_logs","#minecraft:jungle_logs","#minecraft:mangrove_logs","#minecraft:pale_oak_logs"->name.substring(11,name.length()-1);
            case "#minecraft:crimson_stems","#minecraft:warped_stems"->name.substring(11,name.length()-1);
            case "#minecraft:stone_crafting_materials","#minecraft:stone_tool_materials"->"stone_material";
            case "#minecraft:logs","#minecraft:logs_that_burn"->"log";
            default->{
                if(!name.matches("minecraft:[a-z0-9_]+")||name.endsWith("_bucket")||name.endsWith("shulker_box")
                        ||name.endsWith("bundle"))throw new IllegalArgumentException("材料需要单独处理");
                yield name.substring(10);
            }
        };
    }
    private static Optional<Recipe> readGameRecipe(String id){
        try(var in=Workshop.class.getResourceAsStream("/data/minecraft/recipe/"+id+".json")){
            if(in==null)return Optional.empty();
            var json=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
            var result=json.getAsJsonObject("result");
            if(!result.get("id").getAsString().equals("minecraft:"+id)||result.has("components"))return Optional.empty();
            Map<Character,String> keys=new LinkedHashMap<>();
            var pattern=new StringJoiner("/");
            switch(json.get("type").getAsString()){
                case "minecraft:crafting_shaped"->{
                    for(var e:json.getAsJsonObject("key").entrySet()){
                        if(e.getKey().length()!=1||" /".contains(e.getKey()))return Optional.empty();
                        keys.put(e.getKey().charAt(0),material(e.getValue().getAsString()));
                    }
                    var rows=json.getAsJsonArray("pattern");
                    if(rows.isEmpty()||rows.size()>3)return Optional.empty();
                    for(var row:rows){
                        String line=row.getAsString();
                        if(line.isEmpty()||line.length()>3||line.length()!=rows.get(0).getAsString().length())return Optional.empty();
                        for(char token:line.toCharArray())if(token!=' '&&!keys.containsKey(token))return Optional.empty();
                        pattern.add(line);
                    }
                }
                case "minecraft:crafting_shapeless"->{
                    var items=json.getAsJsonArray("ingredients");
                    if(items.isEmpty()||items.size()>9)return Optional.empty();
                    int width=items.size()<=4?2:3;
                    for(int i=0;i<items.size();i+=width){
                        var line=new StringBuilder();
                        for(int k=i;k<i+width;k++){
                            if(k>=items.size()){line.append(' ');continue;}
                            char token=(char)('a'+k);line.append(token);keys.put(token,material(items.get(k).getAsString()));
                        }
                        pattern.add(line);
                    }
                }
                default->{return Optional.empty();}
            }
            if(keys.isEmpty()||keys.containsValue(id))return Optional.empty();
            int batch=result.has("count")?result.get("count").getAsInt():1;
            if(batch<1||batch>99)return Optional.empty();
            YIELDS.put(id,batch);
            return Optional.of(new Recipe(id,"",pattern.toString(),Map.copyOf(keys)));
        }catch(Exception unsupported){return Optional.empty();}
    }
    static boolean supports(String item){
        try{return recipe(clean(item))!=null;}catch(IllegalStateException e){return false;}
    }
    private static boolean matches(ItemStack s,String id){
        if(s.isEmpty())return false;
        var name=BuiltInRegistries.ITEM.getKey(s.getItem());
        if(!name.getNamespace().equals("minecraft"))return false;
        String path=name.getPath();
        return switch(id){
            case "planks" -> path.endsWith("_planks");
            case "log","logs" -> path.endsWith("_log")||path.equals("crimson_stem")||path.equals("warped_stem");
            case "fuel" -> path.equals("coal")||path.equals("charcoal");
            case "stone_material" -> path.equals("cobblestone")||path.equals("blackstone")||path.equals("cobbled_deepslate");
            default -> path.equals(id);
        };
    }
    static int count(Minecraft m,String item){
        return quantity(m,clean(item),false);
    }
    static int usable(Minecraft m,String item){return quantity(m,item,true);}
    private static int quantity(Minecraft m,String id,boolean ingredientsOnly){
        var inv=m.player.getInventory();int n=0;
        for(int i=0;i<36;i++){
            ItemStack s=inv.getItem(i);
            if(matches(s,id) && (!ingredientsOnly || plain(s)))n+=s.getCount();
        }
        if(!ingredientsOnly)return n;
        int own=Math.max(0,n-Intent.reserve(id));String group=ProtectedStacks.group(id);
        if(!group.equals(id)&&Intent.reserve(group)>0)own=Math.min(own,quantity(m,group,true));
        if(Set.of("log","planks","fuel","stone_material").contains(id)){
            var byId=new HashMap<String,Integer>();
            for(int i=0;i<36;i++){var stack=inv.getItem(i);if(matches(stack,id)&&plain(stack))byId.merge(SurvivalHands.item(stack),stack.getCount(),Integer::sum);}
            int free=0;for(var e:byId.entrySet())free+=Math.max(0,e.getValue()-Intent.reserve(e.getKey()));
            own=Math.min(own,free);
        }
        return own;
    }
    private static boolean plain(ItemStack s){return s.getCustomName()==null && !s.isEnchanted() && s.getComponentsPatch().isEmpty()&&!ProtectedStacks.locked(s);}
    private static Slot find(Minecraft m,AbstractContainerMenu menu,String id,boolean plainOnly){
        Slot best=null;
        for(Slot slot:menu.slots){
            if(slot.container!=m.player.getInventory() || slot.getContainerSlot()>=36 || !slot.mayPickup(m.player))continue;
            var stack=slot.getItem();
            if(!matches(stack,id) || ProtectedStacks.locked(stack) || (plainOnly && (!plain(stack)||usable(m,id)<1||usable(m,SurvivalHands.item(stack))<1)))continue;
            if(best==null || stack.getCount()<best.getItem().getCount())best=slot;
        }
        return best;
    }
    private static void click(Minecraft m,AbstractContainerMenu menu,int index,int button,ContainerInput type){
        if(m.player.containerMenu!=menu || index<0 || index>=menu.slots.size())throw new IllegalStateException("容器已切换，停止操作");
        m.gameMode.handleContainerInput(menu.containerId,index,button,type,m.player);
    }
    private final String target;
    private final int amount,hotbar;
    private String message="检查背包";
    private AbstractCraftingMenu batchMenu;
    private CraftingMenu owned;
    private Recipe batch;
    private final Deque<Cell> cells=new ArrayDeque<>();
    private int ticks,delay,timeout,previous,remainderBefore;
    private boolean opening,placing,taken,equipping,closed;
    private BlockPos tablePos;
    Workshop(String item,int count){this(item,count,0);}
    private Workshop(String item,int count,int slot){
        target=clean(item);amount=count;hotbar=slot;
        if(slot==0 && recipe(target)==null)throw new IllegalStateException("暂不支持这个配方："+target);
        if(count<1 || count>256)throw new IllegalStateException("数量范围为 1 到 256");
    }
    private boolean plainOnly;
    static Workshop equipPlain(String item,int slot){
        Workshop action=equip(item,slot);action.plainOnly=true;return action;
    }
    static Workshop equip(String item,int slot){
        if(slot<1||slot>9)throw new IllegalStateException("快捷栏编号应在 1 到 9 之间");
        return new Workshop(item,1,slot);
    }
    public String status(){return message;}
    public boolean ownsScreen(Minecraft m){
        return m.player!=null && m.gui.screen() instanceof CraftingScreen screen
            && screen.getMenu()==m.player.containerMenu && (opening || owned==screen.getMenu());
    }
    private static void ready(AbstractCraftingMenu menu){
        if(!menu.getCarried().isEmpty())throw new IllegalStateException("请先放下鼠标上的物品");
        if(menu.getInputGridSlots().stream().anyMatch(Slot::hasItem))throw new IllegalStateException("合成格已有物品，请先收回");
    }
    public void cancel(Minecraft m){
        closed=true;
        if(m.player==null || m.gameMode==null)return;
        if(ownsScreen(m)){m.player.closeContainer();return;}
        // Return only the ingredients we placed in an originally empty 2x2 grid.
        if(batchMenu==m.player.inventoryMenu && batchMenu==m.player.containerMenu && batchMenu.getCarried().isEmpty()){
            for(Slot in:batchMenu.getInputGridSlots())if(in.hasItem())click(m,batchMenu,in.index,0,ContainerInput.QUICK_MOVE);
        }
    }
    private boolean finish(Minecraft m){
        message=hotbar==0?"合成完成，背包中有 "+count(m,target)+" 个 "+target:"已装备到第 "+hotbar+" 格";
        cancel(m);return true;
    }
    private static void swap(Minecraft m,String id,int index,boolean plainOnly){
        var menu=m.player.inventoryMenu;
        ready(menu);
        if(m.player.containerMenu!=menu)throw new IllegalStateException("请关闭其他容器");
        if(Control.cfg.protectedSlots.contains(index)||ProtectedStacks.locked(m.player.getInventory().getItem(index)))throw new IllegalStateException("目标快捷栏已锁定");
        Slot s=find(m,menu,id,plainOnly);
        if(s==null)throw new IllegalStateException("背包缺少 "+id);
        if(s.getContainerSlot()!=index)click(m,menu,s.index,index,ContainerInput.SWAP);
        m.player.getInventory().setSelectedSlot(index);
    }
    static int outputPerBatch(String id){
        return YIELDS.getOrDefault(id,switch(id){
            case "stick","torch","arrow","bowl"->4;
            case "ladder","paper"->3;case "stone_bricks"->4;case "iron_bars","rail"->16;case "blaze_powder"->2;
            default->id.equals("planks")||id.endsWith("_planks")?4:1;
        });
    }
    static Map<String,Integer> shortage(Minecraft m,String id,int n){return order(m,List.of(Directive.make("craft",id,n)));}
    static Map<String,Integer> order(Minecraft m,List<Directive> steps){
        var pool=new TreeMap<String,Integer>();var needs=new LinkedHashMap<String,Integer>();var missing=new TreeMap<String,Integer>();
        for(int i=0;i<36;i++){
            var stack=m.player.getInventory().getItem(i);
            if(stack.isEmpty()||!plain(stack))continue;
            var id=SurvivalHands.item(stack);
            if(id.matches("[a-z0-9_]{1,64}"))pool.putIfAbsent(id,usable(m,id));
        }
        for(String group:List.of("log","planks","fuel","stone_material")){
            int excess=pool.entrySet().stream().filter(e->ProtectedStacks.group(e.getKey()).equals(group)).mapToInt(Map.Entry::getValue).sum()-usable(m,group);
            if(excess>0)consume(pool,group,excess);
        }
        for(var step:steps)if(step.op().equals("craft"))needs.merge(step.item(),step.n(),Math::max);
        boolean bench=nearTable(m)||usable(m,TABLE)>0;
        var ordered=new ArrayList<>(needs.keySet());
        ordered.sort(Comparator.comparingInt(id->Set.of("planks","log","fuel","stone_material").contains(id)?1:0));
        int[] budget={512,bench?1:0};
        for(String id:ordered)require(id,needs.get(id),pool,missing,new HashSet<>(),budget);
        return missing;
    }
    private static int consume(Map<String,Integer> pool,String id,int n){
        for(var e:pool.entrySet()){
            if(n<=0)break;
            if(!e.getKey().equals(id)&&!ProtectedStacks.group(e.getKey()).equals(id))continue;
            int take=Math.min(e.getValue(),n);e.setValue(e.getValue()-take);n-=take;
        }
        return n;
    }
    private static void require(String id,int n,Map<String,Integer> pool,Map<String,Integer> missing,Set<String> stack,int[] budget){
        n=consume(pool,id,n);if(n<=0)return;
        if(--budget[0]<0||stack.size()>=12||!stack.add(id))throw new IllegalStateException("配方过深或循环 "+id);
        var r=recipe(id);
        if(r==null){missing.merge(id,n,Math::addExact);stack.remove(id);return;}
        if(r.bench()&&budget[1]==0){budget[1]=1;require(TABLE,1,pool,missing,stack,budget);}
        if(id.equals(TABLE))budget[1]=1;
        int units=outputPerBatch(id),batches=(n+units-1)/units;
        var required=new TreeMap<String,Integer>();
        for(char t:r.shape.toCharArray())if(t!=' '&&t!='/')required.merge(r.ingredient(t),batches,Math::addExact);
        var ingredients=new ArrayList<>(required.keySet());
        ingredients.sort(Comparator.comparingInt(k->Set.of("planks","log","stone_material","fuel").contains(k)?1:0));
        for(String k:ingredients)require(k,required.get(k),pool,missing,stack,budget);
        stack.remove(id);
        pool.merge(id,Math.multiplyExact(batches,units)-n,Math::addExact);
    }
    private static Recipe nextRecipe(Minecraft m,String item){return nextRecipe(m,item,new HashSet<>());}
    private static Recipe nextRecipe(Minecraft m,String item,Set<String> seen){
        if(seen.size()>12||!seen.add(item))throw new IllegalStateException("避免循环合成 "+item);
        Recipe r=recipe(item);
        if(r==null)throw new IllegalStateException("缺少材料 "+item);
        if(!r.ingredients.isEmpty()){
            var required=new LinkedHashMap<String,Integer>();
            for(char token:r.shape.toCharArray())if(token!=' '&&token!='/')required.merge(r.ingredient(token),1,Integer::sum);
            for(var entry:required.entrySet()){
                String id=entry.getKey();
                if(quantity(m,id,true)>=entry.getValue())continue;
                if(recipe(id)!=null)return nextRecipe(m,id,seen);
                throw new IllegalStateException("缺少材料 "+id+"，需要 "+entry.getValue()+" 个");
            }
            return r;
        }
        for(char token:new char[]{'S','F','I','P','A'}){
            int required=r.need(token);
            if(required==0)continue;
            String ingredient=r.ingredient(token);
            if(required<=quantity(m,ingredient,true))continue;
            if(Set.of("stick","blaze_powder").contains(ingredient))return nextRecipe(m,ingredient,seen);
            throw new IllegalStateException("缺少材料 "+ingredient+"，需要 "+required+" 个");
        }
        if(r.need('M')>quantity(m,r.material,true)){
            if(r.material.equals("planks")||r.material.endsWith("_planks"))return nextRecipe(m,r.material,seen);
            if(r.material.equals("log")||r.material.endsWith("_log")||r.material.endsWith("_stem"))
                throw new IllegalStateException("缺少原木，请采集后继续合成 "+item);
            throw new IllegalStateException("缺少材料 "+r.material+"，需要 "+r.need('M')+" 个");
        }
        return r;
    }
    private void startBatch(Minecraft m,AbstractCraftingMenu menu,Recipe r){
        ready(menu);
        if(m.player.getInventory().getFreeSlot()<0)throw new IllegalStateException("背包已满，请至少空出一格");
        batchMenu=menu;batch=r;taken=false;cells.clear();
        previous=count(m,r.output);timeout=0;
        remainderBefore=switch(r.output){case "cake"->count(m,"bucket");case "honey_block"->count(m,"glass_bottle");default->0;};
        String[] rows=r.shape.split("/");
        for(int y=0;y<rows.length;y++)for(int x=0;x<rows[y].length();x++){
            char token=rows[y].charAt(x);
            if(token==' ')continue;
            Slot in=menu.getInputGridSlots().get(y*menu.getGridWidth()+x);
            cells.add(new Cell(in.index,r.ingredient(token)));
        }
        message=(r.bench()?"工作台合成 ":"背包合成 ")+r.output;
    }
    private void craft(Minecraft m){
        if(m.player.containerMenu!=batchMenu)throw new IllegalStateException("合成界面已关闭");
        if(!batchMenu.getCarried().isEmpty())throw new IllegalStateException("鼠标物品发生变化，暂停合成");
        if(++timeout>100)throw new IllegalStateException("未收到合成结果："+batch.output);
        if(taken){
            if(batch.output.equals("cake")||batch.output.equals("honey_block")){
                for(var cell:batchMenu.getInputGridSlots())if(cell.hasItem()){
                    if(!matches(cell.getItem(),batch.output.equals("cake")?"bucket":"glass_bottle"))throw new IllegalStateException("非预期合成余料");
                    click(m,batchMenu,cell.index,0,ContainerInput.QUICK_MOVE);delay=3;return;
                }
            }
            if(count(m,batch.output)>previous && batchMenu.getInputGridSlots().stream().noneMatch(Slot::hasItem)){
                if(batch.output.equals("cake")&&count(m,"bucket")<remainderBefore+3||batch.output.equals("honey_block")&&count(m,"glass_bottle")<remainderBefore+4){
                    if(timeout>70)throw new IllegalStateException("未确认全部容器余料回到背包，请核对");return;
                }
                batch=null;batchMenu=null;delay=2;
            }
            return;
        }
        if(!cells.isEmpty()){
            Cell cell=cells.remove();
            Slot source=find(m,batchMenu,cell.item,true);
            if(source==null || batchMenu.getSlot(cell.index).hasItem())throw new IllegalStateException("合成材料已发生变化");
            click(m,batchMenu,source.index,0,ContainerInput.PICKUP);
            if(batchMenu.getCarried().isEmpty())throw new IllegalStateException("无法拿起材料");
            click(m,batchMenu,cell.index,1,ContainerInput.PICKUP);
            if(!batchMenu.getCarried().isEmpty())click(m,batchMenu,source.index,0,ContainerInput.PICKUP);
            if(!matches(batchMenu.getSlot(cell.index).getItem(),cell.item) || !batchMenu.getCarried().isEmpty())
                throw new IllegalStateException("合成格未正确放入材料");
            delay=1;return;
        }
        Slot result=batchMenu.getResultSlot();
        if(matches(result.getItem(),batch.output)){
            click(m,batchMenu,result.index,0,ContainerInput.QUICK_MOVE);
            taken=true;delay=4;
        }
    }

    private static BlockHitResult trace(Minecraft m,BlockPos support,boolean top){
        Vec3 eye=m.player.getEyePosition();
        Vec3 point=Vec3.atCenterOf(support).add(0,top?0.499:0,0);
        if(point.distanceTo(eye)>m.player.blockInteractionRange())return null;
        BlockHitResult hit=m.level.clip(new ClipContext(eye,point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,m.player));
        return hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(support)
            && (!top || hit.getDirection()==Direction.UP)?hit:null;
    }
    static boolean nearTable(Minecraft m){return table(m)!=null;}
    private static BlockHitResult table(Minecraft m){
        for(BlockPos pos:BlockPos.withinManhattan(m.player.blockPosition(),4,3,4)){
            if(!m.level.getBlockState(pos).is(Blocks.CRAFTING_TABLE))continue;
            var hit=trace(m,pos,false);
            if(hit!=null)return hit;
        }
        return null;
    }
    private static BlockHitResult freeSpot(Minecraft m){
        var p=m.player;
        for(BlockPos pos:BlockPos.withinManhattan(p.blockPosition(),2,0,2)){
            if(!m.level.getBlockState(pos).isAir() || !m.level.getBlockState(pos.above()).isAir()
                || p.getBoundingBox().intersects(new AABB(pos)) || !m.level.getEntities(p,new AABB(pos),e->e.isAlive()).isEmpty())continue;
            var below=pos.below();var support=m.level.getBlockState(below);
            boolean naturalCanopy=RunRecorder.progression(m)&&Boolean.getBoolean("pilot.canopyTrial")
                &&support.is(net.minecraft.tags.BlockTags.LEAVES)&&support.getFluidState().isEmpty()
                &&support.isCollisionShapeFullBlock(m.level,below)&&!Atlas.forbidden(pos)&&!Atlas.forbidden(below)
                &&new Navigator.Terrain(m.level).stand(pos)&&m.level.getBlockState(m.player.blockPosition().below()).is(net.minecraft.tags.BlockTags.LEAVES);
            if((!support.isFaceSturdy(m.level,below,Direction.UP)&&!naturalCanopy) || support.hasBlockEntity())continue;
            var hit=trace(m,below,true);
            if(hit!=null)return hit;
        }
        throw new IllegalStateException("周围没有可放工作台的空地");
    }
    private static void use(Minecraft m,BlockHitResult hit){
        var p=m.player;Vec3 d=hit.getLocation().subtract(p.getEyePosition());
        p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
        var result=m.gameMode.useItemOn(p,InteractionHand.MAIN_HAND,hit);
        if(!result.consumesAction())throw new IllegalStateException("工作台交互被拒绝");
        p.swing(InteractionHand.MAIN_HAND);
    }
    public boolean tick(Minecraft m){
        if(closed)throw new IllegalStateException("合成任务已关闭");
        var p=m.player;
        if(p==null || m.level==null || m.gameMode==null)throw new IllegalStateException("世界已关闭");
        if(++ticks>9000)throw new IllegalStateException("合成超时");
        if(m.gui.screen()!=null && !ownsScreen(m))throw new IllegalStateException("其他界面已打开");
        if(owned!=null && p.containerMenu!=owned)throw new IllegalStateException("工作台已关闭");
        if(delay>0){delay--;return false;}
        if(opening){
            if(ownsScreen(m) && p.containerMenu instanceof CraftingMenu menu){
                owned=menu;opening=false;delay=3;return false;
            }
            if(++timeout>60)throw new IllegalStateException("未能打开工作台");
            return false;
        }
        if(placing){
            if(m.level.getBlockState(tablePos).is(Blocks.CRAFTING_TABLE)){placing=false;delay=2;return false;}
            if(++timeout>40)throw new IllegalStateException("工作台放置未生效");
            return false;
        }
        if(batch!=null){craft(m);return false;}
        if(p.containerMenu!=p.inventoryMenu && p.containerMenu!=owned)throw new IllegalStateException("请先关闭容器");
        if(hotbar!=0){
            if(!equipping){
                message="移动到快捷栏第 "+hotbar+" 格";
                swap(m,target,hotbar-1,plainOnly);equipping=true;delay=4;return false;
            }
            if(!matches(p.getMainHandItem(),target))throw new IllegalStateException("快捷栏交换未生效");
            return finish(m);
        }
        if(count(m,target)>=amount)return finish(m);
        if(owned==null&&(recipe(target).bench()||nextRecipe(m,target).bench())){
            var existing=table(m);
            if(existing!=null){
                if(p.isShiftKeyDown())throw new IllegalStateException("请松开潜行键");
                message="打开工作台";use(m,existing);opening=true;timeout=0;return false;
            }
            if(quantity(m,TABLE,true)==0){
                startBatch(m,p.inventoryMenu,nextRecipe(m,TABLE));return false;
            }
            if(!matches(p.getMainHandItem(),TABLE) || !plain(p.getMainHandItem())){
                int free=p.getInventory().getFreeSlot();
                swap(m,TABLE,free>=0 && free<9?free:p.getInventory().getSelectedSlot(),true);
                message="取出工作台";delay=3;return false;
            }
            if(!p.onGround())throw new IllegalStateException("请先站稳再放置工作台");
            var top=freeSpot(m);tablePos=top.getBlockPos().above();
            message="放置工作台";use(m,top);placing=true;timeout=0;delay=4;
            return false;
        }
        startBatch(m,owned!=null?owned:p.inventoryMenu,nextRecipe(m,target));
        return false;
    }
}
