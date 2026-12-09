package com.backrooms.game
// I18n.kt - translations, read from the .lang files in assets/lang (Desktop jar and Android APK alike).
//
//   lang/languages.lang   the languages offered in the language menu:  code=Name
//   lang/en_US.lang       the reference language: every text of the game, as  key=English text
//   lang/vi_VN.lang ...   one file per language, same keys; an empty or missing line falls back to the English text
//
// The game looks a text up by its English wording: T("PLAY") finds the key whose en_US text is "PLAY" and returns the current
// language's text for that key. Unknown texts (numbers, names, already translated text) come back unchanged.
// Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import java.io.InputStream
import java.util.Locale

object I18n {
    const val DEFAULT = "en_US"
    class Language(val code: String, val name: String)

    /** Opens a bundled file such as "lang/en_US.lang". Android sets this to assets.open; the desktop default reads the jar, or the repo when run from source. */
    @Volatile var reader: (String) -> InputStream? = { path ->
        val cl = I18n::class.java.classLoader
        cl?.getResourceAsStream(path) ?: cl?.getResourceAsStream("assets/$path")
            ?: listOf("app/src/main/assets/$path", "../app/src/main/assets/$path").map { java.io.File(it) }.firstOrNull { it.isFile }?.inputStream()
    }

    /** Code of the current language, e.g. "en_US" or "vi_VN". */
    @Volatile var lang = DEFAULT

    private class Loaded(val code: String, val enToKey: Map<String, String>, val text: Map<String, String>)
    @Volatile private var loaded: Loaded? = null
    @Volatile private var langs: List<Language>? = null

    /** The languages for the language menu (never empty). */
    fun languages(): List<Language> {
        langs?.let { return it }
        val read = parse("lang/languages.lang")?.map { Language(it.key, it.value.ifBlank { it.key }) }.orEmpty()
        if (read.isEmpty()) return listOf(Language(DEFAULT, "English")) // files not reachable (yet): do not remember this
        langs = read
        return read
    }

    /** Name of a language, written in that language. */
    fun langName(code: String = lang): String = languages().firstOrNull { it.code == code }?.name ?: code

    /** A language code from a saved profile; also understands the older "en" / "vi". Anything unknown gives the default. */
    fun fromCode(c: String?): String {
        if (c.isNullOrBlank()) return DEFAULT
        val all = languages()
        all.firstOrNull { it.code == c }?.let { return it.code }
        val l = c.substringBefore('_').lowercase()
        return all.firstOrNull { it.code.substringBefore('_').lowercase() == l }?.code ?: DEFAULT
    }

    /** First run: follow the phone / computer language when the game has it. */
    fun systemLang(): String {
        val loc = Locale.getDefault(); val all = languages()
        return all.firstOrNull { it.code.equals(loc.language + "_" + loc.country, true) }?.code
            ?: all.firstOrNull { it.code.substringBefore('_').equals(loc.language, true) }?.code ?: DEFAULT
    }

    fun tr(s: String): String {
        if (lang == DEFAULT) return s // the English text is the text in the code
        val l = load() ?: return s
        val key = l.enToKey[s] ?: return s
        val t = l.text[key]
        return if (t.isNullOrBlank()) s else t
    }

    private fun load(): Loaded? {
        val code = lang
        loaded?.let { if (it.code == code) return it }
        synchronized(this) {
            loaded?.let { if (it.code == code) return it }
            val en = parse("lang/$DEFAULT.lang") ?: return null // not reachable yet: try again next time
            val enToKey = HashMap<String, String>()
            for ((k, v) in en) if (v.isNotEmpty()) enToKey.putIfAbsent(v, k)
            return Loaded(code, enToKey, parse("lang/$code.lang") ?: emptyMap()).also { loaded = it }
        }
    }

    /** Reads a .lang file: key=text per line, # comments, \n for a new line. null when the file is not there. */
    private fun parse(path: String): Map<String, String>? {
        val st = try { reader(path) } catch (_: Exception) { null } ?: return null
        val out = LinkedHashMap<String, String>()
        st.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val line = raw.removePrefix("\uFEFF").trimEnd('\r')
                if (line.isBlank() || line.trimStart().startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                out[line.substring(0, eq).trim()] = unescape(line.substring(eq + 1).trim())
            }
        }
        return out
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); else -> sb.append(n) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}

/** Translate a fixed English text. Anything that is not in the table (numbers, names, already translated text) comes back unchanged. */
fun T(s: String): String = I18n.tr(s)
/** Translate a text with %d / %s placeholders, then fill it in: Tf("%d / %d  ·  click to play", a, b). Keep the placeholders in the translation. */
fun Tf(pattern: String, vararg a: Any): String = String.format(I18n.tr(pattern), *a)
