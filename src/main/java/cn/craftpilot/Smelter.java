package cn.craftpilot;

import java.util.*;
import java.nio.file.*;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.FurnaceScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import static cn.craftpilot.SurvivalHands.*;

/** Loads a real, empty furnace, waits for server output, then verifies the player's inventory. */
final class Smelter implements RunStep {
    private static final Map<String,String> RECIPES=Map.ofEntries(
        Map.entry("raw_iron","iron_ingot"),Map.entry("raw_gold","gold_ingot"),
        Map.entry("raw_copper","copper_ingot"),Map.entry("log","charcoal"),
        Map.entry("beef","cooked_beef"),Map.entry("chicken","cooked_chicken"),
        Map.entry("mutton","cooked_mutton"),Map.entry("porkchop","cooked_porkchop"),
        Map.entry("rabbit","cooked_rabbit"),Map.entry("potato","baked_potato"),
        Map.entry("cod","cooked_cod"),Map.entry("salmon","cooked_salmon"),
        Map.entry("cobblestone","stone"),Map.entry("sand","glass"));
    /** Only a furnace we placed may be reused. Counts cover one outstanding batch, never the whole inventory. */
    private record Batch(String recipe,String raw,int remaining,String fuel) {
        boolean valid(){
            return recipe!=null && RECIPES.containsKey(recipe) && raw!=null && fuel!=null && remaining>=1 && remaining<=8
                && (recipe.equals("log")?raw.matches("[a-z_]+_log"):recipe.equals(raw))
                && (fuel.isEmpty() || fuel.equals("coal") || fuel.equals("charcoal") || fuel.matches("[a-z_]+_planks"));
        }
        boolean accepts(ItemStack in,ItemStack burn,ItemStack result){
            return valid() && in.getCount()+result.getCount()==remaining
                && (in.isEmpty() || matches(raw,in)) && (result.isEmpty() || matches(RECIPES.get(recipe),result))
                && (burn.isEmpty() || burn.getCount()==1 && !fuel.isEmpty() && matches(fuel,burn));
        }
    }
    private record Station(String dimension,Journey.Point point,String facing,Batch batch,String block) {
        boolean present(Minecraft m){
            if(!m.level.dimension().identifier().toString().equals(dimension)||point==null)return false;
            var pos=point.pos();
            if(!m.level.isInWorldBounds(pos)||!m.level.isLoaded(pos))return false;
            var s=m.level.getBlockState(pos);
            return (block==null?s.is(Blocks.FURNACE):block.equals(Pilot.block(m,pos))&&s.getBlock() instanceof AbstractFurnaceBlock)&&s.getValue(AbstractFurnaceBlock.FACING).getName().equals(facing);
        }
    }
    private static final Map<Path,List<Station>> books=new HashMap<>();
    private static Path file(Minecraft m){
        var path=Journey.path(m);
        return path.resolveSibling(path.getFileName().toString().replace(".json",".furnaces.json"));
    }
    private static List<Station> stations(Path path){
        return books.computeIfAbsent(path,f->{
            List<Station> list=new ArrayList<>();
            try{
                if(Files.isRegularFile(f)&&Files.size(f)<64000){
                    var data=Journal.JSON.fromJson(Files.readString(f),Station[].class);
                    if(data!=null&&data.length<=48)for(var station:data)
                        if(station!=null&&station.point!=null&&station.dimension!=null&&station.facing!=null
                            &&(station.batch==null||station.batch.valid()))list.add(station);
                }
            }catch(Exception ignored){list.clear();}
            return list;
        });
    }
    private Station station;
    private Path book;
    private boolean recovering,returnSent;
    private final Map<String,Integer> returning=new HashMap<>();
    private void record(Batch batch){
        var list=stations(book);
        list.remove(station);
        station=new Station(station.dimension,station.point,station.facing,batch,station.block);
        list.add(station);
        while(list.size()>48)list.removeFirst();
        Journal.save(book,list);
    }
    private void forget(){
        if(station!=null){
            var list=stations(book);list.remove(station);Journal.save(book,list);station=null;
        }
    }
    static void authorize(Minecraft m,BlockPos q){
        var s=m.level.getBlockState(q);
        if(!s.is(Blocks.FURNACE)&&!s.is(Blocks.SMOKER)&&!s.is(Blocks.BLAST_FURNACE))throw new IllegalStateException("请对准熔炉、高炉或烟熏炉");
        var path=file(m);var list=stations(path);
        for(var old:list)if(old.point.pos().equals(q)&&old.present(m)){
            if(old.batch!=null)throw new IllegalStateException("此炉仍有未取回批次");return;
        }
        if(list.size()>=48)throw new IllegalStateException("工位登记数量达到上限");
        list.add(new Station(m.level.dimension().identifier().toString(),new Journey.Point(q),s.getValue(AbstractFurnaceBlock.FACING).getName(),null,Pilot.block(m,q)));
        Journal.save(path,list);
    }
    static boolean accepts(Station s,String input){
        if(s.block==null||s.block.equals("minecraft:furnace"))return true;
        return s.block.equals("minecraft:blast_furnace")?input.startsWith("raw_"):
            s.block.equals("minecraft:smoker")&&Set.of("beef","porkchop","chicken","mutton","rabbit","potato","cod","salmon").contains(input);
    }
    private static Station findFurnace(Minecraft m,boolean pending){return findFurnace(m,pending,"");}
    private static Station findFurnace(Minecraft m,boolean pending,String input){
        if(m.player==null||m.level==null||!Sense.solo(m))return null;
        var here=m.player.blockPosition();
        for(var s:stations(file(m)).reversed()){
            var q=s.point.pos();
            if((input.isEmpty()||accepts(s,input))&&(s.batch!=null)==pending && q.distSqr(here)<36 && s.present(m) && trace(m,q,false)!=null)return s;
        }
        return null;
    }
    static Smelter pendingRecovery(Minecraft m){
        var site=findFurnace(m,true);
        if(site==null)return null;
        var task=new Smelter(site.batch.recipe,RECIPES.get(site.batch.recipe),site.batch.remaining);
        task.recovering=true;task.station=site;task.book=file(m);task.furnace=site.point.pos();
        task.message="核对中断的熔炼批次";
        return task;
    }
    static final class Fleet implements RunStep {
        final String raw,product;final int target;
        final List<Smelter> jobs=new ArrayList<>();int turn,age;Smelter current;
        Fleet(String id,int n){raw=id;product=output(id);target=n;}
        public boolean ownsScreen(Minecraft m){return current!=null&&current.ownsScreen(m);}
        public void cancel(Minecraft m){for(var task:jobs)task.cancel(m);}
        public String status(){return "分炉 "+jobs.size()+" 台 · "+(current==null?"检查批次":current.status());}
        public boolean tick(Minecraft m){
            if(++age>24000)throw new IllegalStateException("分炉任务超时");
            if(jobs.isEmpty()){
                int need=target-Workshop.count(m,product);if(need<=0)return true;
                var free=stations(file(m)).stream().filter(s->s.batch==null&&s.present(m)&&accepts(s,raw)&&trace(m,s.point.pos(),false)!=null).limit(Math.min(4,need)).toList();
                if(free.size()<2)throw new IllegalStateException("请先对准并授权至少两台适合该配方的空炉");
                if(Workshop.usable(m,raw)<need)throw new IllegalStateException("分炉原料不足");
                int remaining=need;
                for(int i=0;i<free.size();i++){
                    var s=free.get(i);int n=Math.min(8,(remaining+free.size()-i-1)/(free.size()-i));
                    var t=new Smelter(raw,product,target);t.station=s;t.book=file(m);t.furnace=s.point.pos();t.fleetCap=n;
                    remaining-=n;jobs.add(t);
                }
                if(remaining>0)throw new IllegalStateException("本轮每炉最多 8 件，请拆小批次");
            }
            if(current==null){current=jobs.get(turn%jobs.size());turn++;current.closed=false;current.wait=0;current.delay=4;current.checked=current.loaded;}
            var t=current;
            if(t.loaded&&t.station!=null&&t.station.batch==null&&t.expected<0){
                t.cancel(m);jobs.remove(t);current=null;
                if(jobs.isEmpty()&&Workshop.count(m,product)<target)throw new IllegalStateException("分炉产出不足");
                return jobs.isEmpty();
            }
            if(t.tick(m)){
                if(jobs.stream().anyMatch(a->a.station!=null&&a.station.batch!=null))throw new IllegalStateException("仍有未取回的熔炼物资");
                return Workshop.count(m,product)>=target;
            }
            if(t.station==null)throw new IllegalStateException("已授权熔炉被占用");
            if(t.owned!=null&&t.station.batch!=null&&t.delay==0&&t.owned.isLit()&&t.expected<0&&!t.owned.getSlot(2).hasItem()){
                t.loaded=true;t.cancel(m);current=null;
            }
            return false;
        }
    }
    int fleetCap=8;boolean loaded;
    private final String input,output;
    static String output(String input){return RECIPES.get(input);}
    private final int amount;
    private AbstractFurnaceMenu owned;
    private BlockPos furnace;
    private Workshop equip;
    private boolean placing,opening,checked,closed;
    private int ticks,delay,wait,stalled,expected=-1;
    private String message="寻找空熔炉";

    Smelter(String input,String output,int amount) {
        this.input=input.replaceFirst("^minecraft:","");
        this.output=output.replaceFirst("^minecraft:","");
        if(!this.output.equals(RECIPES.get(this.input)))throw new IllegalStateException("不支持的熔炼配方 "+input+" → "+output);
        if(amount<1 || amount>256)throw new IllegalStateException("熔炼目标数量应为 1 到 256");
        this.amount=amount;
    }
    public String status(){return message;}
    public boolean ownsScreen(Minecraft m) {
        return m.player!=null && m.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen && m.player.containerMenu instanceof AbstractFurnaceMenu
            && screen.getMenu()==m.player.containerMenu && (opening || owned==screen.getMenu());
    }
    public void cancel(Minecraft m) {
        if(equip!=null)equip.cancel(m);
        // Stop means stop. Leave the server's items in place and verify them on the next run.
        if(ownsScreen(m))m.player.closeContainer();
        closed=true;owned=null;opening=false;
    }
    static boolean nearby(Minecraft m){return findFurnace(m,false)!=null;}
    private boolean recover(Minecraft m){
        if(!owned.getCarried().isEmpty())throw new IllegalStateException("请先放下鼠标物品");
        if(!returnSent){
            var in=owned.getSlot(0).getItem();var burn=owned.getSlot(1).getItem();var out=owned.getSlot(2).getItem();
            if(!station.batch.accepts(in,burn,out)){
                forget();cancel(m);message="熔炉与中断记录不符，保留炉内物品";return true;
            }
            int free=0;
            for(int i=0;i<36;i++)if(m.player.getInventory().getItem(i).isEmpty())free++;
            for(var stack:List.of(in,burn,out))if(!stack.isEmpty())returning.merge(item(stack),stack.getCount(),Integer::sum);
            if(free<returning.size())throw new IllegalStateException("回收熔炉物品前请留出背包空间");
            returning.replaceAll((id,n)->Workshop.count(m,id)+n);
            // Remove the raw material first so the furnace cannot consume another one between ticks.
            for(int index:new int[]{0,2,1})if(owned.getSlot(index).hasItem())click(m,index,0,ContainerInput.QUICK_MOVE);
            message="取回中断的熔炼物资";returnSent=true;delay=5;wait=0;return false;
        }
        boolean empty=!owned.getSlot(0).hasItem()&&!owned.getSlot(1).hasItem()&&!owned.getSlot(2).hasItem();
        if(empty && returning.entrySet().stream().allMatch(e->Workshop.count(m,e.getKey())>=e.getValue())){
            record(null);cancel(m);message="已核对回收的熔炉物资";return true;
        }
        if(++wait>40)throw new IllegalStateException("取回熔炉物资后背包数量不符");
        return false;
    }
    private static boolean matches(String id,ItemStack s) {
        if(s.isEmpty() || !s.getComponentsPatch().isEmpty())return false;
        String path=item(s);
        return switch(id) {
            case "log" -> path.endsWith("_log") && !path.contains(":");
            case "fuel" -> path.equals("coal") || path.equals("charcoal");
            case "planks" -> path.endsWith("_planks") && !path.contains(":");
            default -> path.equals(id);
        };
    }
    private Slot find(Minecraft m,String id,int destination) {
        for(Slot slot:owned.slots) {
            if(slot.container!=m.player.getInventory() || slot.getContainerSlot()>=36 || !slot.mayPickup(m.player))continue;
            ItemStack stack=slot.getItem();
            if(matches(id,stack)&&Workshop.usable(m,id)>0&&Workshop.usable(m,item(stack))>0&&owned.getSlot(destination).mayPlace(stack))return slot;
        }
        return null;
    }
    private void click(Minecraft m,int slot,int button,ContainerInput type) {
        if(owned!=m.player.containerMenu)throw new IllegalStateException("熔炉界面已改变");
        m.gameMode.handleContainerInput(owned.containerId,slot,button,type,m.player);
    }
    private void insert(Minecraft m,Slot from,int to,int max) {
        Slot target=owned.getSlot(to);
        int n=Math.min(Math.min(from.getItem().getCount(),max),Workshop.usable(m,item(from.getItem())));
        if(to==0)n=Math.min(n,Workshop.usable(m,input));
        if(target.hasItem() || n<1 || !owned.getCarried().isEmpty())throw new IllegalStateException("熔炉物品发生变化");
        String id=item(from.getItem());
        click(m,from.index,0,ContainerInput.PICKUP);
        if(owned.getCarried().getCount()==n)click(m,to,0,ContainerInput.PICKUP);
        else for(int i=0;i<n && !owned.getCarried().isEmpty();i++)click(m,to,1,ContainerInput.PICKUP);
        if(!owned.getCarried().isEmpty())click(m,from.index,0,ContainerInput.PICKUP);
        if(!owned.getCarried().isEmpty() || !item(target.getItem()).equals(id) || target.getItem().getCount()!=n)
            throw new IllegalStateException("放入熔炉失败，请检查材料和配方");
        if(to==0)record(new Batch(input,id,n,""));
        else record(new Batch(input,station.batch.raw,station.batch.remaining,id));
        delay=4;
    }
    private Slot fuel(Minecraft m) {
        // Never burn the charcoal that the current batch is meant to produce.
        if(input.equals("log"))return find(m,"planks",1);
        var boards=find(m,"planks",1);
        if(boards!=null&&amount-Workshop.count(m,output)<=2)return boards;
        var s=find(m,"coal",1);
        if(s==null&&Workshop.usable(m,"charcoal")>1)s=find(m,"charcoal",1);
        return s!=null?s:find(m,"planks",1);
    }
    private void process(Minecraft m,int have) {
        if(!owned.getCarried().isEmpty())throw new IllegalStateException("鼠标上已有物品，暂停熔炼");
        if(!checked) {
            if(owned.getSlot(0).hasItem() || owned.getSlot(1).hasItem() || owned.getSlot(2).hasItem()) {
                forget();
                m.player.closeContainer();owned=null;delay=5;
                message="跳过已有物品的熔炉";return;
            }
            checked=true;
        }
        if(++stalled>620)throw new IllegalStateException("熔炉长时间没有产出，请检查配方和燃料");
        if(expected>=0) {
            if(have<expected) {
                if(++wait>60)throw new IllegalStateException("熔炼产物未进入背包，请留出空间");
                return;
            }
            stalled=0;expected=-1;
        }
        ItemStack raw=owned.getSlot(0).getItem(),burn=owned.getSlot(1).getItem(),result=owned.getSlot(2).getItem();
        if(station.batch==null ? !raw.isEmpty()||!burn.isEmpty()||!result.isEmpty()
                : !station.batch.accepts(raw,burn,result)){
            forget();throw new IllegalStateException("熔炉物品与投入记录不符，已停止");
        }
        if(!result.isEmpty()) {
            expected=have+result.getCount();wait=0;
            int received=result.getCount();
            click(m,2,0,ContainerInput.QUICK_MOVE);delay=4;
            if(owned.getSlot(2).hasItem())throw new IllegalStateException("背包已满，无法收取熔炼产物");
            int left=station.batch.remaining-received;
            record(left>0?new Batch(input,station.batch.raw,left,station.batch.fuel):null);
            message="收取 "+output;return;
        }
        if(raw.isEmpty()) {
            var source=find(m,input,0);
            if(source==null)throw new IllegalStateException("熔炼缺少 "+input+"，还需 "+(amount-have)+" 个");
            if(!owned.isLit() && burn.isEmpty() && fuel(m)==null)throw new IllegalStateException("熔炉缺少煤炭、木炭或可燃木板");
            if(loaded&&fleetCap>0&&station.batch==null){expected=-1;return;}
            insert(m,source,0,Math.min(fleetCap,amount-have));
            message="放入 "+input;return;
        }
        if(!owned.isLit() && burn.isEmpty()) {
            var fuel=fuel(m);
            if(fuel==null)throw new IllegalStateException("燃料不足，剩余原料仍在熔炉内");
            insert(m,fuel,1,1);message="添加燃料";return;
        }
        message="熔炼 "+output+" "+have+"/"+amount+" · 当前 "+Math.round(100*owned.getBurnProgress())+"%";
    }
    public boolean tick(Minecraft m) {
        var p=m.player;
        if(closed || p==null || m.gameMode==null || m.level==null)throw new IllegalStateException("熔炼任务或世界已关闭");
        if(!Sense.solo(m)||p.isCreative()||p.isSpectator())throw new IllegalStateException("熔炼仅支持单人生存");
        if(book==null)book=file(m);
        if(station!=null&&!station.present(m)){forget();throw new IllegalStateException("已记录的熔炉发生变化");}
        if(++ticks>1800+amount*420)throw new IllegalStateException("熔炼超时");
        if(m.gui.screen()!=null && !ownsScreen(m))throw new IllegalStateException("其他界面已打开，停止熔炼");
        if(owned!=null && !ownsScreen(m))throw new IllegalStateException("熔炉界面已关闭");
        if(delay>0){delay--;return false;}
        int have=Workshop.count(m,output);
        if(!recovering && have>=amount && have>=expected){message="已获得 "+have+" 个 "+output;cancel(m);return true;}
        if(opening) {
            if(ownsScreen(m) && p.containerMenu instanceof AbstractFurnaceMenu menu) {
                owned=menu;opening=false;checked=loaded;delay=5;return false;
            }
            if(++wait>70)throw new IllegalStateException("未能打开熔炉");
            return false;
        }
        if(owned!=null){if(recovering)return recover(m);process(m,have);return false;}
        if(p.containerMenu!=p.inventoryMenu)throw new IllegalStateException("请先关闭其他容器");
        if(placing) {
            var state=m.level.getBlockState(furnace);
            if(state.is(Blocks.FURNACE)){
                station=new Station(m.level.dimension().identifier().toString(),new Journey.Point(furnace),
                    state.getValue(AbstractFurnaceBlock.FACING).getName(),null,Pilot.block(m,furnace));
                record(null);placing=false;delay=3;return false;
            }
            if(++wait>50)throw new IllegalStateException("熔炉放置未生效");
            return false;
        }
        if(equip!=null){if(equip.tick(m))equip=null;return false;}
        if(station==null)station=findFurnace(m,false,input);
        wait=0;
        if(station!=null) {
            furnace=station.point.pos();
            var existing=trace(m,furnace,false);
            if(existing==null)throw new IllegalStateException("已记录的熔炉不在触及范围");
            message="打开熔炉";use(m,existing);opening=true;return false;
        }
        if(Workshop.count(m,"furnace")==0)throw new IllegalStateException("附近没有空熔炉，请先合成或清空一个熔炉");
        if(!item(p.getMainHandItem()).equals("furnace")) {
            equip=Workshop.equip("furnace",p.getInventory().getSelectedSlot()+1);
            message="取出熔炉";return false;
        }
        if(p.getMainHandItem().getCustomName()!=null)throw new IllegalStateException("不使用已命名的熔炉");
        var spot=freeSpot(m,2);
        furnace=spot.getBlockPos().above();message="放置熔炉";use(m,spot);placing=true;delay=5;
        return false;
    }
}
