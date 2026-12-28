package com.goodcontent.heatpipes.mixin.forge;

import com.goodcontent.heatpipes.food.PlacedFoodUse;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ItemStack.class)
abstract class ForgePlacementMixin {
    @Redirect(method = "useOn", at = @At(value = "INVOKE", remap = false,
        target = "Lnet/minecraftforge/common/ForgeHooks;onPlaceItemIntoWorld(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult heatSync$withActualPlacementInput(UseOnContext context) {
        return PlacedFoodUse.around(context, () -> ForgeHooks.onPlaceItemIntoWorld(context));
    }
}
