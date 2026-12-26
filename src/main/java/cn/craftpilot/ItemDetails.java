package cn.craftpilot;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.*;
import net.minecraft.core.registries.BuiltInRegistries;

final class ItemDetails extends PilotScreen {
    private int page;
    private final List<String> rows=new ArrayList<>();
    ItemDetails(){super(Component.literal("所选物品"));}
    private void add(String label){
        while(!label.isEmpty()&&rows.size()<100){
            String part=font.plainSubstrByWidth(label,286);if(part.isEmpty())break;
            rows.add(part);label=label.substring(part.length());
        }
    }
    void button(int dx,int w,String text,Runnable task){
        addRenderableWidget(Button.builder(Component.literal(text),b->task.run()).bounds(width/2-144+dx,height/2+78,w,20).build());
    }
    @Override protected void init(){
        rows.clear();var m=minecraft;var stack=m.player.getMainHandItem();
        if(stack.isEmpty())add("主手为空。可手持物品或将准星对准机器。");
        else{
            String full=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            add("物品  "+full+" × "+stack.getCount());
            add("锁定  "+(ProtectedStacks.locked(stack)?"是":"否")+"    自定义属性 "+(stack.getComponentsPatch().isEmpty()?"无":"有"));
            if(stack.isDamageableItem())add("剩余耐久  "+(stack.getMaxDamage()-stack.getDamageValue())+" / "+stack.getMaxDamage());
            String id=SurvivalHands.item(stack);
            if(!full.startsWith("minecraft:")){
                add("模组物品只读预览，不套用同名原版配方");
                String[] parts=full.split(":",2);
                if(!parts[1].contains(".."))try(var in=ItemDetails.class.getResourceAsStream("/data/"+parts[0]+"/recipe/"+parts[1]+".json")){
                    if(in==null)add("没有同名配方资源，需在对应模组的配方界面确认");
                    else{
                        byte[] bytes=in.readNBytes(32769);if(bytes.length>32768)throw new IllegalArgumentException();
                        var r=com.google.gson.JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                        if(!r.has("result")||!r.get("result").isJsonObject()||!full.equals(r.getAsJsonObject("result").get("id").getAsString()))throw new IllegalArgumentException();
                        add("本机配方类型 "+r.get("type").getAsString());
                        for(String key:java.util.List.of("key","ingredients","ingredient","result"))if(r.has(key)){
                            String text=r.get(key).toString();for(int i=0;i<Math.min(480,text.length());i+=38)add(text.substring(i,Math.min(i+38,text.length())));
                        }
                    }
                }catch(Exception ignored){add("该配方需由对应模组解释，已保留物品");}
            }
            else if(Workshop.supports(id))add("支持普通制作 · 每批产出 "+Workshop.outputPerBatch(id));
            else add("未识别可自动执行的常规配方");
            stack.typeHolder().tags().limit(48).forEach(tag->add("标签  "+tag.location()));
        }
        if(m.hitResult instanceof BlockHitResult h&&h.getType()==HitResult.Type.BLOCK){
            String block=Pilot.block(m,h.getBlockPos());add("准星方块  "+block);
            try{
                var apis=net.fabricmc.loader.api.FabricLoader.getInstance().getEntrypoints("craftpilot:machine_v1",MachineAdapter.class);
                for(var a:apis)if(block.equals(a.blockId()))for(String op:a.operations())add("可用指令  机器"+a.id()+"."+op);
            }catch(RuntimeException bad){add("本机机器扩展不可用");}
        }
        if(m.hitResult instanceof EntityHitResult hit)add("准星实体  "+BuiltInRegistries.ENTITY_TYPE.getKey(hit.getEntity().getType()));
        int pages=Math.max(1,(rows.size()+8)/9);page=Math.min(page,pages-1);
        button(0,80,"返回",this::onClose);
        button(84,116,"复制注册名",()->{if(!stack.isEmpty())m.keyboardHandler.setClipboard(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());});
        button(204,84,"翻页 "+(page+1)+"/"+pages,()->{page=(page+1)%pages;clearWidgets();init();});
    }
    public void onClose(){minecraft.gui.setScreen(new Dashboard(11));}
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        int x=width/2-144,y=height/2-98;g.text(font,"方舟  /  当前目标与注册信息",x,y,0xff81ebcf);
        for(int i=0;i<9&&9*page+i<rows.size();i++)g.text(font,rows.get(9*page+i),x,y+22+16*i,0xffe1f0ed);
    }
}
