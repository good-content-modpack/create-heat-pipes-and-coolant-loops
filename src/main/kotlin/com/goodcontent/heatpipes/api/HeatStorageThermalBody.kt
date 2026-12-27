package com.goodcontent.heatpipes.api

import net.minecraft.core.Direction

/** Transitional adapter for pre-Kelvin Better Industrial Heat blocks during the one-release data reset. */
class HeatStorageThermalBody(private val storage: IHeatStorage) : IThermalBody {
    override fun temperatureKelvin(): Double {
        val heat = storage.getHeat()
        return if (heat.isFinite()) (295.15 + (heat - 100.0) / 0.25).coerceIn(0.0, 1495.15) else 295.15
    }
    override fun minTemperatureKelvin(): Double = 0.0
    override fun maxTemperatureKelvin(): Double = 1495.15
    override fun heatCapacityHUPerK(): Double = 0.25
    override fun conductanceHUPerKTick(side: Direction?): Double = 0.0625
    override fun canConnect(side: Direction?): Boolean = storage.canConnect(side)
    override fun insertHeatHU(amount: Double, simulate: Boolean): Double = transfer(amount) { storage.addHeat(it, simulate) }
    override fun extractHeatHU(amount: Double, simulate: Boolean): Double = transfer(amount) { storage.extractHeat(it, simulate) }

    private inline fun transfer(amount: Double, operation: (Float) -> Float): Double {
        if (!amount.isFinite() || amount <= 0.0 || amount > Float.MAX_VALUE.toDouble()) return 0.0
        val narrowed = amount.toFloat()
        val offered = if (narrowed.toDouble() > amount) Math.nextDown(narrowed) else narrowed
        if (offered <= 0f) return 0.0
        val moved = operation(offered)
        return if (moved.isFinite() && moved in 0f..offered) moved.toDouble() else 0.0
    }

    override fun setTemperatureKelvin(temperature: Double) {
        if (!temperature.isFinite()) return
        val bounded = temperature.coerceIn(minTemperatureKelvin(), maxTemperatureKelvin())
        storage.setHeat((100.0 + (bounded - 295.15) * 0.25).toFloat())
    }
}
