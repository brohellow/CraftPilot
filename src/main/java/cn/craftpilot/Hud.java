package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
public final class Hud {
    public static void draw(GuiGraphicsExtractor g){
        var m=Minecraft.getInstance();
        if(!Pilot.active()||m.player==null||m.level==null||m.gui.screen()!=null||!Control.cfg.labels)return;
        int right=Math.min(285,g.guiWidth()-12);
        String text=Pilot.job!=null?Pilot.job.hud():Pilot.run!=null?Pilot.run.hud():Pilot.status;
        g.fill(4,4,right+4,23,0xc5122026);g.text(m.font,"J 急停",8,8,0xffffd38c);
        g.text(m.font,m.font.plainSubstrByWidth(text,Math.max(0,right-55)),54,8,0xffd9f8ec);
        if(Pilot.job!=null)g.fill(5,20,5+(int)((right-2)*Pilot.job.progress()),22,0xff64e2c1);
        if(com.mojang.blaze3d.platform.InputConstants.isKeyDown(m.getWindow(),342)){
            g.fill(4,24,right+4,59,0xdf122026);
            g.text(m.font,m.font.plainSubstrByWidth("上次受阻 · "+Recovery.last(m),right-10),8,26,0xffffc7ac);
            String next=Pilot.job!=null?Pilot.job.upcoming():Pilot.run!=null?Pilot.run.upcoming():"单步操作";
            g.text(m.font,m.font.plainSubstrByWidth("下一步 · "+next,right-10),8,48,0xffb8ffda);
            var f=Pilot.pending();
            g.text(m.font,m.font.plainSubstrByWidth(f==null?"当前没有等待中的模型请求":ModelTransport.status(f),right-10),8,37,0xffaee7f8);
        }
        if(!Control.cfg.route||System.currentTimeMillis()-Navigator.updated>450)return;
        var p=m.player;int x=g.guiWidth()-40,y=64;double yaw=Math.toRadians(p.getYRot());
        g.fill(x-30,y-30,x+30,y+30,0x99132128);
        for(var q:Navigator.preview){
            double dx=q.getX()+.5-p.getX(),dz=q.getZ()+.5-p.getZ();
            int u=x-(int)Math.round((Math.cos(yaw)*dx+Math.sin(yaw)*dz)*3);
            int v=y+(int)Math.round((Math.sin(yaw)*dx-Math.cos(yaw)*dz)*3);
            if(Math.abs(u-x)<28&&Math.abs(v-y)<28)g.fill(u-1,v-1,u+2,v+2,0xff81eed2);
        }
        g.fill(x-2,y-2,x+2,y+2,0xffffd38c);
    }
}
