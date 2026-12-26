package com.backrooms.game
// AndroidFonts.kt - Android: the game's own fonts (assets/fonts: Noto Sans and Noto Serif, SIL Open Font License).
// Every phone ships a different default font, and where it lacks some Vietnamese letters Android draws just those letters in another one.
// A bundled font that has all of them makes every language look the same. A character the font does not have (a few symbols) still falls back to the system.
import android.content.Context
import android.graphics.Typeface

object AndroidFonts {
    @Volatile private var ctx: Context? = null
    /** Call first thing in onCreate, before any text is drawn. */
    fun init(c: Context) { ctx = c.applicationContext }

    private fun load(name: String, fallback: Typeface): Typeface =
        try { ctx?.let { Typeface.createFromAsset(it.assets, "fonts/$name") } ?: fallback } catch (_: Exception) { fallback }

    val regular: Typeface by lazy { load("NotoSans-Regular.ttf", Typeface.DEFAULT) }
    val bold: Typeface by lazy { load("NotoSans-Bold.ttf", Typeface.DEFAULT_BOLD) }
    val serifBold: Typeface by lazy { load("NotoSerif-Bold.ttf", Typeface.create(Typeface.SERIF, Typeface.BOLD)) }
}
