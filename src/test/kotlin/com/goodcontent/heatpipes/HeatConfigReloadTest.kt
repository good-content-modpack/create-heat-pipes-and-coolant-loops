package com.goodcontent.heatpipes

import com.electronwill.nightconfig.core.CommentedConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

class HeatConfigReloadTest {
    @Test
    fun `reload publishes valid groups independently and keeps the last valid invalidated groups`() {
        val config = HeatSyncConfig
        val spec = config.SPEC
        assertFalse(spec.isLoaded)
        val input = CommentedConfig.inMemory().also { spec.correct(it) }
        fun reload() {
            spec.setConfig(input)
            config.refreshLimits()
        }
        try {
            input.set<Double>("mapping.pipe_min_heat", 25.0)
            input.set<Double>("mapping.pipe_max_heat", 350.0)
            input.set<Int>("impossible_transducer.fe_capacity", 8_000)
            input.set<Int>("impossible_transducer.fe_per_unit", 4_000)
            input.set<Double>("boiler_heater.max_heat", 500.0)
            reload()
            val pipes = config.pipeRange()
            val containment = config.transducerContainment()
            val boiler = config.boilerHeater()
            assertEquals(HeatConfigLimits.PipeRange(25f, 350f), pipes)
            assertEquals(HeatConfigLimits.Containment(8_000, 4_000), containment)
            assertEquals(500f, boiler.capacity)

            // Each value still satisfies its Forge scalar constraint; only the pairs/tiers are invalid.
            input.set<Double>("mapping.pipe_max_heat", 20.0)
            input.set<Int>("impossible_transducer.fe_capacity", 3_000)
            input.set<Double>("boiler_heater.max_heat", 300.0)
            reload()
            assertSame(pipes, config.pipeRange())
            assertSame(containment, config.transducerContainment())
            assertSame(boiler, config.boilerHeater())

            input.set<Int>("impossible_transducer.fe_per_unit", 2_000)
            reload()
            assertEquals(HeatConfigLimits.Containment(3_000, 2_000), config.transducerContainment())
            assertFalse(config.transducerContainment().hasRoom(7_000))
            assertEquals(7_000, config.transducerContainment().restore(7_000))
            assertSame(pipes, config.pipeRange())
            assertSame(boiler, config.boilerHeater())
        } finally {
            spec.setConfig(CommentedConfig.inMemory().also { spec.correct(it) })
            config.refreshLimits()
            spec.setConfig(null)
        }
    }
}
