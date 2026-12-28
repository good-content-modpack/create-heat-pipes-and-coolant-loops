package com.goodcontent.heatpipes.content.coolant

import com.goodcontent.heatpipes.HeatSyncMod
import com.google.gson.JsonParser
import net.minecraft.resources.ResourceLocation
import java.io.File
import java.net.JarURLConnection
import java.net.URL
import java.nio.file.Files
import kotlin.io.path.pathString

object BundledCoolantDefinitions {
    private const val DIRECTORY = "data/${HeatSyncMod.MOD_ID}/liquid_coolants"
    private const val INDEX = "$DIRECTORY/_index.txt"

    val definitions: List<LiquidCoolantDefinition> by lazy(::loadDefinitions)

    private fun loadDefinitions(): List<LiquidCoolantDefinition> = validate(resourcePaths().map(::loadDefinition))

    internal fun validate(definitions: List<LiquidCoolantDefinition>): List<LiquidCoolantDefinition> {
        val coldOwners = HashMap<ResourceLocation, ResourceLocation>()
        val registryOwners = HashMap<ResourceLocation, ResourceLocation>()
        fun claim(owners: MutableMap<ResourceLocation, ResourceLocation>, kind: String, key: ResourceLocation, owner: ResourceLocation) {
            val previous = owners.putIfAbsent(key, owner)
            require(previous == null) { "Duplicate bundled coolant $kind $key in $previous and $owner" }
        }
        return definitions.sortedBy { it.id.toString() }.onEach { definition ->
            require(definition.hotFluid.namespace == HeatSyncMod.MOD_ID) {
                "Bundled hot fluid ${definition.hotFluid} must be in namespace ${HeatSyncMod.MOD_ID}"
            }
            claim(coldOwners, "cold fluid", definition.coldFluid, definition.id)
            claim(registryOwners, "generated fluid", definition.hotFluid, definition.id)
            claim(registryOwners, "generated fluid", definition.flowingHotFluid, definition.id)
        }
    }

    private fun resourcePaths(): List<String> {
        loadIndexedResourcePaths()?.let { return it }
        return discoverResourcePaths()
    }

    private fun loadIndexedResourcePaths(): List<String>? {
        val indexStream = javaClass.classLoader.getResourceAsStream(INDEX) ?: return null
        return indexStream.bufferedReader().useLines { lines ->
            lines
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toList()
        }
    }

    private fun discoverResourcePaths(): List<String> = discoverResourcePaths(
        requireNotNull(javaClass.classLoader.getResource(DIRECTORY)) { "Missing bundled coolant directory $DIRECTORY" },
    )

    internal fun discoverResourcePaths(directoryUrl: URL): List<String> = when (directoryUrl.protocol) {
            "file" -> {
                val root = File(directoryUrl.toURI()).toPath()
                Files.walk(root).use { paths ->
                    paths
                        .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json") }
                        .map { path ->
                            val relative = root.relativize(path).pathString.replace(File.separatorChar, '/')
                            "$DIRECTORY/$relative"
                        }
                        .toList()
                }
            }

            "jar" -> {
                val connection = directoryUrl.openConnection() as JarURLConnection
                connection.useCaches = false
                connection.jarFile.use { jar ->
                    jar.entries()
                        .asSequence()
                        .filter { !it.isDirectory && it.name.startsWith("$DIRECTORY/") && it.name.endsWith(".json") }
                        .map { it.name }
                        .toList()
                }
            }

            else -> error(
                "Unsupported resource protocol for bundled coolants: ${directoryUrl.protocol}. " +
                    "Expected generated index $INDEX to be present.",
            )
        }.sorted()

    private fun loadDefinition(resourcePath: String): LiquidCoolantDefinition {
        require(resourcePath.startsWith("$DIRECTORY/") && resourcePath.endsWith(".json")) {
            "Invalid bundled coolant resource path $resourcePath"
        }

        val relative = resourcePath.removePrefix("$DIRECTORY/").removeSuffix(".json")
        val id = ResourceLocation.fromNamespaceAndPath(HeatSyncMod.MOD_ID, relative)
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream(resourcePath)) {
            "Missing bundled coolant resource $resourcePath"
        }

        return stream.use {
            LiquidCoolantDefinition.fromJson(id, JsonParser.parseReader(it.reader()).asJsonObject)
        }
    }
}
