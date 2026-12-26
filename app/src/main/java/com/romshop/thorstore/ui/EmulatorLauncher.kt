package com.romshop.thorstore.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Parcelable
import androidx.core.content.FileProvider
import dalvik.system.DexClassLoader
import java.io.File

/**
 * Launches ROMs with the emulator the user picked for that system.
 *
 * The generic Android chooser is confusing on handhelds with many emulators
 * (e.g. it offers Azahar/Eden for DS games), so we remember a per-system
 * default and launch it directly, falling back to the chooser if needed.
 */
object EmulatorLauncher {

    private val EMULATOR_KEYWORDS = listOf(
        "melon", "azahar", "citra", "lime", "drastic", "desmume", "no\u0023pays",
        "dolphin", "ppsspp", "retroarch", "duckstation", "yuzu", "sudachi",
        "eden", "egg", "skyline", "vita3k", "lemuroid", "ricohd", "mice",
        "mednafen", "higan", "flyboy", "bigpeppi", "stella", "medusalynx",
        "jngp", "gambatte", "mgba", "sameboy", "vba", "myoldboy", "hatarak",
        "81", "fbneo", "finalburn", "reicast", "dram", "ps2", "aethersx2",
        "nether", "emulation", "retro", "nes", "snes", "gba", "cemu", "peanut",
        "sega", "atari", "3ds", "nds", "switch", "wii", "psp", "psvita",
    )

    data class InstalledApp(val label: String, val pkg: String)

    /** Installed launchable apps whose name looks like an emulator. */
    fun listEmulatorApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val seen = mutableSetOf<String>()
        val out = mutableListOf<InstalledApp>()
        for (ri in resolved) {
            val pkg = ri.activityInfo.packageName
            if (pkg == context.packageName) continue
            if (!seen.add(pkg)) continue
            val label = ri.loadLabel(pm).toString()
            val low = label.lowercase()
            if (EMULATOR_KEYWORDS.any { low.contains(it) }) {
                out.add(InstalledApp(label, pkg))
            }
        }
        // Always offer these when installed: some legitimate emulators have
        // names that contain none of the keywords above.
        val knownPackages = setOf(
            "me.magnum.melonds",          // melonDS (DS)
            "io.github.lime3ds.android",   // Lime3DS
            "org.citra.emu",               // Citra
            "dev.eden.eden_emulator",      // Eden (Switch)
            "org.yuzu.yuzu_emu",           // Yuzu
            "dev.nxnative.android.peanuts",// Peanut Native (Switch)
            "org.ppsspp.ppsspp",           // PPSSPP
            "com.github.stenzek.duckstation",
            "org.dolphinemu.dolphinemu",
            "com.retroarch", "com.retroarch.aarch64",
        )
        for (pkg in knownPackages) {
            if (seen.contains(pkg)) continue
            val label = try {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (t: Throwable) {
                continue // not installed
            }
            seen.add(pkg)
            out.add(InstalledApp(label, pkg))
        }
        out.sortBy { it.label.lowercase() }
        return out
    }

    fun appLabel(context: Context, pkg: String): String {
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (t: Throwable) {
            pkg
        }
    }

    /**
     * Citra-family emulators (AzaharPlus/Lime3DS/Citra) whose native core only
     * accepts real filesystem paths: content URIs get converted to fd:// paths
     * the core cannot open, so we hand it its own parceled `Game` object
     * instead. Verified on-device against AzaharPlus (io.github.lime3ds.android).
     */
    private val CITRA_FAMILY_PKGS = setOf(
        "io.github.lime3ds.android", // AzaharPlus / Lime3DS
        "org.citra.emu",             // Citra
    )

    private class CitraGameHolder(val ctor: java.lang.reflect.Constructor<*>, val gameCard: Any)

    private val citraHolders = mutableMapOf<String, CitraGameHolder>()

    /**
     * Builds an instance of the emulator's own `org.citra.citra_emu.model.Game`
     * by DexClassLoader-ing its APK (the framework Parcelable interface is
     * shared, so putExtra round-trips byte-perfect through its @Parcelize
     * writer). Returns null when [pkg] isn't installed or shaped like Citra.
     */
    private fun citraGame(context: Context, pkg: String, file: File): Any? {
        val holder = citraHolders.getOrPut(pkg) {
            val ai = context.packageManager.getApplicationInfo(pkg, 0)
            val cl = DexClassLoader(ai.sourceDir, context.codeCacheDir.absolutePath, null, context.classLoader)
            val gameClass = cl.loadClass("org.citra.citra_emu.model.Game")
            val mtClass = cl.loadClass("org.citra.citra_emu.model.Game\$MediaType")
            val gameCard = mtClass.enumConstants?.first { it.toString() == "GAME_CARD" }
                ?: throw IllegalStateException("no GAME_CARD")
            val ctor = gameClass.getDeclaredConstructor(
                Boolean::class.javaPrimitiveType,
                String::class.java, String::class.java, String::class.java,
                Long::class.javaPrimitiveType, mtClass,
                String::class.java, String::class.java,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
                IntArray::class.java, String::class.java, Boolean::class.javaPrimitiveType,
                String::class.java,
            )
            CitraGameHolder(ctor, gameCard)
        }
        // The "!" prefix marks an already-native absolute path: Azahar's native
        // TranslateFilePath() otherwise treats every path as relative to its
        // configured user directory and prefixes it, breaking absolute paths.
        return holder.ctor.newInstance(
            true, file.nameWithoutExtension, "", "!" + file.absolutePath, 0L,
            holder.gameCard, "", "", false, false, false, false, null,
            "", false, file.name,
        )
    }

    /**
     * Launches [file] in a Citra-family emulator via the parceled-game intent.
     * Returns false for anything else or on failure (caller falls back).
     */
    fun launchCitraFamily(context: Context, pkg: String, file: File): Boolean {
        if (pkg !in CITRA_FAMILY_PKGS) return false
        return try {
            val game = citraGame(context, pkg, file)
            if (game == null) {
                android.util.Log.w("ThorStore", "citraGame returned null for ${file.name}")
                return false
            }
            val intent = Intent()
                .setClassName(pkg, "org.citra.citra_emu.activities.EmulationActivity")
                .putExtra("game", game as Parcelable)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            android.util.Log.w("ThorStore", "launchCitraFamily failed for ${file.name}", t)
            false
        }
    }

    /**
     * Dolphin (official + MMJR) has NO content-URI intent filter. Its launcher
     * activity autostarts a game via a plain absolute path in the "AutoStartFile"
     * extra. Verified on-device 2026-12-26 with Dolphin 2609b:
     * `am start -n org.dolphinemu.dolphinemu/.ui.main.MainActivity
     * -e AutoStartFile <abs path>` boots straight into EmulationActivity.
     * (A percent-encoded file:// URI does NOT work: Dolphin uses the URI string
     * literally as a path, so %20 stays encoded and the file "does not exist".)
     */
    private val DOLPHIN_PKGS = setOf("org.dolphinemu.dolphinemu", "org.dolphinemu.mmjr")

    fun launchDolphin(context: Context, pkg: String, file: File): Boolean {
        if (pkg !in DOLPHIN_PKGS) return false
        return try {
            val intent = if (pkg == "org.dolphinemu.dolphinemu") {
                Intent().setClassName(pkg, "org.dolphinemu.dolphinemu.ui.main.MainActivity")
            } else {
                context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
            }
            intent
                .putExtra("AutoStartFile", file.absolutePath)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            android.util.Log.w("ThorStore", "launchDolphin failed for ${file.name}", t)
            false
        }
    }

    /**
     * Best-effort launch of [file] in [pkg]: Citra-family parceled game when
     * applicable, Dolphin's AutoStartFile extra when applicable, otherwise a
     * plain content-URI VIEW intent.
     */
    fun launchFile(context: Context, pkg: String, file: File): Boolean {
        if (launchCitraFamily(context, pkg, file)) return true
        if (launchDolphin(context, pkg, file)) return true
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        return launchWith(context, pkg, uri, context.contentResolver.getType(uri))
    }

    /**
     * Tries to open [uri] inside [pkg]. Returns false when that package has
     * no activity able to handle it (caller falls back to the chooser).
     */
    fun launchWith(context: Context, pkg: String, uri: Uri, mime: String?): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        // 1) VIEW intent scoped to the package
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                setDataAndType(uri, mime ?: "*/*")
                addFlags(flags)
            }
            context.startActivity(intent)
            return true
        } catch (t: Throwable) {
            // fall through
        }
        // 2) The package's launcher activity carrying the data
        try {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                setDataAndType(uri, mime ?: "*/*")
                addFlags(flags)
            }
            if (launch != null) {
                context.startActivity(launch)
                return true
            }
        } catch (t: Throwable) {
            // fall through
        }
        return false
    }
}

/** Remembers the user's chosen default emulator per system id. */
object EmulatorPrefs {
    private const val PREFS = "thor_rom_store"

    /** Factory defaults so gc/wii go straight to Dolphin without a picker tap. */
    private val SYSTEM_DEFAULTS = mapOf(
        "gc" to "org.dolphinemu.dolphinemu",
        "wii" to "org.dolphinemu.dolphinemu",
    )

    fun get(context: Context, systemId: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("emulator_" + systemId, null)

    /** User's choice if set, otherwise the factory default for the system. */
    fun effective(context: Context, systemId: String): String? =
        get(context, systemId) ?: SYSTEM_DEFAULTS[systemId]

    fun set(context: Context, systemId: String, pkg: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("emulator_" + systemId, pkg)
            .apply()
    }
}
