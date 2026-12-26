package cn.craftpilot;
import net.minecraft.client.Minecraft;
/** Optional Fabric entrypoint craftpilot:control_v1. Report only resources currently owned by another mod. */
public interface ControlClaim {
    boolean moving(Minecraft client);
    boolean inventory(Minecraft client);
    boolean usingKeys(Minecraft client);
}
