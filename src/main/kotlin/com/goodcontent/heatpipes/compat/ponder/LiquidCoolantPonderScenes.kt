package com.goodcontent.heatpipes.compat.ponder

import com.goodcontent.heatpipes.HeatSyncMod
import com.goodcontent.heatpipes.HeatSyncRegistries
import com.goodcontent.heatpipes.content.coolant.CoolantExchangerBlock
import com.goodcontent.heatpipes.content.coolant.CoolantExchangerBlockEntity
import com.simibubi.create.AllBlocks
import com.simibubi.create.foundation.ponder.CreateSceneBuilder
import net.createmod.ponder.api.PonderPalette
import net.createmod.ponder.api.scene.SceneBuilder
import net.createmod.ponder.api.scene.SceneBuildingUtil
import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceLocation

object HeatSyncPonderScenes {
    private val HOT_WATER_ID = ResourceLocation.fromNamespaceAndPath(HeatSyncMod.MOD_ID, "hot_water")

    fun coolantExchanger(builder: SceneBuilder, util: SceneBuildingUtil) {
        val scene = CreateSceneBuilder(builder)
        val exchangerPos = util.grid().at(2, 1, 2)
        val heatPipePos = util.grid().at(2, 1, 1)
        val coldPipePos = util.grid().at(3, 1, 2)
        val fluidPipePos = util.grid().at(2, 1, 3)
        val heatPipe = util.select().position(heatPipePos)
        val exchanger = util.select().position(exchangerPos)
        val coldPipe = util.select().position(coldPipePos)
        val fullSetup = util.select().fromTo(2, 1, 1, 3, 2, 3)

        scene.title("coolant_exchanger", "Heating and cooling fluids")
        scene.configureBasePlate(0, 0, 5)
        scene.showBasePlate()
        scene.idle(5)

        scene.world().showSection(util.select().layer(0), Direction.UP)
        scene.idle(10)
        val thermalPipe = HeatSyncRegistries.HEAT_PIPE.get().defaultBlockState()
        scene.world().setBlock(heatPipePos, thermalPipe, false)
        scene.world().setBlock(coldPipePos, thermalPipe, false)
        val core = HeatSyncRegistries.COOLANT_EXCHANGER.get().defaultBlockState()
            .setValue(CoolantExchangerBlock.NORTH, CoolantExchangerBlock.InterfaceType.HEAT)
            .setValue(CoolantExchangerBlock.EAST, CoolantExchangerBlock.InterfaceType.HEAT)
            .setValue(CoolantExchangerBlock.SOUTH, CoolantExchangerBlock.InterfaceType.FLUID)
        scene.world().setBlock(exchangerPos, core, false)
        scene.world().setBlock(fluidPipePos, AllBlocks.FLUID_PIPE.get().getAxisState(Direction.Axis.Z), false)
        scene.world().showSection(fullSetup, Direction.DOWN)
        scene.idle(10)
        scene.overlay().showText(80)
            .text("Connect a Coolant Exchanger to heat pipes and fill its tank with a supported coolant.")
            .colored(PonderPalette.WHITE)
            .pointAt(util.vector().topOf(exchangerPos))
            .placeNearTarget()
        scene.idle(90)

        scene.overlay().showOutline(PonderPalette.RED, "heat_input", heatPipe, 60)
        scene.overlay().showText(60)
            .text("Heat from connected pipes converts cold coolant into hot coolant.")
            .colored(PonderPalette.RED)
            .pointAt(util.vector().blockSurface(util.grid().at(2, 1, 1), Direction.NORTH))
            .placeNearTarget()
        scene.world().modifyBlockEntity(exchangerPos, CoolantExchangerBlockEntity::class.java) {
            it.setHeat(700.0f)
        }
        scene.world().modifyBlockEntityNBT(exchanger, CoolantExchangerBlockEntity::class.java, { tag ->
            fillTank(tag, "minecraft:water")
        }, false)
        scene.idle(10)
        scene.world().modifyBlockEntityNBT(exchanger, CoolantExchangerBlockEntity::class.java, { tag ->
            fillTank(tag, "$HOT_WATER_ID")
        }, false)
        scene.world().modifyBlockEntity(exchangerPos, CoolantExchangerBlockEntity::class.java) { it.setHeat(300.0f) }
        scene.idle(70)

        scene.addKeyframe()
        scene.overlay().showOutline(PonderPalette.BLUE, "cooling_loop", coldPipe, 60)
        scene.overlay().showText(70)
            .text("Hot coolant becomes cold again when the exchanger has room in its own heat buffer. Pipes can carry that heat away.")
            .colored(PonderPalette.BLUE)
            .pointAt(util.vector().blockSurface(coldPipePos, Direction.WEST))
            .placeNearTarget()
        scene.world().modifyBlockEntity(exchangerPos, CoolantExchangerBlockEntity::class.java) {
            it.setHeat(100.0f)
        }
        scene.idle(10)
        scene.world().modifyBlockEntityNBT(exchanger, CoolantExchangerBlockEntity::class.java, { tag ->
            fillTank(tag, "minecraft:water")
        }, false)
        scene.world().modifyBlockEntity(exchangerPos, CoolantExchangerBlockEntity::class.java) { it.setHeat(420.0f) }
        scene.idle(80)

        scene.world().modifyBlockEntityNBT(exchanger, CoolantExchangerBlockEntity::class.java, { it.remove("Tank") }, false)
        scene.overlay().showOutline(PonderPalette.BLUE, "fluid_feed", util.select().position(fluidPipePos), 70)
        scene.overlay().showText(70)
            .text("Feed water through a fluid pipe into the empty exchanger. Use fluid pipes to drain the output too.")
            .pointAt(util.vector().topOf(fluidPipePos))
            .placeNearTarget()
        scene.idle(25)
        scene.world().modifyBlockEntityNBT(exchanger, CoolantExchangerBlockEntity::class.java, { fillTank(it, "minecraft:water") }, false)
        scene.idle(55)

        scene.overlay().showOutline(PonderPalette.GREEN, "full_setup", fullSetup, 80)
        scene.overlay().showText(80)
            .text("Keep the exchanger connected to heat pipes and provide fluid access. Different coolants transfer different amounts of heat.")
            .colored(PonderPalette.GREEN)
            .pointAt(util.vector().centerOf(exchangerPos))
            .placeNearTarget()
        scene.idle(90)
    }

    private fun fillTank(tag: CompoundTag, fluidId: String) {
        val tankTag = CompoundTag()
        tankTag.putString("FluidName", fluidId)
        tankTag.putInt("Amount", 1000)
        tag.put("Tank", tankTag)
    }
}
