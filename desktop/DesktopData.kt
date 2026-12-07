package com.backrooms.game
// DesktopData.kt - desktop: where the saves live, and the one-time move of the old ~/.backrooms folder.
import java.io.File

/**
 * The folder for profile.properties and saves/.
 *
 * Standalone: %APPDATA%\.backroom\version\.backrooms (~/.backroom/version/.backrooms off Windows). The first start after
 * the change moves an existing ~/.backrooms there; a first-ever start has nothing to move and just creates the folder.
 *
 * Started by the launcher (-Dbackrooms.noMove=true): the launcher already moved the saves and set user.home to its game
 * folder, so this keeps the plain <user.home>/.backrooms and moves nothing.
 */
fun desktopDataDir(): File {
    val home = File(System.getProperty("user.home"))
    val old = File(home, ".backrooms")
    if (System.getProperty("backrooms.noMove") != null) return old
    val win = System.getProperty("os.name").lowercase().contains("win")
    val root = if (win) File(System.getenv("APPDATA") ?: File(home, "AppData/Roaming").path, ".backroom") else File(home, ".backroom")
    val dir = File(root, "version/.backrooms")
    if (!dir.exists() && old.isDirectory && !moveSaves(old, dir)) return old // could not move: keep using the old folder, nothing is lost
    return dir
}

/** Renames src to dst, or copies and then deletes src (another drive). src is only deleted after a complete copy. */
private fun moveSaves(src: File, dst: File): Boolean {
    dst.parentFile?.mkdirs()
    if (src.renameTo(dst)) return true
    val copied = try { src.copyRecursively(dst, overwrite = false) } catch (_: Exception) { false }
    if (!copied) { dst.deleteRecursively(); return false }
    src.deleteRecursively()
    return true
}
