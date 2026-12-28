package com.goodcontent.heatpipes.content.coolant

import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.io.TempDir
import java.net.URL
import java.nio.file.Path
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BundledCoolantValidationTest {
    private fun coolant(name: String, cold: String, hot: String) = LiquidCoolantDefinition(
        ResourceLocation.parse("heat_pipes:$name"), ResourceLocation.parse("test:$cold"), ResourceLocation.parse("heat_pipes:$hot"),
        100f, 50f,
    )

    @Test
    fun `index-free jar directory URL resolves without a trailing slash`(@TempDir root: Path) {
        val jar = root.resolve("coolants with spaces.jar")
        val directory = "data/heat_pipes/liquid_coolants"
        JarOutputStream(Files.newOutputStream(jar)).use { archive ->
            for (name in listOf("$directory/", "$directory/nested/water.json", "$directory/ignore.txt", "other/else.json")) {
                archive.putNextEntry(JarEntry(name))
                archive.closeEntry()
            }
        }
        val url = URL("jar:${jar.toUri()}!/$directory")
        assertEquals(listOf("$directory/nested/water.json"), BundledCoolantDefinitions.discoverResourcePaths(url))
    }

    @Test
    fun `duplicate cold hot and generated flowing identifiers are rejected before registration`() {
        val first = coolant("first", "feed", "hot")
        for (other in listOf(coolant("second", "feed", "other"), coolant("second", "different", "hot"),
            coolant("second", "different", "flowing_hot"))) {
            val error = assertFailsWith<IllegalArgumentException> { BundledCoolantDefinitions.validate(listOf(other, first)) }
            assertTrue(error.message.orEmpty().contains("heat_pipes:first and heat_pipes:second"))
        }
        val second = coolant("second", "different", "other")
        assertEquals(listOf(first, second), BundledCoolantDefinitions.validate(listOf(second, first)))
    }
}
