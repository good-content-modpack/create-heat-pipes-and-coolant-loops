package com.goodcontent.heatpipes.content.heat

import com.goodcontent.heatpipes.AmbientHeatSampling
import com.goodcontent.heatpipes.ColdSweatBridgeGameTestAssertions
import com.goodcontent.heatpipes.HeatSyncConfig
import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.HeatSyncPipeThermalController
import com.goodcontent.heatpipes.HeatSyncThermalTags
import com.goodcontent.heatpipes.PipeThermalSourceResolver
import com.goodcontent.heatpipes.api.HeatBlockEntity
import com.goodcontent.heatpipes.api.HeatCapabilities
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.block.Blocks
import net.minecraftforge.fml.ModList
import net.minecraftforge.gametest.GameTestHolder
import net.minecraftforge.gametest.PrefixGameTestTemplate

@GameTestHolder(HeatSyncMod.MOD_ID)
@PrefixGameTestTemplate(false)
class HeatPipeGameTests {
    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun directBlockInsertionEnrollsPipeBeforeReload(helper: GameTestHelper) {
        val relative = BlockPos(1, 1, 1)
        val absolute = helper.absolutePos(relative)
        helper.level.setBlockAndUpdate(absolute, HeatSyncRegistries.HEAT_PIPE.get().defaultBlockState())
        val pipe = helper.level.getBlockEntity(absolute) as? HeatPipeBlockEntity

        helper.succeedIf {
            helper.assertTrue(pipe != null, "Direct insertion did not create a pipe block entity")
            helper.assertTrue(
                HeatSyncPipeThermalController.isEnrolled(helper.level, absolute),
                "Direct insertion must join thermal scheduling without a reload or placement event"
            )
        }
    }

    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun capabilityHonorsConfiguredBoundsAndSimulation(helper: GameTestHelper) {
        val pipe = placePipe(helper, BlockPos(1, 1, 1))
        val storage = pipe.getCapability(HeatCapabilities.HEAT).resolve()
            .orElseThrow { IllegalStateException("Heat pipe capability was unavailable") }

        storage.setHeat(Float.MAX_VALUE)
        val floor = HeatSyncConfig.pipeRange().floor
        val ceiling = pipe.maxHeat()
        val expectedDebit = ceiling - floor
        val neutral = HeatSyncConfig.absoluteZeroOffset().toFloat().coerceIn(floor, ceiling)
        val simulated = storage.extractHeat(Float.MAX_VALUE, true)
        val extracted = storage.extractHeat(Float.MAX_VALUE, false)
        val minimumAfterExtraction = pipe.getHeat()
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            storage.setHeat(invalid)
            helper.assertTrue(pipe.getHeat() == minimumAfterExtraction, "Invalid input must not refill a drained pipe")
        }
        storage.setHeat(HeatSyncConfig.absoluteZeroOffset().toFloat())
        storage.setHeat(Float.NaN)
        val afterInvalid = pipe.getHeat()
        pipe.load(CompoundTag().also { it.putString("Heat", "not a number") })
        val afterWrongType = pipe.getHeat()

        helper.succeedIf {
            val debitTolerance = Math.ulp(expectedDebit)
            helper.assertTrue(kotlin.math.abs(simulated - expectedDebit) <= debitTolerance, "Simulated extraction returned the wrong amount")
            helper.assertTrue(extracted == simulated, "Executed extraction did not match simulation")
            helper.assertTrue(minimumAfterExtraction >= floor && kotlin.math.abs(minimumAfterExtraction - floor) <= Math.ulp(floor),
                "Extraction failed to reach the configured minimum")
            helper.assertTrue(afterInvalid == neutral, "Invalid input changed clamped neutral heat")
            helper.assertTrue(afterWrongType == neutral, "Wrong-type saved heat did not restore clamped neutral heat")
        }
    }

    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun loadAndUpdateTagClampPersistedHeat(helper: GameTestHelper) {
        val pipe = placePipe(helper, BlockPos(1, 1, 1))
        pipe.load(CompoundTag().also { it.putFloat("Heat", Float.MAX_VALUE) })

        helper.succeedIf {
            helper.assertTrue(pipe.getHeat() == HeatSyncConfig.pipeMaxHeat().toFloat(), "Loaded heat was not clamped")
            helper.assertTrue(pipe.updateTag.getFloat("Heat") == pipe.getHeat(), "Update tag did not contain the authoritative heat")
        }
    }

    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun adjacentThermalStorageTransfersConservatively(helper: GameTestHelper) {
        val sourcePos = BlockPos(1, 1, 1)
        val pipePos = BlockPos(2, 1, 1)
        helper.setBlock(sourcePos, HeatSyncRegistries.CREATIVE_HEAT_SOURCE.get())
        val source = requireNotNull(helper.getBlockEntity(sourcePos) as? ConstantTemperatureBlockEntity)
        val pipe = placePipe(helper, pipePos)
        pipe.setHeat(100f)
        val pipeBefore = pipe.getHeat()
        val sourceBefore = source.getHeat()
        helper.assertTrue(sourceBefore == 10_000f, "Un-ticked creative source did not start at its registered setpoint")
        val expected = minOf(80f, ((sourceBefore - pipeBefore) / 2).coerceAtLeast(0f), pipe.maxHeat() - pipeBefore)
        listOf<HeatBlockEntity>(source, pipe).forEach(HeatBlockEntity::transferAround)

        helper.succeedIf {
            helper.assertTrue(kotlin.math.abs(source.getHeat() - (sourceBefore - expected)) <= Math.ulp(sourceBefore), "Source debit disagreed with available pipe room")
            helper.assertTrue(kotlin.math.abs(pipe.getHeat() - (pipeBefore + expected)) <= Math.ulp(sourceBefore), "Pipe credit disagreed with available room")
        }
    }

    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun snowIsAConfiguredPipeColdSource(helper: GameTestHelper) {
        val pipePos = BlockPos(1, 1, 1)
        placePipe(helper, pipePos)
        helper.setBlock(pipePos.east(), Blocks.SNOW_BLOCK)

        helper.succeedIf {
            helper.assertTrue(
                PipeThermalSourceResolver.resolveAdjacentAverageTargetHeat(helper.level, helper.absolutePos(pipePos)) ==
                    HeatSyncConfig.taggedColdSourceDefaultHeat(),
                "Snow block was not resolved through ${HeatSyncThermalTags.PIPE_COLD_SOURCES.location()}",
            )
        }
    }

    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun coldSweatBridgeMatchesRuntimeProfile(helper: GameTestHelper) {
        val pipePos = BlockPos(1, 1, 1)
        val pipe = placePipe(helper, pipePos)
        if (!ModList.get().isLoaded(HeatSyncMod.COLD_SWEAT_MOD_ID)) {
            helper.succeedIf {
                helper.assertTrue(
                    AmbientHeatSampling.samplePipeHeat(helper.level, helper.absolutePos(pipePos)) ==
                        HeatSyncConfig.absoluteZeroOffset(),
                    "Cold Sweat-absent runtime did not use neutral ambient heat",
                )
            }
            return
        }

        ColdSweatBridgeGameTestAssertions.assertPipeRadiation(helper, pipePos, pipe)
    }

    private fun placePipe(helper: GameTestHelper, pos: BlockPos): HeatPipeBlockEntity {
        helper.setBlock(pos, HeatSyncRegistries.HEAT_PIPE.get())
        return requireNotNull(helper.getBlockEntity(pos) as? HeatPipeBlockEntity)
    }
}
