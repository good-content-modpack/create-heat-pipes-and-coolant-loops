package com.goodcontent.heatpipes.food

/** Pure active-time ageing rules shared by normal settles and count-weighted stack transfers. */
internal object FoodAgePolicy {
    /**
     * Advances decay for [elapsedTicks] of active time. One settle can cross at most one
     * stage boundary: the excess elapsed time is dropped, so a pause, an unloaded chunk, or
     * a leaked timestamp can never one-step food from fresh to ruined.
     */
    fun advanceDecay(decay: Double, elapsedTicks: Long, preservationRate: Double, lifetimeDays: Double?): Double {
        val carried = normalizedDecay(decay)
        if (lifetimeDays == null || !lifetimeDays.isFinite() || lifetimeDays <= 0.0 || elapsedTicks <= 0L) return carried
        val rate = validRate(preservationRate) ?: 1.0
        if (rate == 0.0) return carried
        val added = (elapsedTicks.toDouble() / 24_000.0 * rate) / lifetimeDays
        return (carried + added).coerceIn(0.0, nextStageBoundary(carried))
    }

    // Unknown decay is not proof of freshness, but does not destroy a stack without further ageing.
    fun normalizedDecay(decay: Double): Double = if (decay.isFinite()) decay.coerceIn(0.0, 2.5) else 1.0
    fun validRate(rate: Double): Double? = rate.takeIf { it.isFinite() && it in 0.0..1.0 }

    /** The stage boundary this settle may reach: 1.0 stale, 1.5 spoiled, 2.0 rotten, 2.5 converted. */
    fun nextStageBoundary(decay: Double): Double = when (stage(decay)) {
        FoodThermalService.Stage.FRESH -> 1.0
        FoodThermalService.Stage.STALE -> 1.5
        FoodThermalService.Stage.SPOILED -> 2.0
        FoodThermalService.Stage.ROTTEN, FoodThermalService.Stage.CONVERTED -> 2.5
    }

    fun stage(decay: Double): FoodThermalService.Stage {
        // Keep the epsilon used by the persisted path so exact tick boundaries survive rounding.
        val value = normalizedDecay(decay) + 1.0e-10
        return when {
            value >= 2.5 -> FoodThermalService.Stage.CONVERTED
            value >= 2.0 -> FoodThermalService.Stage.ROTTEN
            value >= 1.5 -> FoodThermalService.Stage.SPOILED
            value >= 1.0 -> FoodThermalService.Stage.STALE
            else -> FoodThermalService.Stage.FRESH
        }
    }

    fun remainsFresh(decay: Double, elapsedTicks: Long, preservationRate: Double, lifetimeDays: Double?): Boolean =
        stage(advanceDecay(decay, elapsedTicks, preservationRate, lifetimeDays)) == FoodThermalService.Stage.FRESH
}
