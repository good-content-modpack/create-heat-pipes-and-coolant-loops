package com.goodcontent.heatpipes

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.event.level.ChunkEvent
import net.minecraftforge.event.level.LevelEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import com.goodcontent.heatpipes.content.heat.HeatPipeBlock
import com.goodcontent.heatpipes.content.heat.HeatPipeBlockEntity
import it.unimi.dsi.fastutil.longs.LongOpenHashSet

object HeatSyncPipeThermalController {
    private const val UPDATE_INTERVAL_TICKS: Long = 20
    private val trackedPipePositionsByLevel = mutableMapOf<ResourceKey<Level>, PipeEnrollment>()

    @SubscribeEvent
    fun onLevelLoad(event: LevelEvent.Load) {
        val level = event.level as? ServerLevel ?: return
        trackedPipePositions(level)
    }

    @SubscribeEvent
    fun onLevelUnload(event: LevelEvent.Unload) {
        val level = event.level as? ServerLevel ?: return
        trackedPipePositionsByLevel.remove(level.dimension())
    }

    @SubscribeEvent
    fun onChunkLoad(event: ChunkEvent.Load) {
        val level = event.level as? ServerLevel ?: return
        val chunk = event.chunk as? LevelChunk ?: return
        indexChunk(level, chunk)
    }

    @SubscribeEvent
    fun onChunkUnload(event: ChunkEvent.Unload) {
        val level = event.level as? ServerLevel ?: return
        trackedPipePositionsByLevel[level.dimension()]?.unload(event.chunk.pos)
    }

    @SubscribeEvent
    fun onBlockPlaced(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel ?: return
        if (!isHeatPipeState(event.placedBlock)) {
            return
        }

        enroll(level, event.pos)
    }

    fun enroll(level: ServerLevel, pos: BlockPos) {
        trackedPipePositions(level).add(pos)
    }

    fun unenroll(level: ServerLevel, pos: BlockPos) {
        trackedPipePositionsByLevel[level.dimension()]?.remove(pos)
    }

    internal fun isEnrolled(level: ServerLevel, pos: BlockPos): Boolean =
        trackedPipePositionsByLevel[level.dimension()]?.contains(pos) == true

    @SubscribeEvent
    fun onLevelTick(event: TickEvent.LevelTickEvent) {
        if (event.phase != TickEvent.Phase.END) {
            return
        }

        val level = event.level as? ServerLevel ?: return
        if ((level.gameTime % UPDATE_INTERVAL_TICKS) != 0L) {
            return
        }

        val tracked = trackedPipePositionsByLevel[level.dimension()] ?: return
        val pipes = mutableListOf<HeatPipeBlockEntity>()
        tracked.retain { pipePos ->
            if (!level.isLoaded(pipePos)) return@retain false
            val pipe = level.getBlockEntity(pipePos) as? HeatPipeBlockEntity ?: return@retain false
            if (pipe.isRemoved) return@retain false
            pipes += pipe
            true
        }
        applyEnvironmentalRound(level, pipes, HeatSyncConfig.ambientBlendRate(),
            HeatSyncConfig.coldSourcePullRate(), HeatSyncConfig.pipeLossPerTick())
    }

    /** Called every 20 ticks in production; rates are explicit for zero-environment native tests. */
    internal fun applyEnvironmentalRound(
        level: ServerLevel, pipes: List<HeatPipeBlockEntity>,
        ambientBlendRate: Double, coldSourcePullRate: Double, pipeLossPerTick: Double,
    ) {
        // Neighbor exchange is settled exclusively by HeatBlockEntity.transferAround every
        // four ticks. This slower round applies only environmental inputs and passive loss.
        val range = HeatSyncConfig.pipeRange()
        val updates = pipes.mapNotNull { pipe ->
            val currentHeat = pipe.getHeat()
            val nextHeat = PipeThermalMath.step(
                pipeHeat = currentHeat.toDouble(),
                ambientHeat = sampleEnabled(ambientBlendRate) { AmbientHeatSampling.samplePipeHeat(level, pipe.blockPos) },
                neighborAverage = null,
                sourceHeat = sampleEnabled(coldSourcePullRate) { resolveSourceHeat(level, pipe.blockPos) },
                ambientBlendRate = ambientBlendRate,
                networkEqualizationStrength = 0.0,
                coldSourcePullRate = coldSourcePullRate,
                pipeLossPerTick = pipeLossPerTick,
                minPipeHeat = range.floor.toDouble(),
                maxPipeHeat = pipe.maxHeat().toDouble()
            )
            PipeThermalStepMath.changedStorageHeat(currentHeat, nextHeat)?.let { pipe to it }
        }
        updates.forEach { (pipe, nextHeat) -> pipe.setHeat(nextHeat) }
    }

    internal inline fun <T> sampleEnabled(rate: Double, read: () -> T): T? =
        if (rate.isFinite() && rate > 0.0) read() else null

    private fun resolveSourceHeat(level: Level, pos: BlockPos): Double? =
        PipeThermalSourceResolver.resolveAdjacentAverageTargetHeat(level, pos)

    private fun trackedPipePositions(level: ServerLevel): PipeEnrollment =
        trackedPipePositionsByLevel.getOrPut(level.dimension(), ::PipeEnrollment)

    private fun indexChunk(level: ServerLevel, chunk: LevelChunk) {
        val tracked = trackedPipePositions(level)
        for ((pos, blockEntity) in chunk.blockEntities) {
            if (blockEntity is HeatPipeBlockEntity && !blockEntity.isRemoved) {
                tracked.add(pos)
            }
        }
    }

    private fun isHeatPipeState(state: BlockState): Boolean = state.block is HeatPipeBlock
}

internal class PipeEnrollment {
    private val chunks = mutableMapOf<Long, LongOpenHashSet>()
    private fun chunkKey(pos: BlockPos) = ChunkPos.asLong(pos.x shr 4, pos.z shr 4)

    fun add(pos: BlockPos) { chunks.getOrPut(chunkKey(pos), ::LongOpenHashSet).add(pos.asLong()) }
    fun contains(pos: BlockPos): Boolean = chunks[chunkKey(pos)]?.contains(pos.asLong()) == true
    fun unload(pos: ChunkPos) { chunks.remove(pos.toLong()) }
    fun remove(pos: BlockPos) {
        val key = chunkKey(pos)
        val positions = chunks[key] ?: return
        if (positions.remove(pos.asLong()) && positions.isEmpty()) chunks.remove(key)
    }

    fun retain(live: (BlockPos) -> Boolean) {
        val buckets = chunks.values.iterator()
        while (buckets.hasNext()) {
            val bucket = buckets.next()
            val positions = bucket.iterator()
            while (positions.hasNext()) if (!live(BlockPos.of(positions.nextLong()))) positions.remove()
            if (bucket.isEmpty()) buckets.remove()
        }
    }
}
