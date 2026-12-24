package com.romshop.thorstore.download

import android.content.Context
import com.romshop.thorstore.catalog.GameEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

data class DownloadProgress(
    val phase: String,
    val fraction: Float, // 0..1, or -1 when unknown
)

sealed class DownloadResult {
    data class Success(val target: File) : DownloadResult()
    data class Error(val message: String) : DownloadResult()
}

/**
 * Downloads a game from its source URL, extracts archives (7z/zip) and
 * installs the resulting ROM file into ROMS/<system>/.
 */
class DownloadManager(private val context: Context) {

    private val client = OkHttpClient()

    private val romExtensions = setOf(
        "nds", "sni", "dsi",           // Nintendo DS
        "cia", "3ds", "cxi",           // Nintendo 3DS
        "xci", "nsp", "nsz", "xcz",    // Nintendo Switch
        "gba", "gb", "gbc", "sgb",     // Game Boy family
        "nes", "fds", "sfc", "smc",    // NES / SNES
        "n64", "z64", "v64",           // N64
        "sms",                         // Sega Master System
        "md", "smd", "gen",           // Sega Genesis / Mega Drive
        "gg",                         // Sega Game Gear
        "ngc", "ngp",                 // Neo Geo (Pocket)
        "pce", "sgx",                 // PC Engine / SuperGrafx
        "bin", "cue", "img", "chd",    // disc-based systems
        "cso", "iso", "pbp",           // PSP
    )

    suspend fun download(
        game: GameEntry,
        systemFolder: String,
        romsRoot: File,
        stagingDir: File,
        onProgress: (DownloadProgress) -> Unit,
    ): DownloadResult = withContext(Dispatchers.IO) {
        try {
            val targetDir = File(romsRoot, systemFolder).apply { mkdirs() }
            val baseName = game.fileName.substringBeforeLast('.')

            // Already installed?
            if (findInstalled(targetDir, baseName) != null) {
                onProgress(DownloadProgress("Already installed", 1f))
                return@withContext DownloadResult.Success(File(targetDir, baseName))
            }

            stagingDir.mkdirs()
            val archive = File(stagingDir, game.fileName)
            val part = File(stagingDir, game.fileName + ".part")

            // --- Download ---
            onProgress(DownloadProgress("Downloading", 0f))
            val request = Request.Builder().url(game.sourceUrl).build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext DownloadResult.Error("HTTP " + resp.code + " from source")
                }
                val body = resp.body ?: return@withContext DownloadResult.Error("Empty response body")
                val total = if (body.contentLength() > 0) body.contentLength() else game.sizeBytes
                FileOutputStream(part).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport > 250) {
                                lastReport = now
                                val frac = if (total > 0) done.toFloat() / total else -1f
                                onProgress(DownloadProgress("Downloading", frac))
                            }
                        }
                    }
                }
            }
            if (!part.renameTo(archive)) {
                part.copyTo(archive, overwrite = true)
                part.delete()
            }

            // --- Extract (only when the payload really is an archive) ---
            val extractedDir = File(stagingDir, "extracted-" + game.id)
            val romFile: File
            val fromArchive: Boolean
            if (isProbablyArchive(archive)) {
                onProgress(DownloadProgress("Extracting", 0f))
                extractedDir.mkdirs()
                extractArchive(archive, extractedDir)
                romFile = pickRomFile(extractedDir)
                    ?: return@withContext DownloadResult.Error("No game file found inside the archive")
                fromArchive = true
            } else {
                // Raw ROM served directly (e.g. plain .3ds/.nds from 1G1R sets).
                // Clear any stale extraction folder left by a previous failed run.
                extractedDir.deleteRecursively()
                if (archive.extension.lowercase() !in romExtensions) {
                    return@withContext DownloadResult.Error(
                        "Unrecognised payload: not an archive and '." + archive.extension +
                            "' is not a known game format"
                    )
                }
                romFile = archive
                fromArchive = false
            }

            // --- Install ---
            onProgress(DownloadProgress("Installing", 0f))
            val finalFile = File(targetDir, romFile.name)
            if (!romFile.renameTo(finalFile)) {
                romFile.copyTo(finalFile, overwrite = true)
                romFile.delete()
            }
            if (fromArchive) {
                archive.delete()
                extractedDir.deleteRecursively()
            }

            onProgress(DownloadProgress("Done", 1f))
            DownloadResult.Success(finalFile)
        } catch (t: Throwable) {
            DownloadResult.Error(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun findInstalled(dir: File, baseName: String): File? {
        if (!dir.isDirectory) return null
        val files = dir.listFiles() ?: return null
        return files.firstOrNull { f ->
            f.isFile &&
                f.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                f.name.substringAfterLast('.').lowercase() in romExtensions
        }
    }

    /**
     * True when the staged payload really is a zip/7z archive, detected via
     * magic bytes. 1G1R sets serve many systems as bare ROM files, so payloads
     * must only be extracted when they actually are archives — otherwise a
     * raw .3ds/.nds would blow up in ZipFile().
     */
    private fun isProbablyArchive(file: File): Boolean {
        val m = ByteArray(6)
        file.inputStream().use { input ->
            var read = 0
            while (read < m.size) {
                val n = input.read(m, read, m.size - read)
                if (n < 0) break
                read += n
            }
        }
        fun startsWith(vararg prefix: ByteArray): Boolean {
            for (p in prefix) {
                if (m.size < p.size) continue
                var ok = true
                for (i in p.indices) if (m[i] != p[i]) { ok = false; break }
                if (ok) return true
            }
            return false
        }
        // PK\x03\x04 = zip, PK\x05\x06 = empty zip, 37 7A BC AF 27 1C = 7z
        return startsWith(
            byteArrayOf(0x50, 0x4B, 0x03, 0x04),
            byteArrayOf(0x50, 0x4B, 0x05, 0x06),
            byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C),
        )
    }

    private fun extractArchive(archive: File, destDir: File) {
        val ext = archive.name.substringAfterLast('.').lowercase()
        if (ext == "7z") {
            SevenZFile(archive).use { z7 ->
                var entry = z7.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val out = File(destDir, entry.name).apply { parentFile?.mkdirs() }
                        FileOutputStream(out).use { fo ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = z7.read(buf)
                                if (n < 0) break
                                fo.write(buf, 0, n)
                            }
                        }
                    }
                    entry = z7.nextEntry
                }
            }
        } else {
            ZipFile(archive).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory) continue
                    val out = File(destDir, entry.name).apply { parentFile?.mkdirs() }
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(out).use { fo -> input.copyTo(fo) }
                    }
                }
            }
        }
    }

    // Extensions that should never be installed as a "game" — if an archive
    // contains only these, treat it as suspicious (e.g. hacked mirrors that
    // ship EXE/installer payloads instead of ROMs).
    private val suspiciousExtensions = setOf(
        "exe", "dll", "scr", "bat", "cmd", "msi", "com", "pif",
        "vbs", "vbe", "js", "jse", "wsf", "wsh", "ps1", "lnk",
        "url", "reg", "sh", "apk", "jar", "py", "rb", "php", "html", "htm",
    )

    /**
     * Picks the file to install from an extracted archive.
     * Strict whitelist: only known game extensions qualify, so a compromised
     * source can never drop an executable or script into your ROMS folder.
     */
    private fun pickRomFile(dir: File): File? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        val rom = files.firstOrNull {
            it.name.substringAfterLast('.').lowercase() in romExtensions
        }
        if (rom != null) return rom
        // No whitelisted game file: distinguish "suspicious archive" from "empty"
        val suspicious = files.count {
            it.name.substringAfterLast('.').lowercase() in suspiciousExtensions
        }
        if (suspicious > 0) {
            throw SuspiciousArchiveException(
                "Archive contains no game file (" + suspicious + " executable/script file(s) found). " +
                    "Source may be compromised."
            )
        }
        return null
    }

    class SuspiciousArchiveException(message: String) : Exception(message)
}
