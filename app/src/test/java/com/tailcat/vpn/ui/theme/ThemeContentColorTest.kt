package com.tailcat.vpn.ui.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screens draw on transparent Scaffolds and Modifier.panel(), never on a
 * Surface, so text without an explicit color takes LocalContentColor. Its
 * library default is black, which is unreadable on this theme.
 */
class ThemeContentColorTest {

    private val sources = File("src/main/java")

    @Test
    fun themeProvidesALightDefaultContentColorInsideMaterialTheme() {
        val theme = File(sources, "com/tailcat/vpn/ui/theme/Theme.kt").readText()
        val body = theme.substringAfter("fun TailcatTheme(").substringBefore("\nobject ")
        val materialTheme = body.indexOf("MaterialTheme(")
        val provides = body.indexOf("LocalContentColor provides TextPrimary")
        assertTrue("TailcatTheme must wrap MaterialTheme", materialTheme >= 0)
        assertTrue(
            "TailcatTheme must provide a light LocalContentColor after MaterialTheme",
            provides > materialTheme
        )
    }

    @Test
    fun everyActivityContentIsWrappedInTailcatTheme() {
        val offenders = sources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "Theme.kt" }
            .filter { file ->
                val text = file.readText()
                // A second MaterialTheme would drop the content color again.
                Regex("""(?<![\w.])MaterialTheme\(""").containsMatchIn(text) ||
                    (text.contains("setContent {") && !text.contains("TailcatTheme {"))
            }
            .map { it.path }
            .toList()
        assertTrue("Compose roots must use TailcatTheme:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun namedTextStylesNeverLeaveTheColorUnspecified() {
        val styles = mapOf(
            "Status" to TailcatText.Status,
            "Eyebrow" to TailcatText.Eyebrow,
            "Mono" to TailcatText.Mono,
            "MonoSmall" to TailcatText.MonoSmall,
            "Metric" to TailcatText.Metric,
            "MetricLarge" to TailcatText.MetricLarge,
            "Display" to TailcatText.Display
        )
        val light = setOf(TextPrimary, TextSecondary, TextMuted)
        for ((name, style) in styles) {
            assertEquals("$name must default to a text token", true, style.color in light)
        }
    }
}
