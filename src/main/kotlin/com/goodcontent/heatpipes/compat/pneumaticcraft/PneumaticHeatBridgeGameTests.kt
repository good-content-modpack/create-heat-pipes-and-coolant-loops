package com.goodcontent.heatpipes.compat.pneumaticcraft

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.api.HeatCapabilities
import com.goodcontent.heatpipes.HeatSyncConfig
import net.minecraftforge.fml.ModList
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.content.heat.HeatPipeBlockEntity
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity
import me.desht.pneumaticcraft.api.PNCCapabilities
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraftforge.gametest.GameTestHolder
import net.minecraftforge.gametest.PrefixGameTestTemplate

@GameTestHolder(HeatSyncMod.MOD_ID)
@PrefixGameTestTemplate(false)
class PneumaticHeatBridgeGameTests {
    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun createTankConstructionDoesNotQueryUninitializedCapabilities(helper: GameTestHelper) {
        val tank = FluidTankBlockEntity(
            BlockEntityType.FURNACE,
            BlockPos.ZERO,
            Blocks.AIR.defaultBlockState(),
        )

        if (ModList.get().isLoaded(PneumaticHeatBridge.MOD_ID)) OptionalPneumaticAssertions.noBridgeOnTank(helper, tank)
        else helper.succeedIf {
            helper.assertTrue(!tank.getCapability(HeatCapabilities.HEAT).isPresent, "Optional-mod-absent Create tank gained native heat storage")
        }
    }

    @GameTest(template = "coolant_exchanger", timeoutTicks = 20)
    fun heatSyncEntityExposesLiveInvalidatingPneumaticInterface(helper: GameTestHelper) {
        val position = BlockPos(1, 1, 1)
        helper.setBlock(position, HeatSyncRegistries.HEAT_PIPE.get())
        val pipe = requireNotNull(helper.getBlockEntity(position) as? HeatPipeBlockEntity)
        pipe.setHeat(100f)
        if (ModList.get().isLoaded(PneumaticHeatBridge.MOD_ID)) OptionalPneumaticAssertions.pipeBridge(helper, pipe)
        else helper.succeedIf {
            val native = pipe.getCapability(HeatCapabilities.HEAT)
            helper.assertTrue(native.isPresent, "Base-profile pipe lost native heat capability")
            pipe.invalidateCaps()
            helper.assertTrue(!native.isPresent, "Base-profile pipe did not invalidate native capability")
        }
    }
}

private object OptionalPneumaticAssertions {
    fun noBridgeOnTank(helper: GameTestHelper, tank: FluidTankBlockEntity) {
        helper.succeedIf {
            helper.assertTrue(!tank.getCapability(PNCCapabilities.HEAT_EXCHANGER_CAPABILITY).isPresent,
                "Create fluid tanks must not receive Better Industrial Heat's Pneumatic capability")
        }
    }

    fun pipeBridge(helper: GameTestHelper, pipe: HeatPipeBlockEntity) {
        val capability = pipe.getCapability(PNCCapabilities.HEAT_EXCHANGER_CAPABILITY)
        val exchanger = capability.resolve()
            .orElseThrow { IllegalStateException("Better Industrial Heat pipe had no Pneumatic heat capability") }
        val before = pipe.getHeat()
        val expected = minOf(before + 5f, pipe.maxHeat())
        exchanger.addHeat(5.0)

        helper.succeedIf {
            helper.assertTrue(pipe.getHeat() == expected, "Pneumatic heat did not reach Better Industrial Heat storage within configured bounds")
            helper.assertTrue(kotlin.math.abs(exchanger.ambientTemperature - HeatSyncConfig.pneumaticAmbientTemperature().coerceIn(0.0001, Float.MAX_VALUE.toDouble())) < 1e-8,
                "Pneumatic bridge did not expose the configured ambient temperature")
            helper.assertTrue(exchanger.isSideConnected(Direction.NORTH), "Expected connected pipe side")
            pipe.invalidateCaps()
            helper.assertTrue(!capability.isPresent, "Pneumatic capability survived block-entity invalidation")
        }
    }
}
