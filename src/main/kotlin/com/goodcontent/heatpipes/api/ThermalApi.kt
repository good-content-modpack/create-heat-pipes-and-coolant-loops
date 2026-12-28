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
        val targets = adjacentBodies(pos, level::hasChunkAt) { adjacent, side ->
            level.getBlockEntity(adjacent)?.getCapability(ThermalCapabilities.BODY, side)?.resolve()?.orElse(null)
        }
        return distributeInto(heatHU, targets)
    }

    internal fun adjacentBodies(pos: BlockPos, isLoaded: (BlockPos) -> Boolean,
                                bodyAt: (BlockPos, Direction) -> IThermalBody?): List<IThermalBody> {
        val targets = mutableListOf<IThermalBody>()
        val seen = Collections.newSetFromMap(IdentityHashMap<IThermalBody, Boolean>())
        for (direction in Direction.values()) {
            val adjacent = pos.relative(direction)
            if (!isLoaded(adjacent)) continue
            val side = direction.opposite
            val body = bodyAt(adjacent, side) ?: continue
            if (body.canConnect(side) && seen.add(body)) targets += body
        }
        return targets
    }

    internal fun distributeInto(heatHU: Double, targets: List<IThermalBody>): Double =
        FairHeatOffers.distribute(heatHU, targets.size, abortOnInvalid = false,
            quote = { index, amount -> targets[index].insertHeatHU(amount, true) },
            commit = { index, amount -> targets[index].insertHeatHU(amount, false) },
        )
}
