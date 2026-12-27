package com.goodcontent.heatpipes

object PipeThermalStepMath {
    fun step(
        pipeHeat: Double,
        ambientHeat: Double? = null,
        neighborAverage: Double? = null,
        sourceHeat: Double? = null,
        ambientBlendRate: Double,
        networkEqualizationStrength: Double,
        coldSourcePullRate: Double,
        pipeLossPerTick: Double,
        minPipeHeat: Double,
        maxPipeHeat: Double
    ): Double {
        var nextHeat = blend(pipeHeat, neighborAverage, networkEqualizationStrength)
        nextHeat = blend(nextHeat, ambientHeat, ambientBlendRate)
        nextHeat = blend(nextHeat, sourceHeat, coldSourcePullRate)
        if (pipeLossPerTick.isFinite()) nextHeat -= pipeLossPerTick
        return nextHeat.coerceIn(minPipeHeat, maxPipeHeat)
    }

    private fun blend(current: Double, target: Double?, rate: Double): Double {
        if (target == null || !target.isFinite() || !rate.isFinite() || rate == 0.0) return current
        return (current + (target - current) * rate).takeIf(Double::isFinite) ?: current
    }

    /** Apply every changed value that can actually be stored; packet policy is separate. */
    internal fun changedStorageHeat(current: Float, candidate: Double): Float? =
        candidate.toFloat().takeIf { it.isFinite() && it != current }
}
