package cn.craftpilot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class Clarify extends PilotScreen {
    private final String item;
    Clarify(String goal){
        super(Component.literal("核对贵重材料用途"));
        item=goal.replaceFirst("^(?:帮我|给我)?(?:做|制作|合成)(?:一些|几个|几把|若干)?","");
    }
    protected void init(){
        int x=width/2-136,y=height/2-44;
        String[] opts=item.endsWith("工具")?new String[]{"镐","斧","剑"}:item.endsWith("装备")?new String[]{"头盔","胸甲","护腿","靴子"}:new String[]{"1","2","3"};
        for(int i=0;i<opts.length;i++){
            String s=opts[i];String text="合成"+(Character.isDigit(s.charAt(0))?s+"个"+item:"1个"+item.substring(0,item.length()-2)+s);
            addRenderableWidget(Button.builder(Component.literal(text),b->minecraft.gui.setScreen(Panel.example(text))).bounds(x,y+23*i,272,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("返回自行改写"),b->onClose()).bounds(x,y+100,272,20).build());
    }
    public void onClose(){minecraft.gui.setScreen(new Panel());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int a,int b,float t){
        super.extractRenderState(g,a,b,t);
        g.centeredText(font,"请确认要制作的物品与数量",width/2,height/2-80,0xff82efca);
        g.centeredText(font,"选择后回填指令，确认前不消耗材料",width/2,height/2-63,0xffc9dde6);
    }
}
