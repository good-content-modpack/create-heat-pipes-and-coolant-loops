package com.goodcontent.heatpipes.content.energy

import com.goodcontent.heatpipes.api.impossible.ImpossibleUnbindingResult
import kotlin.math.floor
import kotlin.math.min

data class UnbindingPlan(
    val units: Long,
    val containmentFe: Int,
    val ae: Double,
    val heat: Float,
)

object EnergyLadderMath {
    internal data class ExactUnbinding(val request: Long, val quote: ImpossibleUnbindingResult)

    /** Every candidate is quoted at the exact request used for a later commit. */
    internal fun exactUnbinding(
        storedFe: Int,
        fePerUnit: Int,
        unitsPerTick: Long,
        preview: (Long) -> ImpossibleUnbindingResult,
        gridDemand: (Double) -> Double,
    ): ExactUnbinding? {
        if (storedFe <= 0 || fePerUnit <= 0 || unitsPerTick <= 0) return null
        var request = min(unitsPerTick, storedFe.toLong() / fePerUnit)
        while (request > 0) {
            val quote = preview(request)
            if (quote.units() <= 0 || quote.units() > request || quote.ae() <= 0) return null
            val demand = gridDemand(quote.ae())
            if (!demand.isFinite() || demand <= 0) return null
            if (demand >= quote.ae()) return ExactUnbinding(request, quote)
            request = quote.units() / 2 // Strictly less work even for a non-linear provider.
        }
        return null
    }

    internal fun committedFe(units: Long, authorized: Long, fePerUnit: Int): Int {
        if (fePerUnit <= 0) return 0
        val payable = minOf(units, authorized, Int.MAX_VALUE.toLong() / fePerUnit).coerceAtLeast(0)
        return (payable * fePerUnit).toInt()
    }

    internal fun retainedAfterInjection(offered: Double, overflow: Double): Double? =
        overflow.takeIf { it.isFinite() && it >= 0 && it <= offered }

    fun planUnbinding(
        availableUnits: Long,
        previewAe: Double,
        previewHeat: Float,
        storedFe: Int,
        fePerUnit: Int,
        gridDemandAe: Double,
        unitsPerTick: Long,
    ): UnbindingPlan {
        if (availableUnits <= 0 || previewAe <= 0 || !previewAe.isFinite() || previewHeat < 0 ||
            !previewHeat.isFinite() || storedFe < 0 || fePerUnit <= 0 || gridDemandAe <= 0 ||
            !gridDemandAe.isFinite() || unitsPerTick <= 0
        ) {
            return UnbindingPlan(0, 0, 0.0, 0.0f)
        }

        val aePerUnit = previewAe / availableUnits
        val heatPerUnit = previewHeat / availableUnits
        // Positive finite previews divided by a positive unit count cannot become
        // negative or infinite; only AE underflow can make this plan unusable.
        if (aePerUnit <= 0) {
            return UnbindingPlan(0, 0, 0.0, 0.0f)
        }

        val byFe = storedFe.toLong() / fePerUnit.toLong()
        val byDemand = floor(gridDemandAe / aePerUnit).toLong().coerceAtLeast(0)
        val units = min(min(availableUnits, unitsPerTick), min(byFe, byDemand))
        if (units <= 0) return UnbindingPlan(0, 0, 0.0, 0.0f)

        return UnbindingPlan(
            units = units,
            containmentFe = Math.multiplyExact(units, fePerUnit.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            ae = aePerUnit * units,
            heat = (heatPerUnit * units).toFloat(),
        )
    }
}
