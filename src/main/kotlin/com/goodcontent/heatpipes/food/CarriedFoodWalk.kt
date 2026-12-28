package com.goodcontent.heatpipes.food

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.item.ItemStack
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.fml.ModList
import net.minecraftforge.items.IItemHandler
import net.minecraftforge.items.IItemHandlerModifiable
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Walks every food stack a player carries: the vanilla inventory, the ender chest,
 * Curios slots when installed, and the item handlers carried items expose (bags,
 * backpacks) up to [MAX_DEPTH] levels deep. Each visited stack passes through
 * [transform] and the returned stack is written back to the slot it came from.
 */
internal object CarriedFoodWalk {
    const val MAX_DEPTH = 2
    private const val CURIOS_MOD_ID = "curios"

    fun walk(player: ServerPlayer, transform: (ItemStack) -> ItemStack) {
        val seen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        for (list in listOf(player.inventory.items, player.inventory.armor, player.inventory.offhand)) {
            for (slot in list.indices) {
                val next = transform(list[slot])
                list[slot] = next
                descend(next, transform, seen, depth = 0, ::itemHandler)
            }
        }
        walkContainer(player.enderChestInventory, transform, seen, depth = 0)
        if (ModList.get().isLoaded(CURIOS_MOD_ID)) CuriosCarriedInventories.walk(player, transform, seen)
    }

    private fun walkContainer(container: Container, transform: (ItemStack) -> ItemStack, seen: MutableSet<Any>, depth: Int) {
        for (slot in 0 until container.containerSize) {
            val stack = container.getItem(slot)
            val next = transform(stack)
            if (next !== stack) container.setItem(slot, next)
            descend(next, transform, seen, depth, ::itemHandler)
        }
    }

    fun walkHandler(handler: IItemHandler, transform: (ItemStack) -> ItemStack, seen: MutableSet<Any>, depth: Int,
                    findHandler: (ItemStack) -> IItemHandler? = ::itemHandler): Boolean {
        if (depth > MAX_DEPTH || handler !is IItemHandlerModifiable || !seen.add(handler)) return false
        var changed = false
        for (slot in 0 until handler.slots) {
            if (FoodInventorySlots.update(handler, slot, shouldVisit = { true },
                    updateContents = { descend(it, transform, seen, depth, findHandler) }, transform = transform)) changed = true
        }
        return changed
    }

    private fun itemHandler(stack: ItemStack): IItemHandler? =
        stack.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null)

    private fun descend(stack: ItemStack, transform: (ItemStack) -> ItemStack, seen: MutableSet<Any>, depth: Int,
                        findHandler: (ItemStack) -> IItemHandler?): Boolean {
        if (stack.isEmpty || depth >= MAX_DEPTH) return false
        val handler = findHandler(stack) ?: return false
        return walkHandler(handler, transform, seen, depth + 1, findHandler)
    }
}
