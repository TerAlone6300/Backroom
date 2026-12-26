package com.backrooms.game
// Fonts.kt - desktop: the game's own fonts (assets/fonts: Noto Sans and Noto Serif, SIL Open Font License).
// The system's "SansSerif" and "Serif" are a different font on every computer, and where one lacks some Vietnamese letters Java
// quietly draws just those letters in another font. A bundled font that has all of them makes every language look the same.
import java.awt.Font
import java.awt.font.TextAttribute

object Fonts {
    private fun load(name: String): Font? = try { DesktopSound.openStream("fonts/$name")?.use { Font.createFont(Font.TRUETYPE_FONT, it) } } catch (e: Exception) { null }
    private val regular by lazy { load("NotoSans-Regular.ttf") }
    private val bold by lazy { load("NotoSans-Bold.ttf") }
    private val italic by lazy { load("NotoSans-Italic.ttf") }
    private val serifBold by lazy { load("NotoSerif-Bold.ttf") }

    /** The sans-serif of the game: [style] is Font.PLAIN, Font.BOLD or Font.ITALIC. */
    fun sans(style: Int, size: Int): Font =
        (if (style and Font.BOLD != 0) bold else if (style and Font.ITALIC != 0) italic else regular)?.deriveFont(size.toFloat()) ?: Font("SansSerif", style, size)

    /** The serif of the game (the big headings). */
    fun serif(style: Int, size: Int): Font = serifBold?.deriveFont(size.toFloat()) ?: Font("Serif", style, size)

    /** Java draws an empty box for a character the font does not have (a few symbols, such as the "≡" in a hint). A text with one is drawn in the system's font instead. */
    fun fit(f: Font, s: String): Font {
        if (f.canDisplayUpTo(s) == -1) return f
        val serif = f.family.contains("Serif", true) && !f.family.contains("Sans", true)
        val bold = f.isBold || f.fontName.contains("Bold", true)
        val italic = f.isItalic || f.fontName.contains("Italic", true)
        val g = Font(if (serif) "Serif" else "SansSerif", (if (bold) Font.BOLD else 0) or (if (italic) Font.ITALIC else 0), f.size)
        val tracking = f.attributes[TextAttribute.TRACKING]
        return if (tracking != null) g.deriveFont(mapOf(TextAttribute.TRACKING to tracking)) else g
    }
}
