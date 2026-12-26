package cn.craftpilot;

import net.minecraft.client.Minecraft;

/** One interruptible activity for the survival controller. All operations run on the client tick thread. */
interface RunStep {
    boolean tick(Minecraft m);
    String status();
    default void cancel(Minecraft m) {}
    default boolean mining(){return false;}
    default boolean ownsScreen(Minecraft m){return false;}
}
