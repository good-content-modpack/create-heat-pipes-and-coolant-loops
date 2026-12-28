package com.goodcontent.heatpipes.content.energy

import com.goodcontent.heatpipes.api.impossible.IImpossibleMatterSource
import com.goodcontent.heatpipes.api.impossible.ImpossibleUnbindingResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class EnergyLadderMathTest {
    @Test fun `ineligible requests never query a source or the grid`() {
        val blocked = sequenceOf(IImpossibleMatterSource { _, _ -> fail("unexpected source query") })
        for ((stored, cost, rate) in listOf(Triple(1, 0, 1L), Triple(1, 2, 1L), Triple(1, 1, 0L))) {
            assertNull(EnergyLadderMath.firstUnbinding(blocked, stored, cost, rate) { fail("unexpected demand") })
        }
        assertNull(EnergyLadderMath.firstUnbinding(emptySequence(), 1, 1, 1L) { fail("no source") })
    }

    @Test fun `invalid grid demand and subnormal oversupply cannot authorize an unbinding`() {
        for (demand in listOf(Double.NaN, Double.POSITIVE_INFINITY, 0.0, -1.0, Double.MIN_VALUE)) {
            assertNull(EnergyLadderMath.exactUnbinding(1, 1, 1L,
                { ImpossibleUnbindingResult(it, 2 * Double.MIN_VALUE, 0f) }, { demand }))
        }
    }

    @Test
    fun `FE limits containment but never contributes AE`() {
        val plan = EnergyLadderMath.planUnbinding(
            availableUnits = 8,
            previewAe = 800.0,
            previewHeat = 40f,
            storedFe = 450,
            fePerUnit = 200,
            gridDemandAe = 1000.0,
            unitsPerTick = 4,
        )

        assertEquals(2, plan.units)
        assertEquals(400, plan.containmentFe)
        assertEquals(200.0, plan.ae)
        assertEquals(10f, plan.heat)
    }

    @Test
    fun `a single representable decimal demand boundary is allowed but genuine shortfall is not`() {
        fun plan(demand: Double) = EnergyLadderMath.planUnbinding(4, 0.4, 20f, 800, 200, demand, 4)
        assertEquals(3L, plan(0.3).units)
        assertEquals(2L, plan(Math.nextDown(0.3)).units)
        assertEquals(2L, plan(0.299).units)
        val exact = EnergyLadderMath.exactUnbinding(600, 200, 3,
            { units -> ImpossibleUnbindingResult(units, 0.1 * units, 0f) }, { minOf(0.3, it) })
        assertEquals(3L, exact?.request)
    }

    @Test
    fun `grid demand prevents unbinding and daughter production`() {
        val plan = EnergyLadderMath.planUnbinding(4, 400.0, 20f, 10_000, 200, 99.0, 4)
        assertEquals(UnbindingPlan(0, 0, 0.0, 0.0f), plan)
    }

    @Test
    fun `parallel scale remains fixed per transducer`() {
        val plan = EnergyLadderMath.planUnbinding(20, 2_000.0, 100f, 20_000, 200, 20_000.0, 3)
        assertEquals(3, plan.units)
        assertEquals(300.0, plan.ae)
    }

    @Test
    fun `native nonlinear quotes are checked for the exact request and FE pays only the actual commit`() {
        val requests = mutableListOf<Long>()
        val selected = assertNotNull(EnergyLadderMath.exactUnbinding(1200, 200, 8, { request ->
            requests += request
            val output = when (request) {
                6L -> 300.0
                3L -> 270.0
                else -> 100.0
            }
            ImpossibleUnbindingResult(request, output, request.toFloat())
        }, { minOf(110.0, it) }))
        assertEquals(listOf(6L, 3L, 1L), requests)
        assertEquals(1L, selected.request)
        assertEquals(100.0, selected.quote.ae()) // This single unit releases more than 300 / 6 AE.
        assertEquals(0, EnergyLadderMath.committedFe(0, selected.request, 200))
        assertEquals(200, EnergyLadderMath.committedFe(1, 3, 200))
        assertEquals(600, EnergyLadderMath.committedFe(3, 3, 200))
        assertEquals(600, EnergyLadderMath.committedFe(Long.MAX_VALUE, 3, 200))
        assertEquals(42.0, EnergyLadderMath.retainedAfterInjection(100.0, 42.0))
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 101.0))
            assertNull(EnergyLadderMath.retainedAfterInjection(100.0, invalid))
    }

    @Test
    fun `empty and unusable first sources cannot stall a later stocked source`() {
        val visited = mutableListOf<String>()
        fun source(name: String, returned: (Long) -> ImpossibleUnbindingResult) = IImpossibleMatterSource { request, simulate ->
            assertTrue(simulate, "source selection must not spend inventory")
            visited += name
            returned(request)
        }
        val empty = source("empty") { ImpossibleUnbindingResult(0, 0.0, 0f) }
        val overDemand = source("over-demand") { ImpossibleUnbindingResult(it, 100.0, 1f) }
        val stocked = source("stocked") { ImpossibleUnbindingResult(it, 10.0, 1f) }
        val later = source("later") { fail("quoted a source after selecting the first usable one") }
        val selected = assertNotNull(EnergyLadderMath.firstUnbinding(sequenceOf(empty, overDemand, stocked, later),
            200, 200, 2) { minOf(20.0, it) })
        assertEquals(listOf("empty", "over-demand", "stocked"), visited)
        assertSame(stocked, selected.first)
        assertEquals(1L, selected.second.request)
        assertEquals(10.0, selected.second.quote.ae())
    }

    @Test
    fun `invalid or non-finite inputs produce an empty plan`() {
        val empty = UnbindingPlan(0, 0, 0.0, 0.0f)
        val valid = listOf<Number>(4L, 400.0, 20f, 10_000, 200, 400.0, 4L)
        val invalidRows = listOf(
            valid.toMutableList().also { it[0] = 0L },
            valid.toMutableList().also { it[1] = 0.0 },
            valid.toMutableList().also { it[1] = Double.NaN },
            valid.toMutableList().also { it[2] = -1f },
            valid.toMutableList().also { it[2] = Float.NaN },
            valid.toMutableList().also { it[3] = -1 },
            valid.toMutableList().also { it[4] = 0 },
            valid.toMutableList().also { it[5] = 0.0 },
            valid.toMutableList().also { it[5] = Double.POSITIVE_INFINITY },
            valid.toMutableList().also { it[6] = 0L },
        )

        invalidRows.forEach { row ->
            assertEquals(
                empty,
                EnergyLadderMath.planUnbinding(
                    availableUnits = row[0].toLong(),
                    previewAe = row[1].toDouble(),
                    previewHeat = row[2].toFloat(),
                    storedFe = row[3].toInt(),
                    fePerUnit = row[4].toInt(),
                    gridDemandAe = row[5].toDouble(),
                    unitsPerTick = row[6].toLong(),
                ),
            )
        }
    }

    @Test
    fun `per-unit AE underflow produces an empty plan`() {
        val plan = EnergyLadderMath.planUnbinding(
            availableUnits = Long.MAX_VALUE,
            previewAe = Double.MIN_VALUE,
            previewHeat = 1f,
            storedFe = Int.MAX_VALUE,
            fePerUnit = 1,
            gridDemandAe = 1.0,
            unitsPerTick = 1,
        )

        assertEquals(UnbindingPlan(0, 0, 0.0, 0.0f), plan)
    }
}
