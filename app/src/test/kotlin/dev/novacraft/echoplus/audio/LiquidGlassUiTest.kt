package dev.novacraft.echoplus.audio

import java.io.File
import org.junit.Test

/**
 * Liquid Glass UI structural tests.
 * These tests verify the theming constants, color resources, and dimension
 * definitions exist in the resource files. They run on the JVM (no device
 * needed) by reading the XML sources directly - the Android resource system
 * is not available in unit tests.
 *
 * Note: These tests confirm resource-layer presence. Actual UI rendering,
 * visual appearance, and user interaction claims require on-device testing
 * and are reported as unverified in this environment.
 */
class LiquidGlassUiTest {

    private val valuesDir = File("src/main/res/values")

    private fun read(name: String): String {
        val f = File(valuesDir, name)
        assert(f.exists()) { "$name should exist at ${f.absolutePath}" }
        return f.readText()
    }

    @Test
    fun `liquid glass colors defined`() {
        val text = read("liquid_glass_colors.xml")
        for (name in listOf(
            "liquidSurface",
            "liquidSurfaceVariant",
            "liquidOnSurface",
            "liquidAccent",
            "liquidElevated",
            "liquidDisabled",
        )) {
            assert(text.contains("name=\"$name\"")) { "color $name missing" }
        }
    }

    @Test
    fun `liquid glass dimensions defined`() {
        val text = read("dimens.xml")
        for (name in listOf(
            "design_corner_radius_small",
            "design_corner_radius_medium",
            "touch_target_medium",
            "text_body_regular",
        )) {
            assert(text.contains("name=\"$name\"")) { "dimension $name missing" }
        }
    }

    @Test
    fun `navbar bubble styles defined`() {
        val text = read("navigationbar_bubble_styles.xml")
        for (name in listOf(
            "echoBubbleBackground",
            "echoBubbleMediumSize",
            "echoBubbleRadius",
            "echoBubbleActionBackground",
        )) {
            assert(text.contains("name=\"$name\"")) { "bubble value $name missing" }
        }
    }

    @Test
    fun `animation durations defined`() {
        val text = read("integers.xml")
        assert(text.contains("name=\"anim_duration_fast\"")) { "anim_duration_fast missing" }
        assert(text.contains("name=\"anim_duration_medium\"")) { "anim_duration_medium missing" }
    }
}
