package com.goodcontent.heatpipes.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.goodcontent.heatpipes.HeatSyncThermalTags
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

class FoodThermalStateTest {
    @Test
    fun `alcohol ignores legacy spoilage before first tick and cannot inherit cooking age`() {
        TestMinecraftBootstrap.bootstrap()
        val registry = BuiltInRegistries.ITEM
        val tags = registry.tags.toList().associate { it.first to it.second.toList() }
        val drinks = HeatSyncThermalTags.ALCOHOLIC_DRINKS
        // Stand in for the optional brewing mods with an ordinary edible bottled item.
        try {
            registry.bindTags(tags + (drinks to listOf(registry.wrapAsHolder(Items.HONEY_BOTTLE))))
            val bottle = ItemStack(Items.HONEY_BOTTLE)
            val apple = ItemStack(Items.APPLE)
            for (stack in listOf(bottle, apple)) {
                stack.orCreateTag.put("heat_pipes_food", CompoundTag().also { it.putDouble("decay", 2.0) })
            }
            bottle.orCreateTag.putInt("Purity", 3)
            assertEquals(FoodThermalService.Stage.FRESH, FoodThermalService.stage(bottle))
            assertEquals(0xFFFFFF, FoodThermalService.itemTint(bottle))
            assertEquals(FoodThermalService.Stage.ROTTEN, FoodThermalService.stage(apple))
            val ambient = FoodThermalService.Storage.AMBIENT
            FoodThermalService.tick(bottle, ambient, 1)
            FoodThermalService.carryOldestCookingState(listOf(apple), bottle)
            FoodThermalService.tick(bottle, ambient, 1_000_000)
            assertEquals(0.0, decayOf(bottle))
            assertEquals(3, bottle.tag!!.getInt("Purity"))
            assertFalse(FoodThermalService.isFrozen(bottle))
        } finally {
            registry.bindTags(tags)
        }
    }

    @Test
    fun `legacy records migrate without charging the pre-migration gap`() {
        TestMinecraftBootstrap.bootstrap()
        val stack = ItemStack(Items.APPLE)
        stack.orCreateTag.put("heat_pipes_food", CompoundTag().also {
            it.putInt("version", 4)
            it.putInt("temperature_bucket_c", 5)
            it.putInt("last_target_bucket_c", 5)
            it.putBoolean("last_target_appliance", false)
            it.putDouble("temperature_precise_k", 298.15)
            it.putDouble("decay", 0.9)
            it.putLong("last_time", 5)
            it.putDouble("preservation_rate", 1.0)
        })

        FoodThermalService.tick(stack, FoodThermalService.Storage.AMBIENT, 1_000_000)

        assertEquals(0.9, decayOf(stack), 1.0e-9)
        assertFalse(FoodThermalService.isFrozen(stack), "a migrated record must not read as frozen")

        FoodThermalService.tick(stack, FoodThermalService.Storage.AMBIENT, 1_024_000)
        assertEquals(1.0, decayOf(stack), 1.0e-9)
    }

    @Test
    fun `frozen food thaws only after its thaw window in non-frozen storage`() {
        TestMinecraftBootstrap.bootstrap()
        val stack = ItemStack(Items.APPLE)
        FoodThermalService.tick(stack, FoodThermalService.Storage.FROZEN, 0)
        assertTrue(FoodThermalService.isFrozen(stack), "frozen storage must make food uneatable")

        FoodThermalService.tick(stack, FoodThermalService.Storage.AMBIENT, 1_000)
        assertTrue(FoodThermalService.isFrozen(stack), "frozen food must stay uneatable while thawing")

        FoodThermalService.tick(stack, FoodThermalService.Storage.AMBIENT, 1_000 + FoodThermalService.THAW_TICKS - 1)
        assertTrue(FoodThermalService.isFrozen(stack))

        FoodThermalService.tick(stack, FoodThermalService.Storage.AMBIENT, 1_000 + FoodThermalService.THAW_TICKS)
        assertFalse(FoodThermalService.isFrozen(stack), "frozen food must become eatable once the thaw window passes")
    }

    @Test
    fun `leaving storage at tick zero starts a thaw and offline time does not complete it`() {
        TestMinecraftBootstrap.bootstrap()
        val stack = ItemStack(Items.APPLE)
        val ambient = FoodThermalService.Storage.AMBIENT
        FoodThermalService.settle(stack, FoodThermalService.Storage.FROZEN, 0)
        FoodThermalService.settle(stack, ambient, 0)
        assertTrue(FoodThermalService.isFrozen(stack))
        FoodThermalService.settle(stack, ambient, 400)
        FoodThermalService.rebaseCookingClock(stack, 25_000)
        FoodThermalService.settle(stack, ambient, 25_799)
        assertTrue(FoodThermalService.isFrozen(stack))
        FoodThermalService.settle(stack, ambient, 25_800)
        assertFalse(FoodThermalService.isFrozen(stack))
    }

    @Test
    fun `legacy thaw records migrate using their last active timestamp`() {
        TestMinecraftBootstrap.bootstrap()
        val stack = ItemStack(Items.APPLE)
        val ambient = FoodThermalService.Storage.AMBIENT
        val tag = FoodThermalService.state(stack, ambient, 700)
        tag.putLong("warm_since", 100)
        assertTrue(FoodThermalService.isFrozen(stack))
        FoodThermalService.rebaseCookingClock(stack, 10_000)
        assertFalse(tag.contains("warm_since"))
        FoodThermalService.settle(stack, ambient, 10_599)
        assertTrue(FoodThermalService.isFrozen(stack))
        FoodThermalService.settle(stack, ambient, 10_600)
        assertFalse(FoodThermalService.isFrozen(stack))
    }

    @Test
    fun `malformed v5 rate and clock do not freeze food or charge an invalid interval`() {
        TestMinecraftBootstrap.bootstrap()
        val apple = ItemStack(Items.APPLE)
        val ambient = FoodThermalService.Storage.AMBIENT
        val tag = FoodThermalService.state(apple, ambient, 0)
        tag.putDouble("decay", 0.25)
        tag.putDouble("rate", Double.NaN)
        tag.putLong("last_time", Long.MIN_VALUE)
        assertFalse(FoodThermalService.isFrozen(apple))
        FoodThermalService.settle(apple, ambient, 24_000)
        assertEquals(0.25, decayOf(apple))
        assertEquals(1.0, tag.getDouble("rate"))
        assertEquals(24_000L, tag.getLong("last_time"))
        FoodThermalService.settle(apple, ambient, 30_000)
        assertEquals(0.5, decayOf(apple))
        tag.putString("rate", "frozen")
        tag.putDouble("decay", Double.NaN)
        assertFalse(FoodThermalService.isFrozen(apple))
        assertEquals(FoodThermalService.Stage.STALE, FoodThermalService.stage(apple))
        FoodThermalService.settle(apple, ambient, 30_000)
        assertEquals(1.0, decayOf(apple))
    }

    private fun decayOf(stack: ItemStack): Double =
        stack.tag!!.getCompound("heat_pipes_food").getDouble("decay")
}
