package com.goodcontent.heatpipes.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.SimpleContainer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

class FoodStackMergeServiceTest {
    @Test
    fun `actual partial ItemStack merge weights moved count and preserves stack ownership`() {
        TestMinecraftBootstrap.bootstrap()
        val destination = ItemStack(Items.APPLE, 3)
        destination.orCreateTag.putString("good_content_quality", "orchard")
        destination.orCreateTag.put("good_content_details", CompoundTag().also { it.putInt("grade", 2) })
        thermal(destination, decay = 0.2, lastTime = 100)
        val destinationNonThermal = destination.tag!!.copy().also { it.remove("heat_pipes_food") }

        val source = destination.copy().also {
            it.count = 2
            thermal(it, decay = 0.8, lastTime = 100)
        }
        val sourceBefore = source.copy()
        val output = destination.copy().also { it.count = 4 } // Native transfer already accepted one item.

        FoodStackMergeService.mergeInto(output, destination, source, movedCount = 1)

        assertEquals(4, output.count)
        assertEquals(Items.APPLE, output.item)
        assertEquals(destinationNonThermal, output.tag!!.copy().also { it.remove("heat_pipes_food") })
        val merged = output.tag!!.getCompound("heat_pipes_food")
        assertEquals(0.35, merged.getDouble("decay"), 1.0e-9)
        assertEquals(100L, merged.getLong("last_time"))
        assertEquals(1.0, merged.getDouble("rate"), 1.0e-9)
        assertTrue(ItemStack.matches(source, sourceBefore), "merge bookkeeping must not mutate the source remainder")
    }

    @Test
    fun `weighted values use destination count and actual moved count`() {
        val destination = values(decay = 0.2, lastTime = 80)
        val source = values(decay = 0.8, lastTime = 100)

        val merged = FoodStackMergeService.weighted(destination, 3, source, 1)

        assertEquals(0.35, merged.decay, 1.0e-9)
        assertEquals(100L, merged.lastTime)
    }

    @Test
    fun `snapshot guard leaves ordinary stacks native and accepts a tracked food pair`() {
        TestMinecraftBootstrap.bootstrap()
        val apple = ItemStack(Items.APPLE, 3)
        val stone = ItemStack(Items.COBBLESTONE, 3)
        assertTrue(FoodStackMergeService.canMerge(stone, stone.copy()))
        assertFalse(FoodStackMergeService.needsThermalMerge(stone, stone.copy()))
        assertFalse(FoodStackMergeService.needsThermalMerge(apple, apple.copy()))
        val aged = apple.copy().also { thermal(it, 0.8, 90) }
        assertTrue(FoodStackMergeService.needsThermalMerge(apple, aged))
        assertFalse(FoodStackMergeService.needsThermalMerge(aged, ItemStack.EMPTY))
        val agedBefore = aged.copy()
        FoodStackMergeService.mergeInto(apple, apple, aged, 1)
        assertEquals(3, apple.count)
        assertTrue(ItemStack.matches(agedBefore, aged))
    }

    @Test
    fun `thermal tint preserves base provider color and legacy decay`() {
        TestMinecraftBootstrap.bootstrap()
        val apple = ItemStack(Items.APPLE)
        val base = 0xCC44DD88.toInt()
        assertEquals(base, FoodThermalService.tintBaseColor(apple, base))
        apple.orCreateTag.put("heat_pipes_food", CompoundTag().also { it.putDouble("decay", 1.75) })
        assertEquals(0x916D43, FoodThermalService.itemTint(apple))
        assertEquals(0xCC265E23.toInt(), FoodThermalService.tintBaseColor(apple, base))
    }

    @Test
    fun `merging two untracked stacks never invents a food record`() {
        TestMinecraftBootstrap.bootstrap()
        val destination = ItemStack(Items.APPLE, 3)
        val source = destination.copy().also { it.count = 1 }
        val output = destination.copy().also { it.count = 4 }

        FoodStackMergeService.mergeInto(output, destination, source, movedCount = 1)

        assertTrue(
            output.tag?.contains("heat_pipes_food") != true,
            "an untracked merge must stay untracked so no stale timestamp can charge the world's age",
        )
    }

    @Test
    fun `merging a tracked stack with an untracked one keeps the tracked timestamp`() {
        TestMinecraftBootstrap.bootstrap()
        val destination = ItemStack(Items.APPLE, 1)
        thermal(destination, decay = 0.4, lastTime = 900)
        val source = ItemStack(Items.APPLE, 1)
        val output = destination.copy()

        FoodStackMergeService.mergeInto(output, destination, source, movedCount = 1)

        val merged = output.tag!!.getCompound("heat_pipes_food")
        assertEquals(0.2, merged.getDouble("decay"), 1.0e-9)
        assertEquals(900L, merged.getLong("last_time"))
    }

    @Test
    fun `successive partial transfers preserve the count weighted aggregate`() {
        val original = values(decay = 0.2, lastTime = 10)
        val firstTransfer = values(decay = 0.5, lastTime = 20)
        val secondTransfer = values(decay = 0.8, lastTime = 30)

        val afterFirst = FoodStackMergeService.weighted(original, 3, firstTransfer, 1)
        val afterSecond = FoodStackMergeService.weighted(afterFirst, 4, secondTransfer, 2)

        assertEquals((0.2 * 3 + 0.5 + 0.8 * 2) / 6, afterSecond.decay, 1.0e-9)
        assertEquals(30L, afterSecond.lastTime)
    }

    @Test
    fun `split and recombine keep the outstanding thaw delay`() {
        TestMinecraftBootstrap.bootstrap()
        val ambient = FoodThermalService.Storage.AMBIENT
        val stack = ItemStack(Items.APPLE, 4)
        FoodThermalService.settle(stack, FoodThermalService.Storage.FROZEN, 0)
        FoodThermalService.settle(stack, ambient, 0)
        FoodThermalService.settle(stack, ambient, 400)
        val source = stack.split(2)
        val output = stack.copyWithCount(4)
        FoodStackMergeService.mergeInto(output, stack, source, 2)
        FoodThermalService.settle(output, ambient, 1199)
        assertTrue(FoodThermalService.isFrozen(output))
        FoodThermalService.settle(output, ambient, 1200)
        assertFalse(FoodThermalService.isFrozen(output))
        assertTrue(FoodThermalService.isFrozen(source))
    }

    @Test
    fun `a warm destination cannot thaw frozen units immediately`() {
        TestMinecraftBootstrap.bootstrap()
        val ambient = FoodThermalService.Storage.AMBIENT
        val destination = ItemStack(Items.APPLE)
        val source = ItemStack(Items.APPLE, 2)
        FoodThermalService.settle(destination, ambient, 500)
        FoodThermalService.settle(source, FoodThermalService.Storage.FROZEN, 500)
        val before = source.copy()
        val output = destination.copyWithCount(2)
        FoodStackMergeService.mergeInto(output, destination, source, 1)
        FoodThermalService.settle(output, ambient, 1699)
        assertTrue(FoodThermalService.isFrozen(output))
        FoodThermalService.settle(output, ambient, 1700)
        assertFalse(FoodThermalService.isFrozen(output))
        assertTrue(ItemStack.matches(before, source))
    }

    @Test
    fun `thermal relaxation cannot override native rejection of tools or stack size one food`() {
        TestMinecraftBootstrap.bootstrap()
        val tool = ItemStack(Items.IRON_PICKAXE)
        assertFalse(FoodStackMergeService.canMergeThermal(tool, tool.copy()))
        val single = ItemStack(Items.MUSHROOM_STEW)
        assertTrue(single.isEdible && !single.isStackable)
        val aged = single.copy().also { thermal(it, decay = 0.2, lastTime = 100) }
        assertFalse(FoodStackMergeService.canMergeThermal(single, aged))
        val apple = ItemStack(Items.APPLE)
        assertTrue(FoodStackMergeService.canMergeThermal(apple, apple.copy().also { thermal(it, 0.2, 100) }))
    }

    @Test
    fun `partial replacement is folded before a listener can probe another inventory`() {
        TestMinecraftBootstrap.bootstrap()
        val parent = SimpleContainer(1)
        val old = ItemStack(Items.APPLE, 63).also { thermal(it, 0.2, 100) }
        val offered = ItemStack(Items.APPLE, 2).also { thermal(it, 0.8, 100) }
        val remainder = offered.copyWithCount(1)
        parent.setItem(0, old)
        parent.addListener {
            val nested = net.minecraftforge.items.wrapper.InvWrapper(SimpleContainer(1))
            nested.insertItem(0, remainder, true)
            assertEquals((0.2 * 63 + 0.8) / 64, it.getItem(0).orCreateTag.getCompound("heat_pipes_food").getDouble("decay"), 1.0e-9)
        }
        val replacement = offered.copyWithCount(64)
        FoodStackMergeService.foldReplacement(parent, 0, replacement)
        parent.setItem(0, replacement)
        assertEquals(64, replacement.count)
        assertTrue(ItemStack.matches(remainder, offered.copyWithCount(1)))
    }

    @Test
    fun `partial merge accounts for both elapsed intervals before following settlement`() {
        TestMinecraftBootstrap.bootstrap()
        val ambient = FoodThermalService.Storage.AMBIENT
        val cold = FoodThermalService.Storage.COLD
        val old = ItemStack(Items.APPLE, 63).also { FoodThermalService.settle(it, ambient, 100) }
        val newer = ItemStack(Items.APPLE, 2).also { FoodThermalService.settle(it, cold, 1300) }
        val originalSource = newer.copy()
        val output = old.copyWithCount(64)
        FoodStackMergeService.mergeAt(output, old, newer, 1, 2500)
        FoodThermalService.settle(output, ambient, 2600)
        val expected = ((2400.0 * 63 + 1200.0 * 0.1) / 64 + 100) / 24000
        assertEquals(expected, output.orCreateTag.getCompound("heat_pipes_food").getDouble("decay"), 1.0e-9)
        assertTrue(ItemStack.matches(newer, originalSource))
    }

    @Test
    fun `legacy and versionless decay survive merge without billing pre migration time`() {
        TestMinecraftBootstrap.bootstrap()
        for (version in listOf(null, 3, 4)) {
            val old = ItemStack(Items.APPLE)
            old.orCreateTag.put("heat_pipes_food", CompoundTag().also {
                version?.let { version -> it.putInt("version", version) }
                it.putDouble("decay", 0.2)
                it.putLong("last_time", 1)
                it.putDouble("preservation_rate", 0.1)
            })
            val output = old.copyWithCount(2)
            FoodStackMergeService.mergeAt(output, old, ItemStack(Items.APPLE), 1, 1_000_000)
            FoodThermalService.settle(output, FoodThermalService.Storage.AMBIENT, 1_002_400)
            assertEquals(0.2, output.orCreateTag.getCompound("heat_pipes_food").getDouble("decay"), 1.0e-9)
        }
    }

    private fun values(decay: Double, lastTime: Long) =
        FoodStackMergeService.ThermalValues(decay = decay, lastTime = lastTime, rate = 1.0, present = true)

    private fun thermal(stack: ItemStack, decay: Double, lastTime: Long) {
        stack.orCreateTag.put("heat_pipes_food", CompoundTag().also {
            it.putInt("version", 5)
            it.putDouble("decay", decay)
            it.putLong("last_time", lastTime)
            it.putDouble("rate", 1.0)
            it.putLong("warm_since", 0L)
        })
    }
}
