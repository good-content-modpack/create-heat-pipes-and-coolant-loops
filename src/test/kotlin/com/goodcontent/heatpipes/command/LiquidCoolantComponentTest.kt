package com.goodcontent.heatpipes.command

import com.goodcontent.heatpipes.food.TestMinecraftBootstrap
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiquidCoolantComponentTest {
    @Test
    fun `both return corners connect the tanks to their pumps in every facing`() {
        for (facing in Direction.Plane.HORIZONTAL) {
            val right = facing.clockWise
            val cold = BlockPos(20, 60, 27)
            val hot = cold.relative(right, 8)
            for ((tank, towardsPump) in listOf(cold to right, hot to right.opposite)) {
                val side = HeatSyncCommands.returnSidePipes(tank, facing)
                val bottom = tank.relative(facing, 4)
                val positions = listOf(tank) + side + listOf(bottom.relative(towardsPump), bottom.relative(towardsPump, 2))
                assertTrue(positions.zipWithNext().all { (from, to) -> from.distManhattan(to) == 1 })
                assertTrue(positions.toSet().size == positions.size)
            }
        }
    }

    @Test
    fun `component verification detects replacement or an unintended axis or facing`() {
        TestMinecraftBootstrap.bootstrap()
        val motor = Blocks.OBSERVER.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.NORTH)
        val shaft = Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X)
        assertFalse(HeatSyncCommands.demoComponentMatches(motor, Blocks.AIR.defaultBlockState()))
        assertFalse(HeatSyncCommands.demoComponentMatches(motor, motor.setValue(BlockStateProperties.FACING, Direction.SOUTH)))
        assertFalse(HeatSyncCommands.demoComponentMatches(shaft, shaft.setValue(BlockStateProperties.AXIS, Direction.Axis.Z)))
        assertTrue(HeatSyncCommands.demoComponentMatches(motor, motor))
    }

    @Test
    fun `connection state can change as neighboring components arrive`() {
        TestMinecraftBootstrap.bootstrap()
        val isolated = Blocks.GLASS_PANE.defaultBlockState().setValue(BlockStateProperties.NORTH, false)
        val connected = isolated.setValue(BlockStateProperties.NORTH, true)
        assertTrue(HeatSyncCommands.demoComponentMatches(isolated, connected))
    }
}
