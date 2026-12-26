package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;

final class Crew extends Screen {
    final UUID friend;final String label;
    final net.minecraft.client.multiplayer.ClientLevel world;
    final BlockPos center;
    Navigator nav;int ticks,held,since;boolean called,escort;BlockPos aim;
    Crew(Minecraft m,UUID id,String name){super(Component.literal("局域网协作"));world=m.level;center=m.player.blockPosition();friend=id;label=name;}
    static boolean host(Minecraft m){return m.getSingleplayerServer()!=null&&m.getSingleplayerServer().isPublished()&&m.player!=null;}
    protected void init(){
        int x=width/2-144,y=height/2-100;
        if(friend==null){
            int index=0;
            for(var pl:world.players()){
                if(index>=5||pl==minecraft.player||pl.isSpectator()||pl.blockPosition().distSqr(center)>256)continue;
                addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(pl.getName().getString(),260)),b->
                    minecraft.gui.setScreen(new Crew(minecraft,pl.getUUID(),pl.getName().getString()))).bounds(x,y+55+index++*23,288,20).build());
            }
        }else {
            addRenderableWidget(Button.builder(Component.literal("授权跟随 20 秒 · 仍限制在原区域"),b->{
                if(!host(minecraft))return;escort=true;onClose();Pilot.crew=this;
            }).bounds(x,y+126,288,20).build());
            addRenderableWidget(Button.builder(Component.literal("仅授权本次召回 · 60 秒内"),b->{
            if(!host(minecraft))return;onClose();Pilot.crew=this;
        }).bounds(x,y+100,288,20).build());}
        addRenderableWidget(Button.builder(Component.literal("取消"),b->onClose()).bounds(x,y+175,288,20).build());
    }
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);int x=width/2,y=height/2-100;
        g.centeredText(font,friend==null?"局域网房主 · 选择 16 格内的队友":font.plainSubstrByWidth("队友 "+label,286),x,y,0xff82efca);
        g.centeredText(font,"对方主手持火把并潜行一秒后，按授权方式接近",x,y+18,0xffe7edea);
        g.centeredText(font,"半径16格 · 无挖掘、容器或聊天权限 · J 停止",x,y+35,0xffffd28c);
    }
    String advance(Minecraft m){
        if(!host(m)||m.level!=world||!m.player.isAlive()||m.player.getHealth()<14||m.gui.screen()!=null||!m.isWindowActive()||Combat.threat(m)
            ||com.mojang.blaze3d.platform.InputConstants.isKeyDown(m.getWindow(),74)||++ticks>1200)return "协作已停止";
        var pl=m.level.getPlayerByUUID(friend);
        if(pl==null||!pl.isAlive()||pl.isSpectator()||pl.blockPosition().distSqr(center)>256||m.player.blockPosition().distSqr(center)>256)return "队友已离开授权范围";
        if(!called){
            held=pl.isShiftKeyDown()&&pl.getMainHandItem().is(net.minecraft.world.item.Items.TORCH)?held+1:0;
            if(held>=20){called=true;since=ticks;aim=pl.blockPosition().immutable();nav=new Navigator(aim,2);}
            if(ticks%20==1)Pilot.notice(m,"等待队友火把召回 · J 停止");return null;
        }
        if(escort){
            if(ticks-since>=400)return "本次授权跟随结束";
            if(pl.distanceToSqr(m.player)<9){release(m);nav=null;return null;}
            if(nav==null||ticks%10==0&&aim.distSqr(pl.blockPosition())>4){
                release(m);aim=pl.blockPosition().immutable();nav=new Navigator(aim,2);
            }
            if(nav.tick(m)){release(m);nav=null;}
        }else if(nav.tick(m))return "本次召回已结束";
        return null;
    }
    void release(Minecraft m){if(nav!=null)nav.cancel(m);}
}
