package com.goodcontent.heatpipes.mixin.forge;

import com.goodcontent.heatpipes.food.FoodStackMergeService;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.SidedInvWrapper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = SidedInvWrapper.class, remap = false)
abstract class SidedInvWrapperMixin {
    @Shadow @Final protected WorldlyContainer inv;
    @Invoker("setInventorySlotContents") abstract void heatSync$setInventorySlotContents(int slot, ItemStack stack);

    @Redirect(method = "insertItem", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/items/ItemHandlerHelper;canItemStacksStack(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean heatSync$allowOwnedFoodMerge(ItemStack source, ItemStack destination) {
        return ItemHandlerHelper.canItemStacksStack(source, destination) || FoodStackMergeService.canMergeThermal(source, destination);
    }

    @Redirect(method = "insertItem", require = 4, allow = 4, at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/items/wrapper/SidedInvWrapper;setInventorySlotContents(ILnet/minecraft/world/item/ItemStack;)V"))
    private void heatSync$settleAllowedInsert(SidedInvWrapper wrapper, int actualSlot, ItemStack replacement) {
        FoodStackMergeService.foldReplacement(inv, actualSlot, replacement);
        heatSync$setInventorySlotContents(actualSlot, replacement);
    }
}
