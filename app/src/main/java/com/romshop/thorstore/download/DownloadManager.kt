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
        "rvz", "gcm", "gcz", "ciso",   // GameCube / Wii (Dolphin)
        "wbfs", "wia", "tgc", "wad",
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
            var romFile: File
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

            // --- Convert CIA to 3DS if needed ---
            val needsConversion = romFile.extension.lowercase() == "cia"
            if (needsConversion) {
                onProgress(DownloadProgress("Converting CIA", 0f))
                val converted = convertCiaTo3ds(romFile) { stage, pct ->
                    onProgress(DownloadProgress("Converting CIA", pct / 100f))
                }
                converted.getOrElse {
                    return@withContext DownloadResult.Error("CIA conversion failed: ${it.message}")
                }
                romFile = converted.getOrThrow()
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

    // ========== CIA → 3DS Conversion ==========

    /**
     * Convert a CIA file to a bootable 3DS file by unwrapping the hShop
     * two-layer encryption:
     * - Layer 1: CIA content wrapped in AES-CBC (title key + per-content CTR)
     * - Layer 2: NCCH retail encryption (Azahar handles this at boot)
     */
    fun convertCiaTo3ds(ciaFile: File, onProgress: (String, Int) -> Unit): Result<File> {
        return try {
            val ciaBytes = ciaFile.readBytes()

            // Parse CIA header
            val headerSize = readU32LE(ciaBytes, 0)
            val certSize = readU32LE(ciaBytes, 8)
            val tikSize = readU32LE(ciaBytes, 12)
            val tmdSize = readU32LE(ciaBytes, 16)

            val certOffset = alignUp(headerSize)
            val tikOffset = alignUp(certOffset + certSize)
            val tmdOffset = alignUp(tikOffset + tikSize)
            val contentBase = alignUp(tmdOffset + tmdSize)

            onProgress("Parsing ticket", 10)

            // Parse TMD to get signature size and content chunks
            val tmdSigType = readU32BE(ciaBytes, tmdOffset)
            val sigSize = getSignatureSize(tmdSigType)
            val tmdBody = tmdOffset + alignUp(sigSize + 4)
            val contentCount = readU16BE(ciaBytes, tmdBody + 0x9E)

            data class ContentChunk(val id: Int, val index: Int, val type: Int, val size: Long)
            val chunks = mutableListOf<ContentChunk>()
            val chunksOffset = tmdBody + 0x9C4
            for (i in 0 until contentCount) {
                val chunkOffset = chunksOffset + i * 0x30
                val id = readU32BE(ciaBytes, chunkOffset)
                val index = readU16BE(ciaBytes, chunkOffset + 4)
                val type = readU16BE(ciaBytes, chunkOffset + 6)
                val size = readU64BE(ciaBytes, chunkOffset + 8)
                chunks.add(ContentChunk(id, index, type, size))
            }

            onProgress("Deriving title key", 20)

            // Parse ticket to get title key
            val tikBody = tikOffset + alignUp(sigSize + 4)
            val titleKeyEnc = ciaBytes.sliceArray(tikBody + 0x7F until tikBody + 0x8F)
            val titleId = readU64BE(ciaBytes, tikBody + 0x9C)
            val commonKeyIndex = ciaBytes[tikBody + 0xB1].toInt()

            // Derive title key decryption key: f(slot0x3DKeyX, common[cki])
            val commonKey = COMMON_KEYS[commonKeyIndex]
            val tkKey = normalKey(SLOT_0x3D_KEY_X, commonKey)

            // Decrypt title key: AES-CBC with IV = title_id (BE) + zeros
            val iv = ByteArray(16)
            for (i in 0 until 8) {
                iv[i] = ((titleId shr ((7 - i) * 8)) and 0xFF).toByte()
            }
            val titleKeySpec = javax.crypto.spec.SecretKeySpec(tkKey, "AES")
            val titleKeyCipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
            titleKeyCipher.init(javax.crypto.Cipher.DECRYPT_MODE, titleKeySpec, javax.crypto.spec.IvParameterSpec(iv))
            val titleKey = titleKeyCipher.doFinal(titleKeyEnc)

            onProgress("Decrypting content", 50)

            android.util.Log.d(
                "ThorStore", "cia=${ciaFile.name} sigType=${tmdSigType.toString(16)} " +
                "tikBody=$tikBody tmdBody=$tmdBody contentBase=$contentBase " +
                "titleId=${titleId.toString(16)} cki=$commonKeyIndex " +
                "titleKey=${titleKey.joinToString("") { "%02x".format(it) }} " +
                "chunks=${chunks.size} first=${chunks.firstOrNull()}"
            )

            // Decrypt content[0] (layer 1: CIA wrapper)
            if (chunks.isEmpty()) return Result.failure(Exception("No content chunks"))
            val chunk0 = chunks[0]
            val contentData = ciaBytes.sliceArray(
                contentBase.toInt() until (contentBase + chunk0.size).toInt()
            )

            // Per-content CTR: first 2 bytes = index (BE), rest = zeros
            val contentCtr = ByteArray(16)
            contentCtr[0] = ((chunk0.index shr 8) and 0xFF).toByte()
            contentCtr[1] = (chunk0.index and 0xFF).toByte()

            val contentKeySpec = javax.crypto.spec.SecretKeySpec(titleKey, "AES")
            val contentCipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
            contentCipher.init(javax.crypto.Cipher.DECRYPT_MODE, contentKeySpec, javax.crypto.spec.IvParameterSpec(contentCtr))
            val ncchBytes = contentCipher.doFinal(contentData)

            // Verify NCCH magic
            val magic = String(ncchBytes.sliceArray(0x100 until 0x104), Charsets.US_ASCII)
            if (magic != "NCCH") {
                return Result.failure(Exception("Layer 1 decryption failed: expected NCCH magic, got $magic"))
            }

            onProgress("Writing 3DS file", 90)

            // Write the unwrapped NCCH as .3ds
            val outputFile = File(ciaFile.parentFile, "${ciaFile.nameWithoutExtension}.3ds")
            outputFile.writeBytes(ncchBytes)

            // Delete the original CIA
            ciaFile.delete()

            onProgress("Complete", 100)
            Result.success(outputFile)
        } catch (t: Throwable) {
            android.util.Log.e("ThorStore", "convertCiaTo3ds failed for ${ciaFile.name}", t)
            Result.failure(t)
        }
    }

    private fun alignUp(value: Int, align: Int = 0x40): Int = (value + align - 1) / align * align

    private fun readU32LE(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o+1].toInt() and 0xFF) shl 8) or
        ((b[o+2].toInt() and 0xFF) shl 16) or ((b[o+3].toInt() and 0xFF) shl 24)

    private fun readU16BE(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o+1].toInt() and 0xFF)

    private fun readU32BE(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o+1].toInt() and 0xFF) shl 16) or
        ((b[o+2].toInt() and 0xFF) shl 8) or (b[o+3].toInt() and 0xFF)

    private fun readU64BE(b: ByteArray, o: Int): Long {
        var r = 0L
        for (i in 0 until 8) r = (r shl 8) or (b[o+i].toLong() and 0xFF)
        return r
    }

    private fun getSignatureSize(sigType: Int) = when (sigType) {
        0x10000 -> 0x200; 0x10003 -> 0x200
        0x10001 -> 0x100; 0x10004 -> 0x100
        0x10002 -> 0x3C;  0x10005 -> 0x3C
        else -> throw IllegalArgumentException("Unknown sig type: ${sigType.toString(16)}")
    }

    private fun normalKey(keyX: ByteArray, keyY: ByteArray): ByteArray {
        val step1 = lrot128(keyX, 2)
        val step2 = xor128(step1, keyY)
        val step3 = add128(step2, GENERATOR)
        return lrot128(step3, 87)
    }

    private fun lrot128(key: ByteArray, rot: Int): ByteArray {
        val r = rot % 128
        val bs = r / 8
        val bits = r % 8
        val out = ByteArray(16)
        for (i in 0 until 16) {
            val a = (i + bs) % 16
            val b = (i + bs + 1) % 16
            // Mask to 0xFF first: toInt() sign-extends bytes >= 0x80, and the
            // arithmetic shr would then smear 1-bits into the result.
            val lo = (key[a].toInt() and 0xFF) shl bits
            val hi = if (bits == 0) 0 else (key[b].toInt() and 0xFF) shr (8 - bits)
            out[i] = (lo or hi).toByte()
        }
        return out
    }

    private fun add128(a: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(16)
        var carry = 0
        for (i in 15 downTo 0) {
            val sum = (a[i].toInt() and 0xFF) + (b[i].toInt() and 0xFF) + carry
            carry = sum shr 8
            out[i] = sum.toByte()
        }
        return out
    }

    private fun xor128(a: ByteArray, b: ByteArray) =
        ByteArray(16) { i -> (a[i].toInt() xor b[i].toInt()).toByte() }

    companion object {
        private val GENERATOR = hexToBytes("1ff9e9aac5fe0408024591dc5d52768a")
        private val COMMON_KEYS = listOf(
            hexToBytes("d07b337f9ca4385932a2e25723232eb9"),
            hexToBytes("0c767230f0998f1c46828202faacbe4c"),
            hexToBytes("c475cb3ab8c788bb575e12a10907b8a4"),
            hexToBytes("e486eee3d0c09c902f6686d4c06f649f"),
            hexToBytes("ed31ba9c04b067506c4497a35b7804fc"),
            hexToBytes("5e66998ab4e8931606850fd7a16dd755")
        )
        private val SLOT_0x3D_KEY_X = hexToBytes("617085719b7cfb316df4df2e8362c6e2")

        private fun hexToBytes(hex: String) =
            ByteArray(hex.length / 2) { i -> hex.substring(i*2, i*2+2).toInt(16).toByte() }
    }
}
