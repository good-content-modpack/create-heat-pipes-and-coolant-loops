package com.goodcontent.heatpipes.compat.powergrid

object PowerGridHeatMappingMath {
    fun heatRange(minHeat: Double, maxHeat: Double): ClosedFloatingPointRange<Float> {
        fun bound(value: Double) = if (value.isNaN()) 0f else value.coerceIn(0.0, Float.MAX_VALUE.toDouble()).toFloat()
        val floor = bound(minHeat)
        return floor..maxOf(floor, bound(maxHeat))
    }

    fun temperatureToHeat(
        temperatureC: Float,
        ambientTemperatureC: Double,
        ambientHeat: Double,
        heatPerDegreeC: Double,
        minHeat: Double,
        maxHeat: Double
    ): Float = temperatureToHeat(temperatureC, ambientTemperatureC, ambientHeat, heatPerDegreeC, heatRange(minHeat, maxHeat))

    internal fun temperatureToHeat(
        temperatureC: Float,
        ambientTemperatureC: Double,
        ambientHeat: Double,
        heatPerDegreeC: Double,
        range: ClosedFloatingPointRange<Float>,
    ): Float {
        val mapped = ambientHeat + ((temperatureC - ambientTemperatureC) * heatPerDegreeC)
        return (if (mapped.isNaN()) ambientHeat else mapped).toFloat().let {
            if (it.isNaN()) range.start else it.coerceIn(range)
        }
    }

    // The exposed heat is clamped, but the device can hold a temperature outside that
    // window. Only absolute assignments should reconstruct temperature from getHeat().
    fun applyHeatDelta(temperatureC: Float, delta: Float, heatPerDegreeC: Double): Float =
        (temperatureC + delta / heatPerDegreeC).toFloat()

    fun heatToTemperature(
        heat: Float,
        ambientTemperatureC: Double,
        ambientHeat: Double,
        heatPerDegreeC: Double
    ): Float = (ambientTemperatureC + ((heat - ambientHeat) / heatPerDegreeC)).toFloat()
}
