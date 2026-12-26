package cn.craftpilot;
import net.minecraft.client.Minecraft;
/** Optional Fabric entrypoint craftpilot:map_v1, invoked only by a manual import. */
public interface MapSource {
    String id();
    int version();
    String waypoints(Minecraft client);
}
