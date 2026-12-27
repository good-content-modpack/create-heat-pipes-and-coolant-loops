package com.goodcontent.heatpipes.food

import net.minecraft.world.item.ItemStack
import net.minecraftforge.items.IItemHandlerModifiable

/** Forge handlers may return either a shared slot value or a detached snapshot. */
internal object FoodInventorySlots {
    fun update(handler: IItemHandlerModifiable, slot: Int, shouldVisit: (ItemStack) -> Boolean,
               transform: (ItemStack) -> ItemStack) {
        val before = handler.getStackInSlot(slot)
        if (before.isEmpty || !shouldVisit(before)) return
        val after = transform(before.copy())
        if (!ItemStack.matches(before, after)) handler.setStackInSlot(slot, after)
    }
}
