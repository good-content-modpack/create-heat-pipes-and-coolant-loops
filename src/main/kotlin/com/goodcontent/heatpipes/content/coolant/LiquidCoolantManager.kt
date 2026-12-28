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
    private val definitions = CoolantDefinitions()
    internal fun snapshot(): Map<ResourceLocation, LiquidCoolantDefinition> = definitions.snapshot

    override fun apply(
        objectMap: Map<ResourceLocation, JsonElement>,
        resourceManager: ResourceManager,
        profiler: ProfilerFiller,
    ) {
        definitions.rebuild { endpoints ->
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
        }
        HeatSyncMod.LOGGER.info("Loaded {} liquid coolant definitions", snapshot().size / 2)
    }

    fun supported(fluidId: ResourceLocation): Boolean = fluidId in snapshot()

    fun find(fluidId: ResourceLocation): LiquidCoolantDefinition? = snapshot()[fluidId]

    fun clearForTests() { definitions.rebuild {} }

    private fun validateRegistered(fluidId: ResourceLocation, definitionId: ResourceLocation, field: String) {
        require(ForgeRegistries.FLUIDS.containsKey(fluidId)) {
            "$field points at unknown fluid $fluidId in $definitionId"
        }
    }
}

internal class CoolantDefinitions {
    @Volatile var snapshot: Map<ResourceLocation, LiquidCoolantDefinition> = emptyMap()
        private set

    fun rebuild(collect: (MutableMap<ResourceLocation, LiquidCoolantDefinition>) -> Unit) {
        val staged = LinkedHashMap<ResourceLocation, LiquidCoolantDefinition>()
        collect(staged)
        snapshot = java.util.Collections.unmodifiableMap(LinkedHashMap(staged))
    }
}

internal fun addDisjointCoolant(endpoints: MutableMap<ResourceLocation, LiquidCoolantDefinition>, definition: LiquidCoolantDefinition) {
    val cold = definition.coldFluid
    val hot = definition.hotFluid
    require(cold !in endpoints && hot !in endpoints) { "Coolant endpoint is already claimed: $cold or $hot" }
    endpoints[cold] = definition
    endpoints[hot] = definition
}
