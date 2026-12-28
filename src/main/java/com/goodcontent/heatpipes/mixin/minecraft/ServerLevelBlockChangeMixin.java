package com.goodcontent.heatpipes.mixin.minecraft;

import com.goodcontent.heatpipes.food.FoodThermalService;
import com.goodcontent.heatpipes.food.NativeAgeOwners;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
abstract class ServerLevelBlockChangeMixin {
    @Inject(method = "onBlockStateChange", at = @At("TAIL"))
    private void heatSync$afterCommittedChange(BlockPos pos, BlockState before, BlockState after, CallbackInfo ci) {
        ServerLevel level = (ServerLevel) (Object) this;
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots) return;
        NativeAgeOwners.blockChanged(level, pos, before, after);
        FoodThermalService.onStorageNeighborChanged(level, pos, before, after);
    }
}
