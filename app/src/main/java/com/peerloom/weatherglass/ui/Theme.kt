package com.peerloom.weatherglass.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import com.peerloom.weatherglass.skin.Font
import com.peerloom.weatherglass.skin.Palette
import com.peerloom.weatherglass.skin.Skin

data class Look(val skin: Skin, val p: Palette) {
    val bgTop get() = Color(p.bgTop)
    val bgBottom get() = Color(p.bgBottom)
    val card get() = Color(p.card)
    val text get() = Color(p.text)
    val subtle get() = Color(p.subtle)
    val accent get() = Color(p.accent)
    val accentText get() = Color(p.accentText)
    val onAccent get() = Color(p.onAccent)
    val icon get() = Color(p.icon)
    val font get() = when (skin.font) {
        Font.SANS -> FontFamily.SansSerif
        Font.SERIF -> FontFamily.Serif
        Font.MONO -> FontFamily.Monospace
    }
    fun label(s: String) = if (skin.upperLabels) s.uppercase() else s

    /** For buttons and choices inside a card: a see-through card on another one would make their text hard to read. */
    fun inCard() = if (card.alpha < 1f) copy(p = p.copy(card = p.bgTop)) else this
}

val LocalLook = staticCompositionLocalOf<Look> { error("no look") }

val look: Look @Composable get() = LocalLook.current

/** The phone's text is so large that things side by side need their own line. */
val bigText: Boolean @Composable get() = LocalDensity.current.fontScale >= 1.3f
