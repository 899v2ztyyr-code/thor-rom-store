package com.romshop.thorstore.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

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

    fun get(context: Context, systemId: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("emulator_" + systemId, null)

    fun set(context: Context, systemId: String, pkg: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("emulator_" + systemId, pkg)
            .apply()
    }
}
