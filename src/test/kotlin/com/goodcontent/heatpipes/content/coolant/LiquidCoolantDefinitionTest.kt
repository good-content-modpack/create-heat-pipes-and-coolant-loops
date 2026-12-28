package com.goodcontent.heatpipes.content.coolant

import com.google.gson.JsonParser
import net.minecraft.resources.ResourceLocation
import net.minecraftforge.fluids.FluidType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiquidCoolantDefinitionTest {
    @Test
    fun parsesJsonDefinitions() {
        val json = JsonParser.parseString(
            """
            {
              "cold_fluid": "minecraft:water",
              "hot_fluid": "heat_pipes:hot_water",
              "heat_per_bucket": 400.0,
              "cooling_per_bucket": 320.0
            }
            """.trimIndent(),
        ).asJsonObject

        val definition = LiquidCoolantDefinition.fromJson(id("heat_pipes:test"), json)

        assertEquals(id("minecraft:water"), definition.coldFluid)
        assertEquals(id("heat_pipes:hot_water"), definition.hotFluid)
        assertEquals(400.0f, definition.heatPerBucket)
        assertEquals(320.0f, definition.coolingPerBucket)
    }

    @Test
    fun scalesBucketCostsLinearly() {
        val definition = LiquidCoolantDefinition(
            id = id("heat_pipes:test"),
            coldFluid = id("minecraft:water"),
            hotFluid = id("heat_pipes:hot_water"),
            heatPerBucket = 400.0f,
            coolingPerBucket = 320.0f,
        )

        assertEquals(400.0f, definition.heatRequired(FluidType.BUCKET_VOLUME))
        assertEquals(100.0f, definition.heatRequired(250))
        assertEquals(160.0f, definition.coolingRequired(500))
    }

    @Test
    fun rejectsInvalidDefinitions() {
        assertFailsWith<IllegalArgumentException> {
            LiquidCoolantDefinition(
                id = id("heat_pipes:bad"),
                coldFluid = id("minecraft:water"),
                hotFluid = id("minecraft:water"),
                heatPerBucket = 400.0f,
                coolingPerBucket = 320.0f,
            )
        }

        val badHeat = assertFailsWith<IllegalArgumentException> {
            LiquidCoolantDefinition(
                id = id("heat_pipes:bad_heat"),
                coldFluid = id("minecraft:water"),
                hotFluid = id("heat_pipes:hot_water"),
                heatPerBucket = 0.0f,
                coolingPerBucket = 320.0f,
            )
        }
        assertTrue(badHeat.message.orEmpty().contains("heat_per_bucket"))

        val badCooling = assertFailsWith<IllegalArgumentException> {
            LiquidCoolantDefinition(
                id = id("heat_pipes:bad_cooling"),
                coldFluid = id("minecraft:water"),
                hotFluid = id("heat_pipes:hot_water"),
                heatPerBucket = 400.0f,
                coolingPerBucket = 0.0f,
            )
        }
        assertTrue(badCooling.message.orEmpty().contains("cooling_per_bucket"))

        val energyPositiveLoop = assertFailsWith<IllegalArgumentException> {
            LiquidCoolantDefinition(
                id = id("heat_pipes:energy_positive"),
                coldFluid = id("minecraft:water"),
                hotFluid = id("heat_pipes:hot_water"),
                heatPerBucket = 400.0f,
                coolingPerBucket = 401.0f,
            )
        }
        assertTrue(energyPositiveLoop.message.orEmpty().contains("must be <= heat_per_bucket"))
    }

    @Test
    fun rejectsTheEmptySentinelInEitherDirection() {
        val water = id("minecraft:water")
        val empty = id("minecraft:empty")
        for ((cold, hot) in listOf(water to empty, empty to water)) {
            val error = assertFailsWith<IllegalArgumentException> {
                LiquidCoolantDefinition(id("heat_pipes:bad"), cold, hot, 400f, 320f)
            }
            assertTrue(error.message.orEmpty().contains("minecraft:empty"))
        }
        assertFailsWith<IllegalArgumentException> {
            LiquidCoolantDefinition(id("heat_pipes:bad"), water, id("heat_pipes:hot_water"), Float.POSITIVE_INFINITY, 320f)
        }
    }

    @Test
    fun rejectsConflictingEndpointsBeforePublishingEitherDirection() {
        val a = id("heat_pipes:a")
        val b = id("heat_pipes:b")
        val c = id("heat_pipes:c")
        val first = LiquidCoolantDefinition(id("heat_pipes:first"), a, b, 20f, 10f)
        for ((cold, hot) in listOf(a to c, c to b, b to c, c to a)) {
            val second = LiquidCoolantDefinition(id("heat_pipes:second"), cold, hot, 20f, 10f)
            for ((accepted, rejected) in listOf(first to second, second to first)) {
                val endpoints = mutableMapOf<ResourceLocation, LiquidCoolantDefinition>()
                addDisjointCoolant(endpoints, accepted)
                val before = endpoints.toMap()
                assertFailsWith<IllegalArgumentException> { addDisjointCoolant(endpoints, rejected) }
                assertEquals(before, endpoints)
                assertEquals(setOf(accepted.coldFluid, accepted.hotFluid), endpoints.keys)
            }
        }
    }

    @Test
    fun numericJsonOverflowIsRejectedBeforePublication() {
        val json = JsonParser.parseString("""{"cold_fluid":"minecraft:water","hot_fluid":"heat_pipes:hot_water",
            "heat_per_bucket":1e40,"cooling_per_bucket":320}""").asJsonObject
        assertFailsWith<IllegalArgumentException> { LiquidCoolantDefinition.fromJson(id("heat_pipes:bad"), json) }
        json.addProperty("heat_per_bucket", Float.MAX_VALUE)
        assertEquals(Float.MAX_VALUE, LiquidCoolantDefinition.fromJson(id("heat_pipes:ok"), json).heatRequired(1000))
        json.addProperty("cooling_per_bucket", 1e40)
        assertFailsWith<IllegalArgumentException> { LiquidCoolantDefinition.fromJson(id("heat_pipes:bad"), json) }
    }

    @Test
    fun extremeFiniteBucketCostsAreHandledBeforeCommit() {
        val water = id("minecraft:water")
        val hot = id("heat_pipes:hot_water")
        val definition = LiquidCoolantDefinition(id("heat_pipes:test"), water, hot, Float.MAX_VALUE, Float.MAX_VALUE)
        assertEquals(Float.MAX_VALUE, definition.heatRequired(1000))
        assertNull(definition.heatRequired(1001))
        assertNull(definition.coolingRequired(Int.MAX_VALUE))
        assertNull(definition.heatRequired(0))
        val tiny = definition.copy(heatPerBucket = Float.MIN_VALUE, coolingPerBucket = Float.MIN_VALUE)
        assertNull(tiny.heatRequired(1))
        assertEquals(Float.MIN_VALUE, tiny.coolingRequired(1000))
        assertEquals(0f, CoolantExchangeLogic.computeExchange(water, 1000, Float.MAX_VALUE, Float.MAX_VALUE, definition)?.resultingHeat)
        assertNull(CoolantExchangeLogic.computeExchange(water, 1001, Float.MAX_VALUE, Float.MAX_VALUE, definition))
        assertNull(CoolantExchangeLogic.computeExchange(hot, 1000, Float.MAX_VALUE, Float.MAX_VALUE, definition))
        assertNull(CoolantExchangeLogic.computeExchange(water, 1000, Float.NaN, Float.MAX_VALUE, definition))
    }

    @Test
    fun aPartialBucketNeedsARepresentableHeatDeltaInEitherDirection() {
        val cold = id("minecraft:water")
        val hot = id("heat_pipes:hot_water")
        val tiny = LiquidCoolantDefinition(id("heat_pipes:tiny"), cold, hot, 0.001f, 0.001f)
        assertEquals(0.000001f, tiny.heatRequired(1))
        assertNull(CoolantExchangeLogic.computeExchange(cold, 1, 500f, 1000f, tiny))
        assertNull(CoolantExchangeLogic.computeExchange(hot, 1, 500f, 1000f, tiny))
        val normal = tiny.copy(heatPerBucket = 500f, coolingPerBucket = 250f)
        assertEquals(499.5f, CoolantExchangeLogic.computeExchange(cold, 1, 500f, 1000f, normal)?.resultingHeat)
        assertEquals(500.25f, CoolantExchangeLogic.computeExchange(hot, 1, 500f, 1000f, normal)?.resultingHeat)
    }

    @Test
    fun matchesHelpersUseExactFluidIds() {
        val definition = LiquidCoolantDefinition(
            id = id("heat_pipes:test"),
            coldFluid = id("minecraft:water"),
            hotFluid = id("heat_pipes:hot_water"),
            heatPerBucket = 400.0f,
            coolingPerBucket = 320.0f,
        )

        assertTrue(definition.matchesCold(id("minecraft:water")))
        assertTrue(definition.matchesHot(id("heat_pipes:hot_water")))
        assertTrue(!definition.matchesCold(id("heat_pipes:hot_water")))
        assertTrue(!definition.matchesHot(id("minecraft:water")))
    }

    private fun id(value: String): ResourceLocation = ResourceLocation.parse(value)
}
