package com.goodcontent.heatpipes.command

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.content.coolant.CoolantExchangerBlockEntity
import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.material.Fluids
import net.minecraftforge.common.capabilities.ForgeCapabilities
import net.minecraftforge.fluids.FluidStack
import net.minecraftforge.fluids.FluidType
import net.minecraftforge.fluids.capability.IFluidHandler
import net.minecraftforge.registries.ForgeRegistries

object HeatSyncCommands {
    private val HOT_WATER_ID = ResourceLocation.fromNamespaceAndPath(HeatSyncMod.MOD_ID, "hot_water")
    private const val DEMO_NAME = HeatSyncMod.MOD_ID
    private const val RETURN_DEPTH = 4

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("demo")
                .requires { it.hasPermission(2) }
                .then(
                    Commands.literal(DEMO_NAME)
                        .executes { placeTestRig(it.source) },
                ),
        )
    }

    private fun placeTestRig(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val level = source.level
        if (level !== player.serverLevel()) {
            source.sendFailure(Component.literal("Run this demo in your own dimension."))
            return 0
        }
        val facing = horizontalFacing(player)
        val right = facing.clockWise
        val origin = player.blockPosition().relative(facing, 4)

        val heatPipe = requireBlock("heat_pipes:heat_pipe")
        val fluidTank = requireBlock("create:fluid_tank")
        val fluidPipe = requireBlock("create:fluid_pipe")
        val mechanicalPump = requireBlock("create:mechanical_pump")
        val cogwheel = requireBlock("create:cogwheel")
        val creativeMotor = requireBlock("create:creative_motor")

        val coldTankPos = origin
        val coldTopPipePos = coldTankPos.relative(right)
        val coldTopPumpPos = coldTankPos.relative(right, 2)
        val topMidPipePos = coldTankPos.relative(right, 3)
        val hotExchangerPos = coldTankPos.relative(right, 4)
        val topHotPipePos = coldTankPos.relative(right, 5)
        val hotTopPumpPos = coldTankPos.relative(right, 6)
        val hotTopPipePos = coldTankPos.relative(right, 7)
        val hotTankPos = coldTankPos.relative(right, 8)

        val bottomLeftPos = coldTankPos.relative(facing, RETURN_DEPTH)
        val coldBottomPipePos = bottomLeftPos.relative(right)
        val coldBottomPumpPos = bottomLeftPos.relative(right, 2)
        val bottomMidPipePos = bottomLeftPos.relative(right, 3)
        val coldExchangerPos = bottomLeftPos.relative(right, 4)
        val bottomHotPipePos = bottomLeftPos.relative(right, 5)
        val hotBottomPumpPos = bottomLeftPos.relative(right, 6)
        val hotBottomPipePos = bottomLeftPos.relative(right, 7)

        val leftVertical = returnSidePipes(coldTankPos, facing)
        val rightVertical = returnSidePipes(hotTankPos, facing)

        val topCogSide = facing.opposite
        val bottomCogSide = facing

        val coldTopCogPos = coldTopPumpPos.relative(topCogSide)
        val coldTopMotorPos = coldTopCogPos.relative(right.opposite)
        val hotTopCogPos = hotTopPumpPos.relative(topCogSide)
        val hotTopMotorPos = hotTopCogPos.relative(right)
        val coldBottomCogPos = coldBottomPumpPos.relative(bottomCogSide)
        val coldBottomMotorPos = coldBottomCogPos.relative(right.opposite)
        val hotBottomCogPos = hotBottomPumpPos.relative(bottomCogSide)
        val hotBottomMotorPos = hotBottomCogPos.relative(right)

        val hotHeatPipePos = hotExchangerPos.relative(topCogSide)
        val hotSourcePos = hotExchangerPos.relative(topCogSide, 2)
        val coldHeatPipePos = coldExchangerPos.relative(bottomCogSide)
        val coldSourcePos = coldExchangerPos.relative(bottomCogSide, 2)

        val pipe = fluidPipe.defaultBlockState()
        val exchanger = HeatSyncRegistries.COOLANT_EXCHANGER.get().defaultBlockState()
        val pump = mechanicalPump.defaultBlockState()
        val motor = creativeMotor.defaultBlockState()
        val cog = cogwheel.defaultBlockState().setValue(BlockStateProperties.AXIS, right.axis)
        val blocks = linkedMapOf(
            coldTankPos to fluidTank.defaultBlockState(), hotTankPos to fluidTank.defaultBlockState(),
            coldTopPipePos to pipe, coldTopPumpPos to pump.withFacing(right), topMidPipePos to pipe,
            hotExchangerPos to exchanger, topHotPipePos to pipe, hotTopPumpPos to pump.withFacing(right), hotTopPipePos to pipe,
            coldBottomPipePos to pipe, coldBottomPumpPos to pump.withFacing(right.opposite), bottomMidPipePos to pipe,
            coldExchangerPos to exchanger, bottomHotPipePos to pipe,
            hotBottomPumpPos to pump.withFacing(right.opposite), hotBottomPipePos to pipe,
        )
        (leftVertical + rightVertical).forEach { blocks[it] = pipe }
        blocks.putAll(linkedMapOf(
            coldTopCogPos to cog, coldTopMotorPos to motor.withFacing(right),
            hotTopCogPos to cog, hotTopMotorPos to motor.withFacing(right.opposite),
            coldBottomCogPos to cog, coldBottomMotorPos to motor.withFacing(right),
            hotBottomCogPos to cog, hotBottomMotorPos to motor.withFacing(right.opposite),
            hotHeatPipePos to heatPipe.defaultBlockState(), hotSourcePos to HeatSyncRegistries.CREATIVE_HEAT_SOURCE.get().defaultBlockState(),
            coldHeatPipePos to heatPipe.defaultBlockState(), coldSourcePos to HeatSyncRegistries.CREATIVE_COLD_SOURCE.get().defaultBlockState(),
        ))

        val hotWater = HeatSyncRegistries.hotFluid(HOT_WATER_ID)
        val supplies = List(2) { net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WATER_BUCKET) } +
            List(2) { net.minecraft.world.item.ItemStack(HeatSyncRegistries.hotBucket(HOT_WATER_ID)) } + listOf(
                net.minecraft.world.item.ItemStack(fluidPipe, 16), net.minecraft.world.item.ItemStack(cogwheel, 4),
            )
        val failure = placeInEmptyFootprint(level, blocks) {
            seedFluidHandler(level, hotExchangerPos, FluidStack(Fluids.WATER, FluidType.BUCKET_VOLUME), player.uuid)
            seedFluidHandler(level, coldExchangerPos, FluidStack(hotWater, FluidType.BUCKET_VOLUME), player.uuid)
            seedFluidHandler(level, coldTankPos, FluidStack(Fluids.WATER, FluidType.BUCKET_VOLUME * 4))
            seedFluidHandler(level, hotTankPos, FluidStack(hotWater, FluidType.BUCKET_VOLUME * 4))
        }
        if (failure != null) {
            source.sendFailure(Component.literal(failure))
            return 0
        }

        supplies.forEach { net.minecraftforge.items.ItemHandlerHelper.giveItemToPlayer(player, it) }

        source.sendSuccess(
            {
                Component.literal(
                    "Placed Liquid Coolant 2D rig at ${origin.x} ${origin.y} ${origin.z}. " +
                        "Two tanks only: top row heats water into the hot tank, bottom row cools hot water back into the cold tank.",
                )
            },
            true,
        )
        return Command.SINGLE_SUCCESS
    }

    internal fun returnSidePipes(tank: BlockPos, facing: Direction): List<BlockPos> =
        (1..RETURN_DEPTH).map { tank.relative(facing, it) }

    private fun seedFluidHandler(level: ServerLevel, pos: BlockPos, stack: FluidStack, operator: java.util.UUID? = null) {
        val blockEntity = level.getBlockEntity(pos)
            ?: error("Block entity missing at $pos")
        if (operator != null) {
            check(blockEntity is CoolantExchangerBlockEntity) { "Demo exchanger missing at $pos" }
            blockEntity.setHeat(0f)
            blockEntity.configuredBy(operator)
        }
        val handler = blockEntity.getCapability(ForgeCapabilities.FLUID_HANDLER)
            .resolve()
            .orElseThrow { IllegalStateException("Fluid handler missing at $pos") }
        val inserted = handler.fill(stack, IFluidHandler.FluidAction.EXECUTE)
        require(inserted == stack.amount) { "Expected to insert ${stack.amount} mB but inserted $inserted at $pos" }
    }

    internal fun placeInEmptyFootprint(level: ServerLevel, plan: Map<BlockPos, BlockState>, seed: () -> Unit): String? {
        for (pos in plan.keys) {
            if (level.isOutsideBuildHeight(pos) || !level.worldBorder.isWithinBounds(pos) || !level.hasChunkAt(pos))
                return "Demo needs loaded positions inside world bounds: ${pos.toShortString()}."
            if (!level.getBlockState(pos).isAir || level.getBlockEntity(pos) != null)
                return "Demo needs empty space: ${pos.toShortString()} is occupied."
        }
        val written = mutableListOf<Triple<BlockPos, BlockState, BlockState>>()
        try {
            for ((pos, state) in plan) {
                check(level.hasChunkAt(pos)) { "Demo chunk is no longer loaded: ${pos.toShortString()}" }
                val before = level.getBlockState(pos)
                check(before.isAir && level.getBlockEntity(pos) == null) { "Demo position changed: ${pos.toShortString()}" }
                written += Triple(pos, before, state)
                check(level.setBlockAndUpdate(pos, state)) { "Write rejected for ${state.block} at ${pos.toShortString()}" }
            }
            // Neighbor updates may have replaced or reoriented an earlier write.
            // Connectivity properties of pipes legitimately change as the rig is built.
            for ((pos, state) in plan) {
                check(level.hasChunkAt(pos) && demoComponentMatches(state, level.getBlockState(pos))) {
                    "Component ${state.block} did not remain in its planned position/orientation at ${pos.toShortString()}"
                }
                check(!state.hasBlockEntity() || level.getBlockEntity(pos) != null) {
                    "Component ${state.block} is missing its block entity at ${pos.toShortString()}"
                }
            }
            seed()
            return null
        } catch (failure: RuntimeException) {
            var rollbackIncomplete = false
            for ((pos, before, installed) in written.asReversed()) {
                try {
                    if (!level.hasChunkAt(pos)) { rollbackIncomplete = true; continue }
                    val current = level.getBlockState(pos)
                    if (current == before) continue
                    if (!current.`is`(installed.block) || !level.setBlock(pos, before, Block.UPDATE_ALL or Block.UPDATE_SUPPRESS_DROPS))
                        rollbackIncomplete = true
                } catch (cleanup: RuntimeException) {
                    if (failure !== cleanup) failure.addSuppressed(cleanup)
                    rollbackIncomplete = true
                }
            }
            val detail = if (rollbackIncomplete) " Some demo positions could not be rolled back." else " Demo changes were rolled back."
            return "Could not place demo: ${failure.message}.$detail"
        }
    }

    internal fun demoComponentMatches(planned: BlockState, installed: BlockState): Boolean =
        installed.`is`(planned.block) &&
            (!planned.hasProperty(BlockStateProperties.FACING) ||
                installed.getValue(BlockStateProperties.FACING) == planned.getValue(BlockStateProperties.FACING)) &&
            (!planned.hasProperty(BlockStateProperties.AXIS) ||
                installed.getValue(BlockStateProperties.AXIS) == planned.getValue(BlockStateProperties.AXIS))

    private fun BlockState.withFacing(facing: Direction) = setValue(BlockStateProperties.FACING, facing)

    private fun requireBlock(id: String): Block {
        val key = ResourceLocation.parse(id)
        require(ForgeRegistries.BLOCKS.containsKey(key)) { "Required block not found: $id" }
        return ForgeRegistries.BLOCKS.getValue(key)?.takeUnless { it === Blocks.AIR }
            ?: error("Required block not found: $id")
    }

    private fun horizontalFacing(player: ServerPlayer): Direction {
        val facing = player.direction
        return if (facing.axis.isHorizontal) facing else Direction.NORTH
    }
}
