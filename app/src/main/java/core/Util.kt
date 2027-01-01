package com.backrooms.game
// Util.kt - shared constants, the hash function and colour packing. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).

/** The seed every world had before worlds became random: saves and servers that predate the change still mean this world. */
const val LEGACY_SEED = 1337
fun randomWorldSeed(): Int = java.util.concurrent.ThreadLocalRandom.current().nextInt()
/** Seed of the world being played. Every new game picks a random one, a save stores it, and the multiplayer server gives its own to every client (see useWorld). */
@Volatile var worldSeed = randomWorldSeed()
const val PORT = 7777
/** Size of the frame the Renderer draws (always 16:9). Every client scales it to its screen. */
const val FRAME_W = 1920
const val FRAME_H = 1080

/** Seed of the worlds that are the same in every game (the open worlds: the City, the Warrior's Trial, Hortus Aeturnus, the Grave). It is the seed every world had before worlds became random, so they look exactly as they always did. */
const val FIXED_WORLD_SEED = LEGACY_SEED
/** [h] with the fixed seed: the open worlds build their terrain, buildings and decoration with this, so it never changes from one game to the next. */
fun hf(x: Int, y: Int, s: Int): Double {
    var n = x * 374761393 + y * 668265263 + s * 1274126177 + FIXED_WORLD_SEED
    n = (n xor (n ushr 13)) * 1274126177
    n = n xor (n ushr 16)
    return (n and 0xFFFF) / 65536.0
}

fun h(x: Int, y: Int, s: Int): Double {
    var n = x * 374761393 + y * 668265263 + s * 1274126177 + worldSeed
    n = (n xor (n ushr 13)) * 1274126177
    n = n xor (n ushr 16)
    return (n and 0xFFFF) / 65536.0
}

fun pack(r: Int, g: Int, b: Int) =
    if ((r or g or b) and -256 == 0) (0xFF shl 24) or (r shl 16) or (g shl 8) or b // in range, the usual case: one test instead of six
    else (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
