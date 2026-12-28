package com.goodcontent.heatpipes.mixin.forge;

import com.goodcontent.heatpipes.food.FoodStackMergeService;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.ItemStackHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ItemStackHandler.class, remap = false)
abstract class ItemStackHandlerMixin {
    @Redirect(method = "insertItem", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/items/ItemHandlerHelper;canItemStacksStack(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean heatSync$allowOwnedFoodMerge(ItemStack source, ItemStack destination) {
        return ItemHandlerHelper.canItemStacksStack(source, destination) || FoodStackMergeService.canMergeThermal(source, destination);
    }

    @Group(name = "heatSync$foldForgeGrow", min = 1, max = 1)
    @Redirect(method = "insertItem", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;m_41769_(I)V"))
    private void heatSync$foldSrg(ItemStack destination, int movedCount, int slot, ItemStack source, boolean simulate) {
        heatSync$foldMojmap(destination, movedCount, slot, source, simulate);
    }

    @Group(name = "heatSync$foldForgeGrow", min = 1, max = 1)
    @Redirect(method = "insertItem", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;grow(I)V"))
    private void heatSync$foldMojmap(ItemStack destination, int movedCount, int slot, ItemStack source, boolean simulate) {
        // Forge only grows an occupied slot on a real commit.
        if (!simulate) FoodStackMergeService.mergeInto(destination, destination, source, movedCount);
        destination.grow(movedCount);
    }
}
