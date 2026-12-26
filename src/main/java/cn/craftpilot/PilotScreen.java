package cn.craftpilot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Text and control dimensions are in Minecraft's scaled GUI units. */
abstract class PilotScreen extends Screen {
    PilotScreen(Component title){super(title);}
    @Override public void extractBackground(GuiGraphicsExtractor g,int mx,int my,float partial){
        super.extractBackground(g,mx,my,partial);
        int x=width/2,y=height/2,w=Math.min(157,x-1),h=Math.min(115,y-1);
        g.fill(x-w,y-h,x+w,y+h,0xf1102025);
        g.fill(x-w,y-h,x+w,y-h+2,0xff64dfbd);
        g.fill(x-w,y+h-1,x+w,y+h,0xff355c60);
        g.fill(x-w,y-h+2,x-w+1,y+h,0xff355c60);
        g.fill(x+w-1,y-h+2,x+w,y+h,0xff355c60);
    }
}
