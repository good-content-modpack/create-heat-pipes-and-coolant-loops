package com.goodcontent.heatpipes.api

import com.goodcontent.heatpipes.content.heat.HeatPipeBlockEntity
import net.minecraft.core.Direction

/** Adapts legacy HU without creating a second thermal store or a hidden, non-invertible band. */
class HeatStorageThermalBody @JvmOverloads constructor(
    private val storage: IHeatStorage,
    private val mapping: () -> Mapping = { Mapping.DEFAULT },
) : IThermalBody {
    data class Mapping(val ambientHeat: Double, val ambientKelvin: Double, val heatPerKelvin: Double) {
        private fun coldCapacity(floor: Double): Double = maxOf(heatPerKelvin, (ambientHeat - floor) / ambientKelvin)
        internal fun capacity(heat: Double, floor: Double) = if (heat < ambientHeat) coldCapacity(floor) else heatPerKelvin
        internal fun kelvin(heat: Double, floor: Double) = ambientKelvin + (heat - ambientHeat) / capacity(heat, floor)
        internal fun heat(temperature: Double, floor: Double) = ambientHeat +
            (temperature - ambientKelvin) * if (temperature < ambientKelvin) coldCapacity(floor) else heatPerKelvin

        companion object {
            val DEFAULT = Mapping(100.0, 295.15, 0.25)
        }
    }
    private fun floor(): Double = when (storage) {
        is HeatPipeBlockEntity -> storage.minHeat().toDouble()
        else -> 0.0
    }

    // A floor below the linear 0 K point stretches only the cold segment, retaining reversible HU.
    override fun temperatureKelvin(): Double {
        val floor = floor()
        val heat = storage.getHeat().toDouble()
        val units = mapping()
        return if (heat.isFinite()) units.kelvin(maxOf(floor, heat), floor).coerceAtLeast(0.0) else units.ambientKelvin
    }

    override fun minTemperatureKelvin(): Double = floor().let { mapping().kelvin(it, it).coerceAtLeast(0.0) }
    override fun maxTemperatureKelvin(): Double {
        val floor = floor()
        // Overheated owned states can briefly exceed the fill limit. Report the real
        // temperature so reporting then assigning it never silently discards that heat.
        val upper = maxOf(floor, storage.getMaxHeat().toDouble().takeIf(Double::isFinite) ?: floor,
            storage.getHeat().toDouble().takeIf(Double::isFinite) ?: floor)
        return mapping().kelvin(upper, floor).coerceAtLeast(0.0)
    }

    override fun heatCapacityHUPerK(): Double = mapping().capacity(storage.getHeat().toDouble(), floor())
    override fun conductanceHUPerKTick(side: Direction?): Double = 0.0625
    override fun canConnect(side: Direction?): Boolean = storage.canConnect(side)
    override fun availableHeatHU(): Double = finitePositive(storage.getHeat().toDouble() - floor())
    override fun remainingHeatCapacityHU(): Double = finitePositive(storage.getMaxHeat().toDouble() - storage.getHeat())

    override fun insertHeatHU(amount: Double, simulate: Boolean): Double = transfer(amount, ::remainingHeatCapacityHU) { storage.addHeat(it, simulate) }
    override fun extractHeatHU(amount: Double, simulate: Boolean): Double = transfer(amount, ::availableHeatHU) { storage.extractHeat(it, simulate) }

    private inline fun transfer(amount: Double, capacity: () -> Double, operation: (Float) -> Float): Double {
        if (!amount.isFinite() || amount <= 0.0 || amount > Float.MAX_VALUE.toDouble()) return 0.0
        val bounded = minOf(amount, capacity())
        val narrowed = bounded.toFloat()
        val offered = if (narrowed.toDouble() > bounded) Math.nextDown(narrowed) else narrowed
        if (offered <= 0f) return 0.0
        val moved = operation(offered)
        return if (moved.isFinite() && moved in 0f..offered) moved.toDouble() else 0.0
    }

    override fun setTemperatureKelvin(temperature: Double) {
        if (!temperature.isFinite() || temperature == temperatureKelvin()) return
        val current = storage.getHeat().toDouble()
        val ceiling = storage.getMaxHeat().toDouble()
        if (!current.isFinite() || !ceiling.isFinite()) return
        val floor = floor()
        val upper = maxOf(floor, ceiling, current)
        val units = mapping()
        val bounded = temperature.coerceIn(units.kelvin(floor, floor).coerceAtLeast(0.0), units.kelvin(upper, floor).coerceAtLeast(0.0))
        storage.setHeat(units.heat(bounded, floor).coerceIn(floor, upper).toFloat())
    }

    private fun finitePositive(amount: Double): Double = amount.takeIf { it.isFinite() && it > 0 } ?: 0.0

}
