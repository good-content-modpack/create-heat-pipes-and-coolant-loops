package com.goodcontent.heatpipes.api

/** Keeps owner-owned heat finite without erasing legitimate excess before safety runs. */
internal object HeatStateMath {
    private val maxConfiguredHeat = Float.MAX_VALUE.toDouble() / 2

    fun configuredMaximum(configured: Double, fallback: Float): Float =
        if (configured.isFinite() && configured > 0.0) configured.coerceAtMost(maxConfiguredHeat).toFloat() else fallback

    fun restore(raw: Float, fallback: Float, maximum: Float, minimum: Float = 0f): Float =
        (if (raw.isFinite()) raw else fallback).coerceIn(minimum, maximum)

    data class Debit(val remaining: Float, val moved: Float)

    /** Round toward less movement, never credit an amount that the source cannot debit. */
    fun debit(current: Float, amount: Float, floor: Float): Debit? {
        if (!current.isFinite() || !amount.isFinite() || !floor.isFinite() || amount <= 0f || current <= floor) return null
        val target = (current.toDouble() - amount).coerceAtLeast(floor.toDouble())
        var remaining = target.toFloat()
        if (remaining.toDouble() < target) remaining = Math.nextUp(remaining)
        val moved = current.toDouble() - remaining
        val rounded = moved.toFloat()
        val reported = if (rounded.toDouble() > moved) Math.nextDown(rounded) else rounded
        return if (reported > 0f) Debit(remaining, reported) else null
    }

    fun delta(current: Float, amount: Float, maximum: Float): Float? =
        if (!current.isFinite() || !amount.isFinite()) null
        else (current.toDouble() + amount).coerceIn(0.0, maximum.toDouble()).toFloat()
}
