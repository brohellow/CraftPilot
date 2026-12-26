package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** Fabric client entrypoint "craftpilot:machine_v1". A provider is installed local Java code.
 * A session receives the one approved position. No network or model access is supplied. */
public interface MachineAdapter {
    String id();
    String blockId();
    Set<String> operations();
    Session open(Minecraft client, BlockPos position,String operation);
    /** A provider can require different counters for each action, e.g. energy_before and energy_after. */
    default Set<String> requiredEvidence(String operation){return Set.of();}
    interface Session {
        /** One client tick. Return true when finished. */
        boolean advance();
        String status();
        /** Nonempty observed before/after evidence is required for completion. */
        Map<String,Long> evidence();
        void cancel();
    }
}
