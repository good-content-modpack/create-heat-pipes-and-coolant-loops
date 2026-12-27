package com.goodcontent.heatpipes.content.coolant

import net.minecraft.resources.ResourceLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CoolantExchangeLogicTest {
    private val definition = LiquidCoolantDefinition(
        id = id("heat_pipes:test"),
        coldFluid = id("minecraft:water"),
        hotFluid = id("heat_pipes:hot_water"),
        heatPerBucket = 400.0f,
        coolingPerBucket = 320.0f,
    )

    @Test fun rejectsInvalidBoundsAndExchangesTooSmallToChangeTheStoredFloat() {
        for (fluid in listOf(definition.coldFluid, definition.hotFluid)) {
            for (bad in listOf(-1f, Float.NaN, Float.POSITIVE_INFINITY)) {
                assertNull(CoolantExchangeLogic.computeExchange(fluid, 1000, bad, 800f, definition))
                assertNull(CoolantExchangeLogic.computeExchange(fluid, 1000, 500f, bad, definition))
            }
            assertNull(CoolantExchangeLogic.computeExchange(fluid, 1, Float.MAX_VALUE, Float.MAX_VALUE, definition))
        }
    }

    @Test
    fun heatsSupportedColdFluidWhenEnoughHeatIsStored() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("minecraft:water"),
            amount = 1000,
            currentHeat = 500.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        requireNotNull(result)
        assertEquals(id("heat_pipes:hot_water"), result.targetFluid)
        assertEquals(100.0f, result.resultingHeat)
    }

    @Test
    fun doesNotHeatWithoutEnoughStoredHeat() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("minecraft:water"),
            amount = 1000,
            currentHeat = 399.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        assertNull(result)
    }

    @Test
    fun coolsSupportedHotFluidWhenEnoughCapacityIsAvailable() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("heat_pipes:hot_water"),
            amount = 1000,
            currentHeat = 100.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        requireNotNull(result)
        assertEquals(id("minecraft:water"), result.targetFluid)
        assertEquals(420.0f, result.resultingHeat)
    }

    @Test
    fun doesNotCoolWithoutEnoughRemainingCapacity() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("heat_pipes:hot_water"),
            amount = 1000,
            currentHeat = 481.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        assertNull(result)
    }

    @Test
    fun ignoresUnsupportedFluids() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("minecraft:lava"),
            amount = 1000,
            currentHeat = 999.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        assertNull(result)
    }

    @Test
    fun heatsWhenStoredHeatIsExactlyRequired() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("minecraft:water"),
            amount = 500,
            currentHeat = 200.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        requireNotNull(result)
        assertEquals(id("heat_pipes:hot_water"), result.targetFluid)
        assertEquals(0.0f, result.resultingHeat)
    }

    @Test
    fun coolsWhenCapacityExactlyFitsReleasedHeat() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("heat_pipes:hot_water"),
            amount = 1000,
            currentHeat = 480.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        requireNotNull(result)
        assertEquals(id("minecraft:water"), result.targetFluid)
        assertEquals(800.0f, result.resultingHeat)
    }

    @Test
    fun scalesHeatExchangeForPartialBuckets() {
        val result = CoolantExchangeLogic.computeExchange(
            fluidId = id("minecraft:water"),
            amount = 250,
            currentHeat = 120.0f,
            maxHeat = 800.0f,
            definition = definition,
        )

        requireNotNull(result)
        assertEquals(id("heat_pipes:hot_water"), result.targetFluid)
        assertEquals(20.0f, result.resultingHeat)
    }

    @Test
    fun doesNotConvertWhenTheStoredHeatCannotRepresentTheChange() {
        val tiny = definition.copy(heatPerBucket = Float.MIN_VALUE, coolingPerBucket = Float.MIN_VALUE)
        assertNull(CoolantExchangeLogic.computeExchange(tiny.coldFluid, 1000, 500f, 800f, tiny))
        assertNull(CoolantExchangeLogic.computeExchange(tiny.hotFluid, 1000, 100f, 800f, tiny))
    }

    private fun id(value: String): ResourceLocation = ResourceLocation.parse(value)
}
