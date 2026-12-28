package com.goodcontent.heatpipes.api

/** Reserve capped, equal shares without letting a saturated neighbor strand another neighbor's capacity. */
internal object FairHeatOffers {
    fun distribute(
        emission: Double,
        size: Int,
        abortOnInvalid: Boolean,
        quote: (Int, Double) -> Double,
        commit: (Int, Double) -> Double,
    ): Double {
        if (!emission.isFinite() || emission <= 0) return 0.0
        var remaining = emission
        val active = BooleanArray(size) { true }
        // Only a short/invalid real commit can require another pass; that target is
        // retired for this emission. Each retry therefore has strictly fewer candidates.
        repeat(size) {
            val capacity = DoubleArray(size)
            val peers = ArrayList<Int>(size)
            for (index in active.indices) {
                if (!active[index]) continue
                val room = quote(index, remaining)
                if (!valid(room, remaining)) {
                    if (abortOnInvalid) return remaining
                    active[index] = false
                } else if (room == 0.0) active[index] = false
                else {
                    capacity[index] = room
                    peers.add(index)
                }
            }
            if (peers.isEmpty()) return remaining
            peers.sortBy { capacity[it] }
            var short = false
            // Freeze this pass's allocation independently of actual short commits.
            var unplanned = remaining
            for ((index, target) in peers.withIndex()) {
                val planned = minOf(capacity[target], unplanned / (peers.size - index))
                unplanned -= planned
                val offer = minOf(planned, remaining)
                if (offer <= 0.0) continue
                val accepted = commit(target, offer)
                if (!valid(accepted, offer)) {
                    if (abortOnInvalid) return remaining
                    active[target] = false
                    short = true
                } else {
                    remaining -= accepted
                    if (accepted < offer) {
                        active[target] = false
                        short = true
                    }
                }
            }
            if (!short || remaining <= 0.0) return remaining
        }
        return remaining
    }

    private fun valid(accepted: Double, offer: Double): Boolean = accepted.isFinite() && accepted in 0.0..offer
}
