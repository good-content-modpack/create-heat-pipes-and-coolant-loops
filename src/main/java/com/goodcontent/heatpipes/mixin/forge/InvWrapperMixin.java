package com.goodcontent.heatpipes.mixin.forge;

import com.goodcontent.heatpipes.food.FoodStackMergeService;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.InvWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = InvWrapper.class, remap = false)
abstract class InvWrapperMixin {
    @Redirect(method = "insertItem", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/items/ItemHandlerHelper;canItemStacksStack(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean heatSync$allowOwnedFoodMerge(ItemStack source, ItemStack destination) {
        return ItemHandlerHelper.canItemStacksStack(source, destination) || FoodStackMergeService.canMergeThermal(source, destination);
    }

    @Group(name = "heatSync$publishMerge", min = 4, max = 4)
    @Redirect(method = "insertItem", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/Container;m_6836_(ILnet/minecraft/world/item/ItemStack;)V"))
    private void heatSync$publishSrg(Container inventory, int slot, ItemStack replacement) {
        heatSync$publishMojmap(inventory, slot, replacement);
    }

    @Group(name = "heatSync$publishMerge", min = 4, max = 4)
    @Redirect(method = "insertItem", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/Container;setItem(ILnet/minecraft/world/item/ItemStack;)V"))
    private void heatSync$publishMojmap(Container inventory, int slot, ItemStack replacement) {
        FoodStackMergeService.foldReplacement(inventory, slot, replacement);
        inventory.setItem(slot, replacement);
    }
}
