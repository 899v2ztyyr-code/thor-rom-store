package com.romshop.thorstore.storage

import java.io.File

/**
 * Finds the user's ROMS root (ES-DE directory layout) on any mounted storage.
 * On the AYN Thor the microSD card shows up under /storage/<volume-id>/ and
 * holds a ROMS folder with one subfolder per system (nds, n3ds, switch, ...).
 */
object StorageLocator {

    fun findRomsRoot(): File? {
        val storageDir = File("/storage")
        val dirs = storageDir.listFiles()?.toList() ?: return null

        // 1) Prefer removable volumes that already contain a ROMS folder
        for (d in dirs) {
            if (!d.isDirectory) continue
            if (d.absolutePath.startsWith("/storage/self")) continue
            val roms = File(d, "ROMS")
            if (roms.isDirectory) return roms
        }
        // 2) Internal shared storage, if it has a ROMS folder
        for (d in dirs) {
            if (!d.isDirectory) continue
            val roms = File(d, "ROMS")
            if (roms.isDirectory) return roms
        }
        // 3) Otherwise create ROMS on the first removable volume
        for (d in dirs) {
            if (!d.isDirectory) continue
            if (d.absolutePath.startsWith("/storage/self")) continue
            val roms = File(d, "ROMS")
            if (roms.isDirectory || roms.mkdirs()) return roms
        }
        return null
    }

    fun systemDir(romsRoot: File, folder: String): File =
        File(romsRoot, folder).apply { if (!exists()) mkdirs() }
}
