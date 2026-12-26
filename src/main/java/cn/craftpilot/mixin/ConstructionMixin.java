package cn.craftpilot.mixin;
import cn.craftpilot.ConstructionLedger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Invalidate an ownership receipt even if the exact same block is later put back. */
@Mixin(LevelChunk.class)
abstract class ConstructionMixin {
    @Inject(method="setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;",at=@At("RETURN"))
    private void pilotChanged(BlockPos pos,BlockState state,int flags,CallbackInfoReturnable<BlockState> ci){
        if(ci.getReturnValue()!=null&&ci.getReturnValue()!=state)
            ConstructionLedger.changed(((LevelChunk)(Object)this).getLevel(),pos,ci.getReturnValue(),state);
    }
}
