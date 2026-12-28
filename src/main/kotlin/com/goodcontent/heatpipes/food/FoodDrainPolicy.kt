package com.goodcontent.heatpipes.food

import net.minecraft.nbt.CompoundTag

/** Amplifiers are zero-based; the gameplay scales use the displayed, one-based level. */
internal object FoodDrainPolicy {
    fun hydrationPerSecond(amplifier: Int): Double = (amplifier.coerceAtLeast(0) + 1.0) * 20.0 / 800.0

    fun nutrientFractionPerSecond(amplifier: Int): Double = (amplifier.coerceAtLeast(0) + 1.0) / 100.0

    fun hydrationWithdrawal(pending: Double, amplifier: Int): Pair<Int, Double> {
        val accumulated = pending + hydrationPerSecond(amplifier)
        val whole = kotlin.math.floor(accumulated + 1.0e-9).toInt()
        return whole to (accumulated - whole).coerceAtLeast(0.0)
    }

    private const val HYDRATION_REMAINDER = "heat_pipes:thirst_remainder"
    internal data class HydrationPulse(val thirst: Int, val quenched: Int, val changed: Boolean)

    /** PlayerPersisted stores already accumulated fraction across logins, respawns and dimension moves. */
    fun hydrationPulse(persisted: CompoundTag, thirst: Int, quenched: Int, amplifier: Int): HydrationPulse {
        val prior = persisted.getDouble(HYDRATION_REMAINDER).takeIf { it >= 0.0 && it < 1.0 } ?: 0.0
        val (whole, remainder) = hydrationWithdrawal(prior, amplifier)
        if (remainder == 0.0) persisted.remove(HYDRATION_REMAINDER)
        else persisted.putDouble(HYDRATION_REMAINDER, remainder)
        val next = (thirst - whole).coerceAtLeast(0)
        val nextQuenched = quenched.coerceAtMost(next)
        return HydrationPulse(next, nextQuenched, next != thirst || nextQuenched != quenched)
    }

    fun remainingNutrient(value: Float, amplifier: Int): Float =
        (value - nutrientFractionPerSecond(amplifier).toFloat()).coerceAtLeast(0f)
}
