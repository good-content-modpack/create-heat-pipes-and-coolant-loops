package com.goodcontent.heatpipes.compat.latent

import com.goodcontent.heatpipes.api.FairHeatOffers
import com.goodcontent.heatpipes.api.IHeatStorage

object RadiogenicHeatDistribution {
    /** Fairly offers one finite emission to each target and returns heat that could not be accepted. */
    fun distribute(emission: Float, targets: List<IHeatStorage>): Float =
        FairHeatOffers.distribute(emission.toDouble(), targets.size, abortOnInvalid = true,
            quote = { index, amount -> targets[index].addHeat(floatOffer(amount), true).toDouble() },
            commit = { index, amount -> targets[index].addHeat(floatOffer(amount), false).toDouble() },
        ).toFloat()

    private fun floatOffer(amount: Double): Float {
        val rounded = amount.toFloat()
        return if (rounded.toDouble() > amount) Math.nextDown(rounded) else rounded
    }
}
