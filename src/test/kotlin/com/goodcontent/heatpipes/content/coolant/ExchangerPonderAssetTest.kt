package com.goodcontent.heatpipes.content.coolant

import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ExchangerPonderAssetTest {
    @Test fun `storyboard source provides its own five by five base`() {
        val resource = assertNotNull(javaClass.getResourceAsStream("/assets/heat_pipes/ponder/heating.nbt"))
        val nbt = resource.use(NbtIo::readCompressed)
        val size = nbt.getList("size", Tag.TAG_INT.toInt())
        assertEquals(listOf(5, 3, 5), List(size.size) { size.getInt(it) })
        val positions = nbt.getList("blocks", Tag.TAG_COMPOUND.toInt()).map { element ->
            val pos = (element as net.minecraft.nbt.CompoundTag).getList("pos", Tag.TAG_INT.toInt())
            Triple(pos.getInt(0), pos.getInt(1), pos.getInt(2))
        }.toSet()
        assertEquals((0..4).flatMap { x -> (0..4).map { z -> Triple(x, 0, z) } }.toSet(), positions)
    }
}
