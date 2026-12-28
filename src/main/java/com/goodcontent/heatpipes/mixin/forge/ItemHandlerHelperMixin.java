package com.goodcontent.heatpipes.mixin.forge;

import com.goodcontent.heatpipes.food.FoodStackMergeService;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.wrapper.InvWrapper;
import net.minecraftforge.items.wrapper.SidedInvWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ItemHandlerHelper.class, remap = false)
abstract class ItemHandlerHelperMixin {
    @Redirect(method = "insertItemStacked", at = @At(value = "INVOKE",
        target = "Lnet/minecraftforge/items/ItemHandlerHelper;canItemStacksStackRelaxed(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
    private static boolean heatSync$offerOnlyToSettlingOwners(ItemStack first, ItemStack second,
        IItemHandler owner, ItemStack offered, boolean simulate) {
        if (ItemHandlerHelper.canItemStacksStackRelaxed(first, second)) return true;
        // Exact classes only: a subclass may override insertItem and bypass settlement.
        var type = owner.getClass();
        return (type == ItemStackHandler.class || type == InvWrapper.class || type == SidedInvWrapper.class)
            && FoodStackMergeService.canMergeThermal(first, second);
    }
}
