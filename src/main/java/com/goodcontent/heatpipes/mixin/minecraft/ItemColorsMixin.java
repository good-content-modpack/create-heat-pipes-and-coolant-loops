package com.goodcontent.heatpipes.mixin.minecraft;

import com.goodcontent.heatpipes.food.FoodThermalService;
import net.minecraft.client.color.item.ItemColors;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemColors.class)
abstract class ItemColorsMixin {
    @Inject(method = "getColor", at = @At("RETURN"), cancellable = true)
    private void heatSync$tintResolvedColor(ItemStack stack, int tintIndex, CallbackInfoReturnable<Integer> cir) {
        if (tintIndex != 0) return;
        int result = cir.getReturnValueI();
        int tinted = FoodThermalService.tintBaseColor(stack, result);
        if (tinted != result) cir.setReturnValue(tinted);
    }
}
