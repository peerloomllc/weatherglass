package com.peerloom.weatherglass

import com.peerloom.weatherglass.skin.Palette
import com.peerloom.weatherglass.skin.Skins
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

/** Text in every skin is easy to read: a contrast of at least 4.5, the WCAG AA level for normal text. */
class ContrastTest {
    private class Rgb(val r: Double, val g: Double, val b: Double)

    private fun rgb(c: Long) = Rgb((c shr 16 and 0xFF).toDouble(), (c shr 8 and 0xFF).toDouble(), (c and 0xFF).toDouble())
    private fun mix(a: Rgb, b: Rgb, t: Double) = Rgb(a.r + (b.r - a.r) * t, a.g + (b.g - a.g) * t, a.b + (b.b - a.b) * t)

    /** [c] drawn on [under], which shows through when c is see-through. */
    private fun over(c: Long, under: Rgb) = mix(under, rgb(c), (c shr 24 and 0xFF) / 255.0)

    private fun light(c: Rgb): Double {
        fun f(v: Double) = (v / 255).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b)
    }

    private fun contrast(a: Rgb, b: Rgb): Double {
        val (hi, lo) = listOf(light(a), light(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Everything text stands on: the background from top to bottom, and a card anywhere on it. */
    private fun surfaces(p: Palette): List<Rgb> = (0..8).flatMap { i ->
        val bg = mix(rgb(p.bgTop), rgb(p.bgBottom), i / 8.0)
        listOf(bg, over(p.card, bg))
    }

    private fun tooWeak(p: Palette): List<String> {
        val pairs = listOf("text" to p.text, "subtle" to p.subtle, "accentText" to p.accentText)
            .map { (name, c) -> name to surfaces(p).minOf { contrast(rgb(c), it) } } + listOf(
            "onAccent" to contrast(rgb(p.onAccent), rgb(p.accent)),
            "alertText" to contrast(rgb(p.alertText), rgb(p.alert)),
            "alertMildText" to contrast(rgb(p.alertMildText), rgb(p.alertMild)),
        )
        return pairs.filter { it.second < 4.5 }.map { (name, c) -> "$name %.2f".format(c) }
    }

    @Test
    fun textIsReadableInEverySkin() {
        val bad = Skins.all.flatMap { s ->
            (tooWeak(s.light).map { "${s.id}: $it" } + tooWeak(s.dark).map { "${s.id} dark: $it" }).distinct()
        }
        assertTrue("Contrast under 4.5 in:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun theIphoneHasTheSameColors() {
        val file = Json.parseToJsonElement(File("../ios/Weatherglass/skins.json").readText()).jsonObject
        fun colors(p: Palette) = mapOf(
            "bgTop" to p.bgTop, "bgBottom" to p.bgBottom, "card" to p.card, "text" to p.text, "subtle" to p.subtle,
            "accent" to p.accent, "icon" to p.icon, "alert" to p.alert, "alertMild" to p.alertMild, "alertText" to p.alertText,
            "alertMildText" to p.alertMildText, "accentText" to p.accentText, "onAccent" to p.onAccent,
        ).mapValues { "#%08X".format(it.value) }
        val iphone = file["skins"]!!.jsonArray.associate { s ->
            s.jsonObject["id"]!!.jsonPrimitive.content to listOf("light", "dark").map { l ->
                s.jsonObject[l]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
            }
        }
        assertEquals("Run python3 tools/skins_json.py", Skins.all.associate { it.id to listOf(colors(it.light), colors(it.dark)) }, iphone)
    }
}
