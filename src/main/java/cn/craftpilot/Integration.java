package cn.craftpilot;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.*;
import com.google.gson.*;
import java.util.*;

final class Integration implements RunStep{
    private Set<String> required=Set.of();
    final String provider,op;MachineAdapter.Session session;int age;BlockPos q;String block;
    Integration(String id){var pair=id.split("__",2);provider=pair[0];op=pair[1];}
    public void cancel(Minecraft m){if(session!=null)session.cancel();}
    public String status(){return session==null?"核实机器接口":session.status();}
    public boolean tick(Minecraft m){
        if(++age>1200||!Sense.solo(m)||Combat.threat(m))throw new IllegalStateException("机器任务暂停");
        if(session==null){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("先对准授权机器");
            q=h.getBlockPos().immutable();block=Pilot.block(m,q);
            var options=FabricLoader.getInstance().getEntrypoints("craftpilot:machine_v1",MachineAdapter.class).stream()
                .filter(a->a.id().equals(provider)&&a.blockId().equals(block)&&a.operations().contains(op)).toList();
            if(options.size()!=1||Atlas.forbidden(q))throw new IllegalStateException("没有唯一匹配的机器接口或动作未授权");
            required=Set.copyOf(options.getFirst().requiredEvidence(op));
            session=options.getFirst().open(m,q,op);
        }
        if(Atlas.forbidden(q)||!m.level.isLoaded(q)||!Pilot.block(m,q).equals(block)||m.player.blockPosition().distSqr(q)>25)throw new IllegalStateException("机器已变化或超出范围");
        if(!session.advance())return false;
        var data=Map.copyOf(session.evidence());
        if(!data.keySet().containsAll(required)||data.isEmpty()||data.size()>32||data.keySet().stream().anyMatch(k->!k.matches("[a-z0-9_]{1,48}")))throw new IllegalStateException("缺少有效的工位完成记录");
        if(Pilot.job!=null)Pilot.job.event("machine",Map.of("provider",provider,"op",op,"block",block,"evidence",data));return true;
    }
    static int importMap(Minecraft m){
        return importData(m,m.keyboardHandler.getClipboard().strip());
    }
    static int externalMap(Minecraft m){
        var sources=FabricLoader.getInstance().getEntrypoints("craftpilot:map_v1",MapSource.class);
        if(sources.size()!=1||sources.getFirst().version()!=1)throw new IllegalStateException("需一个兼容 v1 的地图扩展，可改用剪贴板导入");
        var source=sources.getFirst();
        if(!source.id().matches("[a-z0-9_-]{1,48}"))throw new IllegalStateException("无效的地图扩展名");
        return importData(m,source.waypoints(m));
    }
    private static int importData(Minecraft m,String raw){
        if(raw.length()>16384)throw new IllegalStateException("路标文件过大");
        var json=JsonParser.parseString(raw).getAsJsonObject();
        if(json.get("version").getAsInt()!=1||!m.level.dimension().identifier().toString().equals(json.get("dimension").getAsString()))
            throw new IllegalStateException("路标版本或维度不匹配");
        var a=Atlas.load(m);var additions=new TreeMap<String,Atlas.Point>();
        var rows=json.getAsJsonArray("points");if(rows.size()>48)throw new IllegalStateException("每次至多48个路标");
        for(var row:rows){
            var obj=row.getAsJsonObject();String name="地图·"+obj.get("name").getAsString();
            if(!name.matches("[一-龥a-zA-Z0-9_·-]{1,24}")||a.places.containsKey(name)||additions.containsKey(name))throw new IllegalStateException("路标名冲突或无效");
            var p=new BlockPos(Action.number(obj,"x",-29999999,29999999),Action.number(obj,"y",-64,319),Action.number(obj,"z",-29999999,29999999));
            if(!m.level.getWorldBorder().isWithinBounds(p))throw new IllegalStateException("路标超出世界边界");
            additions.put(name,Atlas.point(p,""));
        }
        if(a.places.size()+additions.size()>1024)throw new IllegalStateException("路标数量超过上限");
        a.places.putAll(additions);Atlas.save();
        Cartography.enter(m);Cartography.persist();return additions.size();
    }
    static String checkComponents(){
        var loader=FabricLoader.getInstance();
        String extra=loader.getModContainer("cheesecake").map(c->c.getMetadata().getVersion().getFriendlyString()).orElse("");
        if(Runtime.version().feature()<25)return "需要 Java 25 或更高版本";
        if(loader.getModContainer("minecraft").filter(c->c.getMetadata().getVersion().getFriendlyString().equals("26.2")).isEmpty())
            return "此版仅适配 Minecraft 26.2";
        try{
            if(loader.getModContainer("fabricloader").orElseThrow().getMetadata().getVersion().compareTo(net.fabricmc.loader.api.Version.parse("0.19.3"))<0)
                return "Fabric Loader 至少需要 0.19.3";
        }catch(Exception bad){return "无法确认 Fabric Loader 版本";}
        if(extra.isEmpty())return "未安装 Cheesecake，跟随不可用，普通寻路可用";
        if(!extra.startsWith("0.6.0"))return "Cheesecake "+extra+" 未适配，跟随可能不可用";
        return "";
    }
    static List<String> versions(){
        var out=new ArrayList<String>();var loader=FabricLoader.getInstance();
        for(String name:List.of("minecraft","fabricloader","craftpilot","cheesecake","litematica","xaerominimap","journeymap"))
            out.add(name+" · "+loader.getModContainer(name).map(c->c.getMetadata().getVersion().getFriendlyString()).orElse("未安装"));
        out.add("Java "+Runtime.version().feature());String tip=checkComponents();out.add(tip.isEmpty()?"组件版本符合声明":tip);
        return out;
    }
}
