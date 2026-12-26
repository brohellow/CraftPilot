package cn.craftpilot;

import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import java.io.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Passive, opt-in observation only. All world reads happen on the game thread. */
final class PlayerDemo extends PilotScreen {
    private static final String[] topics={"伐木与工具","拾取与移动","制作与补料","采矿与照明","食物与生存","自由示范"};
    private static Session current;
    private static volatile boolean saving;
    private static volatile String last="仅保存在本机 · 不录聊天、画面或声音";
    private static final Path DIR=Journal.HOME.resolve("demonstrations");
    private static final com.google.gson.Gson JSON=new com.google.gson.Gson();
    PlayerDemo(){super(Component.literal("真人示范"));}
    static boolean recording(){return current!=null;}
    protected void init(){
        int x=width/2-140,y=height/2;
        if(recording()){
            addRenderableWidget(Button.builder(Component.literal("结束并保存"),b->{end("manual");onClose();}).bounds(x,y-24,280,20).build());
            addRenderableWidget(Button.builder(Component.literal("继续录制"),b->onClose()).bounds(x,y+4,280,20).build());
        }else for(int i=0;i<topics.length;i++){
            String topic=topics[i];
            addRenderableWidget(Button.builder(Component.literal(topic),b->{
                if(saving){last="正在保存上次示范，请稍后";return;}
                if(!eligible(minecraft)||recording()){last="请先停止助手，在未开放联机的生存世界录制";return;}
                current=new Session(minecraft,topic);onClose();
            }).bounds(x+(i%2)*142,y-40+i/2*25,138,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("返回方舟面板"),b->minecraft.gui.setScreen(new Panel())).bounds(x,y+46,280,20).build());
    }
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2,y=height/2;
        g.centeredText(font,recording()?"录制中 · "+current.topic:"选择一项开始真人示范",x,y-88,0xff83efc9);
        g.centeredText(font,"记录游戏动作、相对位置、环境与背包变化",x,y-65,0xffceddda);
        g.centeredText(font,font.plainSubstrByWidth(last,292),x,y+76,0xff8ce5ff);
        g.centeredText(font,"K → 真人示范 → 结束并保存　·　J 快速结束",x,y+91,0xfff6d594);
    }
    static String label(){return current==null?"真人示范":"结束录制";}
    static void hud(Minecraft m,GuiGraphicsExtractor g){
        if(current==null||m.player==null||m.gui.screen()!=null)return;
        String text="● 示范录制 · "+current.topic+" · "+current.tick/20+" 秒   J 保存";
        g.fill(4,4,m.font.width(text)+14,22,0xd4102025);g.text(m.font,text,8,9,0xffffb292);
    }
    private static boolean eligible(Minecraft m){
        return !Pilot.active()&&m.player!=null&&m.gameMode!=null&&m.gameMode.getPlayerMode()==net.minecraft.world.level.GameType.SURVIVAL&&m.level!=null&&Sense.solo(m)&&!m.player.isCreative()
            &&!m.player.isSpectator()&&m.player.isAlive()&&!Boolean.getBoolean("pilot.sandbox");
    }
    static void end(String reason){
        Session s=current;if(s==null)return;
        current=null;
        if(!s.error)saving=true;
        s.finish(reason);
    }
    static void tick(Minecraft m){
        var s=current;
        if(s==null)return;
        try{
            if(!eligible(m)||m.level!=s.level||m.player!=s.player){end("session_change");return;}
            if(s.error){end("io_error");Pilot.notice(m,"示范录制失败，检查磁盘");return;}
            if(m.gui.screen()==null&&m.isWindowActive()&&com.mojang.blaze3d.platform.InputConstants.isKeyDown(m.getWindow(),74)){
                end("manual");return;
            }
            boolean menu=m.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>;
            if(!m.isWindowActive()||m.isPaused()||m.gui.overlay()!=null||m.gui.screen()!=null&&!menu){
                if(!s.gap){s.event("gap",Map.of());s.gap=true;s.target=null;s.previous=Map.of();}
                return;
            }
            s.observe(m,menu);
            if(s.tick>=144000||s.full)end(s.full?"buffer_limit":"time_limit");
        }catch(RuntimeException ex){end("capture_error");Pilot.notice(m,"示范录制已中止");}
    }
    private static double round(double n){return Math.rint(n*100)/100;}
    private static String stack(ItemStack s){return s.isEmpty()?"":SurvivalHands.item(s)+"*"+s.getCount();}
    private static final class Session {
        final Object level,player;
        final String topic;
        final Vec3 origin;
        final Path path=DIR.resolve(System.currentTimeMillis()+"-"+UUID.randomUUID()+".jsonl");
        final BlockingQueue<Map<String,Object>> queue=new ArrayBlockingQueue<>(512);
        final Map<String,Object> eof=new HashMap<>();
        volatile boolean error;
        boolean gap=true,full;
        int tick,frames,mask=-1;
        String held="",grid="";
        BlockPos target;
        String block,tool;
        Map<String,Integer> previous=Map.of();
        Session(Minecraft m,String topic){
            level=m.level;player=m.player;origin=m.player.position();this.topic=topic;
            last="正在录制 · "+topic;
            event("start",Map.of("schema",1,"version",Control.VERSION,"topic",topic,"source","human"));
            Thread.ofPlatform().daemon(true).name("CraftPilot-human").start(this::write);
        }
        void event(String type,Object data){
            if(queue.remainingCapacity()<=2){full=true;return;}
            queue.offer(Map.of("tick",tick,"type",type,"data",data));
        }
        void finish(String reason){
            queue.offer(Map.of("tick",tick,"type","end","data",Map.of("reason",reason,"frames",frames)));
            queue.offer(eof);
        }
        void write(){
            try{
                Files.createDirectories(DIR);
                try(var out=Files.newBufferedWriter(path,StandardOpenOption.CREATE_NEW)){
                    long flush=0;
                    while(true){
                        var row=queue.poll(1,TimeUnit.SECONDS);
                        if(row==eof)break;
                        if(row!=null){out.write(JSON.toJson(row));out.newLine();}
                        if(System.nanoTime()-flush>1_000_000_000L){out.flush();flush=System.nanoTime();}
                    }
                }
                last="已保存 "+frames+" 帧 · CraftPilotMemory/demonstrations";
                Minecraft.getInstance().execute(()->{var m=Minecraft.getInstance();if(m.player==player&&current==null)Pilot.notice(m,last);});
            }catch(Exception e){error=true;last="录制文件写入失败，请检查磁盘";}finally{saving=false;}
        }
        List<Double> relative(Vec3 pos){
            var d=pos.subtract(origin);return List.of(round(d.x),round(d.y),round(d.z));
        }
        void observe(Minecraft m,boolean menu){
            tick++;
            var p=m.player;var o=m.options;var inv=p.getInventory();
            int keys=0;
            if(!menu){
                int bit=1;
                for(var key:List.of(o.keyUp,o.keyDown,o.keyLeft,o.keyRight,o.keyJump,o.keyShift,o.keySprint,o.keyAttack,o.keyUse)){
                    if(key.isDown())keys|=bit;
                    bit<<=1;
                }
            }
            String hand=SurvivalHands.item(p.getMainHandItem());
            if(target!=null){
                if(m.level.isLoaded(target)&&m.level.getBlockState(target).isAir())
                    event("blockGone",Map.of("pos",relative(Vec3.atCenterOf(target)),"block",block,"tool",tool));
                target=null;
            }
            BlockPos aim=null;
            if(!menu&&m.hitResult instanceof BlockHitResult h&&h.getType()==HitResult.Type.BLOCK){
                aim=h.getBlockPos().immutable();
                if((keys&128)!=0){target=aim;block=Pilot.block(m,aim);tool=hand;}
            }
            boolean change=gap||keys!=mask||!hand.equals(held);
            if(menu&&p.containerMenu instanceof AbstractCraftingMenu c){
                var slots=c.getInputGridSlots().stream().map(slot->stack(slot.getItem())).toList();
                String result=stack(c.getResultSlot().getItem()),now=slots.toString()+result;
                if(!now.equals(grid)){event("craftPreview",Map.of("grid",slots,"output",result));grid=now;change=true;}
            }else grid="";
            if(!change&&tick%4!=0)return;
            var bag=new TreeMap<String,Integer>();
            for(int i=0;i<36;i++){
                ItemStack s=inv.getItem(i);
                if(!s.isEmpty())bag.merge(SurvivalHands.item(s),s.getCount(),Integer::sum);
            }
            if(gap||!bag.equals(previous)){
                event("inventory",Map.of("items",bag,"menu",menu,"reset",gap));previous=bag;
            }
            var f=new LinkedHashMap<String,Object>();
            f.put("pos",relative(p.position()));f.put("yaw",round(p.getYRot()));f.put("pitch",round(p.getXRot()));
            f.put("keys",keys);f.put("sprint",p.isSprinting());f.put("ground",p.onGround());f.put("menu",menu);
            f.put("offhand",stack(p.getOffhandItem()));f.put("slot",inv.getSelectedSlot());f.put("tool",hand);f.put("damage",p.getMainHandItem().getDamageValue());
            f.put("health",p.getHealth());f.put("hunger",p.getFoodData().getFoodLevel());f.put("light",MineLight.light(m));
            if(aim!=null){f.put("aim",Pilot.block(m,aim));f.put("aimPos",relative(Vec3.atCenterOf(aim)));}
            if(!menu&&(gap||tick%8==0)){
                var drops=new ArrayList<Object>();
                for(var e:m.level.getEntitiesOfClass(ItemEntity.class,p.getBoundingBox().inflate(8),ItemEntity::isAlive)){
                    if(drops.size()==16)break;
                    drops.add(Map.of("item",stack(e.getItem()),"pos",relative(e.position()),"visible",p.hasLineOfSight(e)));
                }
                f.put("drops",drops);
                var around=new ArrayList<String>();
                for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
                    var q=p.blockPosition().relative(dir);
                    for(int dy=-1;dy<=1;dy++)around.add(Pilot.block(m,q.offset(0,dy,0)));
                }
                f.put("neighbors",around);
            }
            f.put("resume",gap);event("frame",f);frames++;gap=false;mask=keys;held=hand;
        }
    }
}
