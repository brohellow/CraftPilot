package cn.craftpilot;
import java.util.*;
import java.nio.file.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.*;
import com.mojang.blaze3d.platform.InputConstants;

final class Control {
    static final String VERSION="0.7.5";
    static class Settings {
        boolean mineSupply=false,shareMemory=false,allowBed=true,mapIdle=false;
        boolean pause=true,preview=false,manual=true,side=true,labels=true,route=true,speech=false;
        String oldAlias="",oldText="";
        int calls=128,mineMode=0,retries=2,mineLength=8,mineRadius=96,deadline=90;
        double price,money;
        int limit(){return price>0?Math.min(calls,(int)Math.floor(money/price+1e-9)):calls;}
        Map<String,String> aliases=new TreeMap<>();
        Map<String,Integer> keep=new TreeMap<>();
        List<Brain> profiles=new ArrayList<>();
        Map<String,String> capabilities=new LinkedHashMap<>();
        Set<String> protectedItems=new LinkedHashSet<>();
        Set<Integer> protectedSlots=new TreeSet<>();
    }
    static final Path file=Journal.HOME.resolve("controls.json");
    static final Settings cfg=load();
    static {RecipeLibrary.warm();}
    static Settings load(){
        try{if(Files.isRegularFile(file)){
            var s=Objects.requireNonNull(Journal.JSON.fromJson(Files.readString(file),Settings.class));
            s.retries=Math.clamp(s.retries,0,2);s.calls=Math.clamp(s.calls,0,128);
            s.mineMode=Math.clamp(s.mineMode,0,3);s.mineLength=Math.clamp(s.mineLength,4,24);s.mineRadius=Math.clamp(s.mineRadius,16,192);
            s.deadline=Math.clamp(s.deadline,20,180);return s;
        }}
        catch(Exception e){Pilot.LOG.warning("控制选项无法读取");}
        return new Settings();
    }
    static void save(){Journal.save(file,cfg);}
    static String capabilityId(String url,String model){
        return UUID.nameUUIDFromBytes((Brain.chatUrl(url)+"|"+model).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
    static void recordProbe(Brain b,String state){
        var map=cfg.capabilities;
        map.put(capabilityId(b.endpoint(),b.model()),state+" · "+(b.loopback()?"本机":b.compatible()?"兼容":"流式")+" · "+java.time.LocalDate.now());
        while(map.size()>128)map.remove(map.keySet().iterator().next());save();
    }
    static void remember(Brain b){
        cfg.profiles.removeIf(a->a.endpoint().equals(b.endpoint())&&a.model().equals(b.model()));
        cfg.profiles.addFirst(b);while(cfg.profiles.size()>12)cfg.profiles.removeLast();save();
    }
    static final class Guard {
        final Object level,player;
        final float hp;
        final Vec3 origin;
        final net.minecraft.world.entity.Entity danger;
        final int damageTick;
        final boolean burning;
        final int slot;
        final net.minecraft.world.item.ItemStack held;
        final BlockPos target;
        final String id;final net.minecraft.world.entity.Entity pointed;
        Guard(Minecraft m){
            player=m.player;level=m.level;hp=m.player.getHealth();origin=m.player.position();danger=Combat.danger(m);
            damageTick=m.player.getLastHurtByMobTimestamp();burning=m.player.isOnFire();
            slot=m.player.getInventory().getSelectedSlot();held=m.player.getMainHandItem().copy();
            target=m.hitResult instanceof BlockHitResult h&&h.getType()==HitResult.Type.BLOCK?h.getBlockPos().immutable():null;
            id=target==null?"":Pilot.block(m,target);pointed=m.hitResult instanceof EntityHitResult h?h.getEntity():null;
        }
        boolean stale(Minecraft m){
            return m.player==null||m.level==null||level!=m.level||player!=m.player||!m.player.isAlive()||m.player.getHealth()<hp||
                origin.distanceToSqr(m.player.position())>4||danger!=Combat.danger(m)||
                !burning&&m.player.isOnFire()||damageTick!=m.player.getLastHurtByMobTimestamp()||
                slot!=m.player.getInventory().getSelectedSlot()||!net.minecraft.world.item.ItemStack.matches(held,m.player.getMainHandItem())||
                pointed!=null&&(!pointed.isAlive()||pointed.level()!=m.level||!m.player.hasLineOfSight(pointed))||
                target!=null&&(!m.level.isLoaded(target)||!id.equals(Pilot.block(m,target)));
        }
    }
    static final class Waiting extends Screen {
        final CompletableFuture<?> future;
        Waiting(CompletableFuture<?> f){super(Component.literal("等待所选模型"));future=f;}
        public boolean isPauseScreen(){return true;}
        public void onClose(){Pilot.stop(minecraft,"已取消模型请求");}
        public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float t){
            super.extractRenderState(g,x,y,t);
            g.centeredText(font,"单人世界暂停中  ·  "+ModelTransport.status(future),width/2,height/2-12,0xff82efca);
            g.centeredText(font,"收到回复后重新核对现场  ·  J 急停",width/2,height/2+8,0xffefefef);
        }
    }
    static boolean lab(Minecraft m){
        return Boolean.getBoolean("pilot.sandbox")&&m.gameDirectory.getName().startsWith("pilot-sandbox-lab-")
            &&System.getProperty("pilot.run","").matches("lab-(forest|light|fault|xp|furnace|axe)")&&Sense.solo(m);
    }
    static int thaw;
    static boolean previewNext;
    static boolean takePreview(){boolean b=previewNext;previewNext=false;return b;}
    static long lastSpeech;
    static void speak(Minecraft m,String text){
        if(!cfg.speech||System.currentTimeMillis()-lastSpeech<4500)return;
        lastSpeech=System.currentTimeMillis();m.getNarrator().saySystemNow(text);
    }
    private static List<ControlClaim> claims;
    static void ensureFree(Minecraft m){
        if(claims==null)claims=List.copyOf(net.fabricmc.loader.api.FabricLoader.getInstance().getEntrypoints("craftpilot:control_v1",ControlClaim.class));
        for(var c:claims)if(c.moving(m)||c.inventory(m)||c.usingKeys(m))throw new IllegalStateException("其他模组正在操作移动、按键或背包，方舟已暂停");
    }
    static boolean intercept(Minecraft m,CompletableFuture<?> f){
        if(Pilot.active()&&m.player!=null&&m.level!=null&&!InputConstants.isKeyDown(m.getWindow(),74))ensureFree(m);
        var screen=m.gui.screen();
        if(screen instanceof ModelScreen settings&&InputConstants.isKeyDown(m.getWindow(),74)){
            settings.abortRequests();return true;
        }
        if(screen instanceof Dashboard dashboard&&dashboard.mode==8&&Pilot.job!=null){
            if(InputConstants.isKeyDown(m.getWindow(),74)||!m.isWindowActive()){Pilot.stop(m,"计划已取消");m.gui.setScreen(null);}
            return true;
        }
        if(screen instanceof Waiting w){
            if(cfg.manual&&manual(m)){Pilot.stop(m,"手动操作已接管");return true;}
            if(InputConstants.isKeyDown(m.getWindow(),74)||(!m.isWindowActive()&&!lab(m))||!Sense.solo(m)){
                Pilot.stop(m,"已取消等待");return true;
            }
            if(w.future.isDone()||w.future!=f){m.gui.setScreen(null);thaw=2;}
            return true;
        }
        if(thaw>0){thaw--;if(InputConstants.isKeyDown(m.getWindow(),74))Pilot.stop(m,"已急停");return true;}
        if(!Pilot.active()||m.player==null||m.level==null)return false;
        if(screen==null&&cfg.manual&&manual(m)){
            Pilot.stop(m,"手动操作已接管");return true;
        }
        if(f!=null&&!f.isDone()&&screen==null&&cfg.pause&&Sense.solo(m)&&(m.isWindowActive()||lab(m))&&!InputConstants.isKeyDown(m.getWindow(),74)){
            m.gui.setScreen(new Waiting(f));return true;
        }
        return false;
    }
    static boolean manual(Minecraft m){
        for(var key:List.of(m.options.keyUp,m.options.keyDown,m.options.keyLeft,m.options.keyRight,m.options.keyJump,m.options.keyShift)){
            var k=InputConstants.getKey(key.saveString());
            if(k.getType()==InputConstants.Type.KEYSYM&&k.getValue()>=0&&InputConstants.isKeyDown(m.getWindow(),k.getValue()))return true;
        }
        return false;
    }
    static void release(Minecraft m){
        thaw=0;
        if(m.gui.screen() instanceof Waiting)m.gui.setScreen(null);
        if(m.options==null)return;
        var o=m.options;
        for(var k:List.of(o.keyUp,o.keyDown,o.keyLeft,o.keyRight,o.keyJump,o.keyShift,o.keySprint,o.keyUse,o.keyAttack))k.setDown(false);
        if(m.player!=null&&m.gameMode!=null){
            if(m.player.isUsingItem())m.gameMode.releaseUsingItem(m.player);
            m.gameMode.stopDestroyBlock();m.player.setSprinting(false);
        }
    }
}
