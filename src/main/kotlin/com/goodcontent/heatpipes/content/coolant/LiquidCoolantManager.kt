package com.goodcontent.heatpipes.content.coolant

import com.goodcontent.heatpipes.HeatSyncMod
import com.google.gson.Gson
import com.google.gson.JsonElement
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener
import net.minecraft.util.profiling.ProfilerFiller
import net.minecraftforge.registries.ForgeRegistries

private val COOLANT_GSON: Gson = Gson()
private const val COOLANT_DIRECTORY = "liquid_coolants"

object LiquidCoolantManager : SimpleJsonResourceReloadListener(COOLANT_GSON, COOLANT_DIRECTORY) {
    @Volatile private var definitions: Map<ResourceLocation, LiquidCoolantDefinition> = emptyMap()

    override fun apply(
        objectMap: Map<ResourceLocation, JsonElement>,
        resourceManager: ResourceManager,
        profiler: ProfilerFiller,
    ) {
        val endpoints = LinkedHashMap<ResourceLocation, LiquidCoolantDefinition>()

        objectMap.entries.sortedBy { it.key.toString() }.forEach { (id, json) ->
            runCatching {
                val definition = LiquidCoolantDefinition.fromJson(id, json.asJsonObject)
                validateRegistered(definition.coldFluid, id, "cold_fluid")
                validateRegistered(definition.hotFluid, id, "hot_fluid")
                addDisjointCoolant(endpoints, definition)
            }.onFailure { error ->
                HeatSyncMod.LOGGER.error("Failed to load coolant definition {}", id, error)
            }
        }

        definitions = endpoints.toMap()
        HeatSyncMod.LOGGER.info("Loaded {} liquid coolant definitions", endpoints.size / 2)
    }

    fun supported(fluidId: ResourceLocation): Boolean = fluidId in definitions

    fun find(fluidId: ResourceLocation): LiquidCoolantDefinition? = definitions[fluidId]

    fun clearForTests() { definitions = emptyMap() }

    private fun validateRegistered(fluidId: ResourceLocation, definitionId: ResourceLocation, field: String) {
        require(ForgeRegistries.FLUIDS.containsKey(fluidId)) {
            "$field points at unknown fluid $fluidId in $definitionId"
        }
    }
}

internal fun addDisjointCoolant(endpoints: MutableMap<ResourceLocation, LiquidCoolantDefinition>, definition: LiquidCoolantDefinition) {
    val cold = definition.coldFluid
    val hot = definition.hotFluid
    require(cold !in endpoints && hot !in endpoints) { "Coolant endpoint is already claimed: $cold or $hot" }
    endpoints[cold] = definition
    endpoints[hot] = definition
}
