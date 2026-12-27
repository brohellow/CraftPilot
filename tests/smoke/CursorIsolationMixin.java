package cn.craftpilot.smoke;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Isolated hidden natural-world test only. Never touches the desktop's physical cursor. */
@Mixin(InputConstants.class)
abstract class CursorIsolationMixin {
    @Inject(method="grabOrReleaseMouse",at=@At("HEAD"),cancellable=true)
    private static void keepNativeCursorNormal(Window window,int mode,double x,double y,CallbackInfo ci){
        if(!Boolean.getBoolean("pilot.sandbox")||!Boolean.getBoolean("pilot.backgroundTest")
            ||!Boolean.getBoolean("pilot.noNativeCursor")||System.getProperty("pilot.naturalSeed")==null
            ||!java.nio.file.Path.of(".").toAbsolutePath().normalize().getFileName().toString().startsWith("pilot-sandbox-lab-natural-"))
            return;
        // MouseHandler still updates its logical mouseGrabbed state and screen transitions.
        // Suppress both native cursor repositioning and changing the GLFW cursor capture mode.
        ci.cancel();
        int actual=GLFW.glfwGetInputMode(window.handle(),GLFW.GLFW_CURSOR);
        System.out.println("PILOT CURSOR ISOLATION: suppressed native cursor request="+mode+" actual="+actual);
        if(actual!=GLFW.GLFW_CURSOR_NORMAL)
            throw new IllegalStateException("Hidden natural probe has unexpected native cursor mode; stop only this probe");
    }
}
