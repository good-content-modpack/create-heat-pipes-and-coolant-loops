package com.goodcontent.heatpipes.content.coolant

import java.util.UUID

/** One observed excess-heat episode belongs to the operator at the time it opened. */
internal class CoolantSafetyState {
    data class Episode(val token: String, val owner: UUID)

    var pending: Episode? = null
        private set

    fun restore(token: String?, owner: UUID?) {
        pending = if (!token.isNullOrBlank() && owner != null) Episode(token, owner) else null
    }

    fun begin(heat: Float, limit: Float, owner: UUID?, token: () -> String): Episode? {
        if (!heat.isFinite() || !limit.isFinite() || heat <= limit || owner == null || pending != null) return null
        return Episode(token(), owner).also { pending = it }
    }

    /** A safe observation always retires the episode; only a committed cooling crossing credits the owner. */
    fun resolve(heat: Float, limit: Float, beforeCooling: Float? = null): Episode? {
        if (!heat.isFinite() || !limit.isFinite() || heat > limit) return null
        val completed = pending
        pending = null
        return completed?.takeIf { beforeCooling != null && beforeCooling > limit && beforeCooling > heat }
    }
}
