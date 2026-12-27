package com.goodcontent.heatpipes.food

import net.minecraft.world.item.ItemStack
import net.minecraftforge.items.IItemHandlerModifiable

/** Forge handlers may return either a shared slot value or a detached snapshot. */
internal object FoodInventorySlots {
    fun update(handler: IItemHandlerModifiable, slot: Int, shouldVisit: (ItemStack) -> Boolean,
               updateContents: (ItemStack) -> Boolean = { false },
               transform: (ItemStack) -> ItemStack): Boolean {
        val before = handler.getStackInSlot(slot)
        if (before.isEmpty || !shouldVisit(before)) return false
        val after = transform(before.copy())
        // UUID-backed bags can have identical outer NBT but distinct live inventory
        // caches. Publish the edited owner as well as its detached child slots.
        if (!updateContents(after) && ItemStack.matches(before, after)) return false
        handler.setStackInSlot(slot, after)
        return true
    }
}
