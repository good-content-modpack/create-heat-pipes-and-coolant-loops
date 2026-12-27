package com.goodcontent.heatpipes

import com.goodcontent.heatpipes.content.heat.BoilerHeaterSettings

/** Validated groups, published together at config load/reload. Float storage must be able to distinguish each boundary. */
internal data class HeatConfigLimits(
    val pipes: PipeRange = PipeRange(0f, 400f),
    val boiler: Boiler = Boiler(400f, BoilerHeaterSettings(180f, 260f, 340f, 1f, 2f, 3f)),
    val transducer: Containment = Containment(100_000, 2_000),
) {
    data class PipeRange(val floor: Float, val ceiling: Float)
    data class Boiler(val capacity: Float, val tiers: BoilerHeaterSettings)
    data class Containment(val capacity: Int, val fee: Int) {
        // A lower configured cap stops refill but does not silently erase saved FE above it.
        fun hasRoom(stored: Int): Boolean = stored < capacity
        fun restore(saved: Int): Int = saved.coerceAtLeast(0)
    }

    companion object {
        private val SAFE_HEAT = Float.MAX_VALUE.toDouble() / 2.0

        fun pipeRange(floor: Double, ceiling: Double): PipeRange? {
            if (floor !in 0.0..SAFE_HEAT || ceiling !in 0.0..SAFE_HEAT) return null
            val low = floor.toFloat()
            val high = ceiling.toFloat()
            return PipeRange(low, high).takeIf { low < high }
        }

        fun boiler(capacity: Double, first: Double, second: Double, third: Double,
                   firstCost: Double, secondCost: Double, thirdCost: Double): Boiler? {
            if (capacity !in 100.0..SAFE_HEAT || listOf(first, second, third, firstCost, secondCost, thirdCost)
                    .any { it !in 0.0..capacity }) return null
            val tier1 = first.toFloat()
            val tier2 = second.toFloat()
            val tier3 = third.toFloat()
            if (!(tier1 < tier2 && tier2 < tier3)) return null
            return Boiler(capacity.toFloat(), BoilerHeaterSettings(tier1, tier2, tier3,
                firstCost.toFloat(), secondCost.toFloat(), thirdCost.toFloat()))
        }

        fun containment(capacity: Int, fee: Int): Containment? =
            if (capacity <= 0 || fee !in 1..capacity) null else Containment(capacity, fee)
    }
}
