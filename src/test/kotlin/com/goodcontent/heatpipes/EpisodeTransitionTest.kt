package com.goodcontent.heatpipes

import com.goodcontent.heatpipes.api.event.BodyTemperatureEpisodeEvent
import com.goodcontent.heatpipes.compat.BodyTemperatureEpisodes
import com.goodcontent.heatpipes.food.FoodThermalEpisodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNotEquals
import net.minecraft.nbt.CompoundTag
import kotlin.test.assertTrue

class EpisodeTransitionTest {
    @Test
    fun `temperature episodes emit only on band transitions`() {
        assertEquals(BodyTemperatureEpisodeEvent.Stage.STRESSED_COLD, BodyTemperatureEpisodes.transition(-75.0, ""))
        assertEquals(BodyTemperatureEpisodeEvent.Stage.STRESSED_HOT, BodyTemperatureEpisodes.transition(75.0, ""))
        assertNull(BodyTemperatureEpisodes.transition(90.0, "active"))
        assertNull(BodyTemperatureEpisodes.transition(40.0, "active"))
        assertEquals(BodyTemperatureEpisodeEvent.Stage.COMFORT_RESTORED, BodyTemperatureEpisodes.transition(25.0, "active"))
        assertNull(BodyTemperatureEpisodes.transition(0.0, ""))
    }

    @Test
    fun `frozen food rejection starts one bounded episode`() {
        val edible: (net.minecraft.resources.ResourceLocation) -> Boolean = { it.toString() == "minecraft:apple" }
        val token = "player:food:123"
        assertTrue(FoodThermalEpisodes.shouldStartEpisode("", "minecraft:apple", edible))
        assertFalse(FoodThermalEpisodes.shouldStartEpisode(token, "minecraft:apple", edible))
        assertTrue(FoodThermalEpisodes.shouldStartEpisode(token, "", edible))
        assertTrue(FoodThermalEpisodes.shouldStartEpisode(token, "invalid item!", edible))
        assertTrue(FoodThermalEpisodes.shouldStartEpisode(token, "removed:fruit", edible))
        assertTrue(FoodThermalEpisodes.shouldStartEpisode(token, "minecraft:stone", edible))
    }

    @Test
    fun `temperature token remains stable for saved episode but never depends on session uptime`() {
        val saved = CompoundTag()
        val first = BodyTemperatureEpisodes.startEpisode(saved)
        val reloaded = saved.copy()
        assertEquals(first, reloaded.getString("HeatSyncThreadTemperatureEpisode"))
        assertEquals(BodyTemperatureEpisodeEvent.Stage.COMFORT_RESTORED, BodyTemperatureEpisodes.transition(0.0, first))
        reloaded.remove("HeatSyncThreadTemperatureEpisode")
        assertNotEquals(first, BodyTemperatureEpisodes.startEpisode(reloaded))
    }
}
