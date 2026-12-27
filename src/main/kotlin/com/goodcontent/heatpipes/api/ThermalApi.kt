package com.goodcontent.heatpipes.api

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import java.util.Collections
import java.util.IdentityHashMap

object ThermalApi {
    /** Fairly inserts generated HU into adjacent bodies and returns the unaccepted remainder. */
    @JvmStatic
    fun distributeHeat(level: ServerLevel, pos: BlockPos, heatHU: Double): Double {
        if (!heatHU.isFinite() || heatHU <= 0.0) return 0.0
        val targets = mutableListOf<IThermalBody>()
        val seen = Collections.newSetFromMap(IdentityHashMap<IThermalBody, Boolean>())
        for (direction in Direction.values()) {
            val adjacent = pos.relative(direction)
            if (!level.hasChunkAt(adjacent)) continue
            val entity = level.getBlockEntity(adjacent) ?: continue
            entity.getCapability(ThermalCapabilities.BODY, direction.opposite).ifPresent { body ->
                if (body.canConnect(direction.opposite) && seen.add(body)) targets += body
            }
        }
        return distributeInto(heatHU, targets)
    }

    internal fun distributeInto(heatHU: Double, targets: List<IThermalBody>): Double {
        if (!heatHU.isFinite() || heatHU <= 0.0) return 0.0
        var remaining = heatHU
        targets.forEachIndexed { index, target ->
            val offer = remaining / (targets.size - index)
            if (offer <= 0.0) return remaining
            val accepted = target.insertHeatHU(offer, false)
            if (accepted.isFinite() && accepted in 0.0..offer) remaining -= accepted
        }
        return remaining
    }
}
