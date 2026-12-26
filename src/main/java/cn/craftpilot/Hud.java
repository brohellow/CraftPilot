package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
public final class Hud {
    public static void draw(GuiGraphicsExtractor g){
        var m=Minecraft.getInstance();
        PlayerDemo.hud(m,g);
        if(!Pilot.active()||m.player==null||m.level==null||m.gui.screen()!=null)return;
        if(Control.cfg.labels){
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
        }
        long now=System.currentTimeMillis();
        boolean route=now-Navigator.updated<=350&&!Navigator.preview.isEmpty();
        boolean pickup=DropPickup.previewBox!=null&&now<=DropPickup.previewUntil;
        if(!Control.cfg.route||!route&&!pickup)return;
        var camera=m.gameRenderer.mainCamera();
        var matrix=camera.getViewRotationProjectionMatrix(new org.joml.Matrix4f());
        var eye=camera.position();
        var vector=new org.joml.Vector4f();
        int midX=g.guiWidth()/2,midY=g.guiHeight()/2;
        if(pickup){
            var box=DropPickup.previewBox.inflate(1+m.player.getBbWidth()/2,0,1+m.player.getBbWidth()/2);
            for(int j=0;j<26;j++){
                double t=(j%6)/6.0;
                double x=switch(j/6){case 0->box.minX+t*box.getXsize();case 1->box.maxX;case 2->box.maxX-t*box.getXsize();default->box.minX;};
                double z=switch(j/6){case 0->box.minZ;case 1->box.minZ+t*box.getZsize();case 2->box.maxZ;default->box.maxZ-t*box.getZsize();};
                double y=box.minY+.05;
                if(j>=24){var v=j==24?box.getCenter():DropPickup.previewStand;x=v.x;y=v.y+(j==24?.34:.07);z=v.z;}
                vector.set((float)(x-eye.x),(float)(y-eye.y),(float)(z-eye.z),1);matrix.transform(vector);
                if(!(vector.w>.3f)||Math.abs(vector.x)>=vector.w||Math.abs(vector.y)>=vector.w)continue;
                int u=midX+Math.round(midX*vector.x/vector.w),v=midY-Math.round(midY*vector.y/vector.w);
                if(v<28||v>g.guiHeight()-38||Math.abs(u-midX)<12&&Math.abs(v-midY)<12)continue;
                int size=j<24?1:2;g.fill(u-size,v-size,u+size,v+size,j==24?0xffffcc69:j==25?0xff77ffb7:0xb26bdafa);
            }
        }
        if(!route)return;
        int i=0;
        for(var q:Navigator.preview){
            if(++i>16)break;
            vector.set((float)(q.getX()+.5-eye.x),(float)(q.getY()+.13-eye.y),(float)(q.getZ()+.5-eye.z),1);
            matrix.transform(vector);
            if(!(vector.w>.3f)||Math.abs(vector.x)>=vector.w||Math.abs(vector.y)>=vector.w)continue;
            int u=midX+Math.round(midX*vector.x/vector.w),v=midY-Math.round(midY*vector.y/vector.w);
            if(v<28||v>g.guiHeight()-38||Math.abs(u-midX)<11&&Math.abs(v-midY)<11)continue;
            int size=i<4?2:1;
            g.fill(u-size-1,v-size-1,u+size+1,v+size+1,0x8f102d31);
            g.fill(u-size,v-size,u+size,v+size,i<4?0xfff5d37a:0xd569f7ca);
        }
        var p=m.player;int x=g.guiWidth()-40,y=90;double yaw=Math.toRadians(p.getYRot());
        if(g.guiWidth()<290||g.guiHeight()<180)return;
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
