package com.goodcontent.heatpipes.content.coolant

import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceLocation

/** The chunk/update-packet projection never includes operator, episode, or persistence data. */
internal object CoolantClientState {
    const val HEAT_KEY = "Heat"
    const val TANK_KEY = "Tank"
    private const val MODE_KEY = "CoolantMode"

    enum class Mode(val wireName: String, val tooltip: String?) {
        NONE("none", null),
        HEATING("heating", "tooltip.heat_pipes.mode.heating"),
        COOLING("cooling", "tooltip.heat_pipes.mode.cooling"),
    }

    fun mode(id: ResourceLocation?, definitions: Map<ResourceLocation, LiquidCoolantDefinition>): Mode {
        if (id == null) return Mode.NONE
        val definition = definitions[id] ?: return Mode.NONE
        return if (definition.matchesCold(id)) Mode.HEATING else Mode.COOLING
    }

    fun encode(heat: Float, tank: CompoundTag, mode: Mode, writeSurface: (CompoundTag) -> Unit): CompoundTag =
        CompoundTag().also { tag ->
            tag.putFloat(HEAT_KEY, heat)
            tag.put(TANK_KEY, tank)
            tag.putString(MODE_KEY, mode.wireName)
            writeSurface(tag)
        }

    fun readHeat(tag: CompoundTag): Float = tag.getFloat(HEAT_KEY).takeIf(Float::isFinite)?.coerceAtLeast(0f) ?: 0f
    fun readMode(tag: CompoundTag): Mode = Mode.entries.firstOrNull { it.wireName == tag.getString(MODE_KEY) } ?: Mode.NONE
}

internal class CoolantViewPublication {
    private var lastDefinitions: Map<ResourceLocation, LiquidCoolantDefinition>? = null
    private var lastMode = CoolantClientState.Mode.NONE
    private var tankDirty = true
    private var visibleDirty = false

    fun visibleChanged() { visibleDirty = true }
    fun tankChanged() { tankDirty = true; visibleChanged() }

    /** Recheck mode once for a new tank or definitions generation; coalesce all dirty writes. */
    fun consume(definitions: Map<ResourceLocation, LiquidCoolantDefinition>, mode: () -> CoolantClientState.Mode): Boolean {
        var publish = visibleDirty
        if (tankDirty || definitions !== lastDefinitions) {
            val nextMode = mode()
            publish = publish || nextMode != lastMode
            lastMode = nextMode
            lastDefinitions = definitions
        }
        tankDirty = false
        visibleDirty = false
        return publish
    }
}
