package com.goodcontent.heatpipes.food

import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraftforge.items.IItemHandler
import net.minecraftforge.items.ItemStackHandler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame

class FoodInventorySlotsTest {
    private class ObservedHandler(private val snapshots: Boolean) : ItemStackHandler(2) {
        var changes = 0
        override fun getStackInSlot(slot: Int): ItemStack = super.getStackInSlot(slot).let { if (snapshots) it.copy() else it }
        override fun setStackInSlot(slot: Int, stack: ItemStack) {
            if (!ItemStack.matches(super.getStackInSlot(slot), stack)) {
                super.setStackInSlot(slot, if (snapshots) stack.copy() else stack)
                changes++
            }
        }
    }

    @Test fun `tracked slot updates notify live and snapshot handlers without mutating the old item`() {
        TestMinecraftBootstrap.bootstrap()
        for (snapshots in listOf(false, true)) {
            val handler = ObservedHandler(snapshots)
            handler.setStackInSlot(0, ItemStack(Items.APPLE))
            handler.setStackInSlot(1, ItemStack(Items.STICK))
            val uneaten = handler.getStackInSlot(0)
            handler.changes = 0
            FoodInventorySlots.update(handler, 0, { it.`is`(Items.APPLE) }) { detached ->
                FoodThermalService.tick(detached, FoodThermalService.Storage.AMBIENT, 10L)
            }
            assertFalse(uneaten.hasTag())
            assertNotSame(uneaten, handler.getStackInSlot(0))
            assertEquals(10L, handler.getStackInSlot(0).tag!!.getCompound("heat_pipes_food").getLong("last_time"))
            assertEquals(1, handler.changes)
            FoodInventorySlots.update(handler, 0, { true }) { it }
            FoodInventorySlots.update(handler, 1, { it.`is`(Items.APPLE) }) { error("Visited incompatible slot") }
            assertEquals(1, handler.changes)
        }
    }

    @Test fun `changed nested inventory publishes detached owner even with equal outer tags`() {
        TestMinecraftBootstrap.bootstrap()
        val owner = ItemStackHandler(1)
        val original = ItemStack(Items.CHEST)
        owner.setStackInSlot(0, original)
        val changed = FoodInventorySlots.update(owner, 0, { true }, { detached ->
            assertNotSame(original, detached)
            true
        }) { it }
        assertEquals(true, changed)
        val published = owner.getStackInSlot(0)
        assertNotSame(original, published)
        assertEquals(true, ItemStack.matches(original, published))
        assertFalse(FoodInventorySlots.update(owner, 0, { true }, { false }) { it })
        kotlin.test.assertSame(published, owner.getStackInSlot(0))
    }

    @Test fun `carried scan enters two bag levels but does not query the third`() {
        TestMinecraftBootstrap.bootstrap()
        val root = ItemStackHandler(1)
        val outer = ItemStackHandler(1)
        val inner = ItemStackHandler(2)
        root.setStackInSlot(0, ItemStack(Items.CHEST))
        outer.setStackInSlot(0, ItemStack(Items.BARREL))
        inner.setStackInSlot(0, ItemStack(Items.APPLE))
        inner.setStackInSlot(1, ItemStack(Items.SHULKER_BOX))
        val transformed = mutableListOf<net.minecraft.world.item.Item>()
        CarriedFoodWalk.walkHandler(root, { stack -> transformed += stack.item; stack }, mutableSetOf(), depth = 0) { stack ->
            when (stack.item) {
                Items.CHEST -> outer
                Items.BARREL -> inner
                else -> error("queried beyond the second bag")
            }
        }
        assertEquals(listOf(Items.CHEST, Items.BARREL, Items.APPLE, Items.SHULKER_BOX), transformed)
    }

    @Test fun `carried rebase publishes a mutated snapshot but never writes through read only slots`() {
        TestMinecraftBootstrap.bootstrap()
        val handler = ObservedHandler(true)
        val apple = ItemStack(Items.APPLE)
        FoodThermalService.state(apple, FoodThermalService.Storage.AMBIENT, 10L)
        handler.setStackInSlot(0, apple)
        handler.changes = 0
        val readOnly = object : IItemHandler by handler {}
        // Exercise the last supported handler depth; probing an ItemStack's own Forge capabilities needs transformation.
        CarriedFoodWalk.walkHandler(readOnly, { error("Visited an unwritable slot") }, mutableSetOf(), CarriedFoodWalk.MAX_DEPTH)
        CarriedFoodWalk.walkHandler(handler, { FoodThermalService.rebaseCookingClock(it, 300L); it }, mutableSetOf(), CarriedFoodWalk.MAX_DEPTH)
        assertEquals(10L, apple.tag!!.getCompound("heat_pipes_food").getLong("last_time"))
        assertEquals(300L, handler.getStackInSlot(0).tag!!.getCompound("heat_pipes_food").getLong("last_time"))
        assertEquals(1, handler.changes)
    }
}
