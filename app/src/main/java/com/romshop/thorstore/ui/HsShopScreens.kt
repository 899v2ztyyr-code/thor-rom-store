package com.romshop.thorstore.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.romshop.thorstore.hshop.HsDownloadResolver
import com.romshop.thorstore.hshop.HsShopApi
import com.romshop.thorstore.hshop.HsSubcategory
import com.romshop.thorstore.hshop.HsTitle
import com.romshop.thorstore.download.DownloadManager
import com.romshop.thorstore.download.DownloadResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import org.apache.commons.compress.archivers.sevenz.SevenZFile


// ---------- Live hShop store (3DS) ----------

private const val HS_SYSTEM_ID = "hshop3ds"
private const val HS_SYSTEM_NAME = "Nintendo 3DS \u00b7 hShop"

/** Result of the hShop download flow (its own type so we can carry the
 *  "installed in Azahar yet?" bit that DownloadResult doesn't have). */
private sealed class DownloadOutcome {
    data class Success(val target: File, val needsAzaharInstall: Boolean) : DownloadOutcome()
    data class Error(val message: String) : DownloadOutcome()
}

@Composable
fun HsShopScreen(romsRoot: File, context: Context) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var subcats by remember { mutableStateOf<List<HsSubcategory>?>(null) }
    var activeSub by remember { mutableStateOf<String?>(null) }
    var titles by remember { mutableStateOf<List<HsTitle>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val states = remember { mutableStateMapOf<String, DownloadUiState>() }
    val installed = remember { mutableStateMapOf<String, Boolean>() }
    var resolver by remember { mutableStateOf<HsDownloadResolver?>(null) }
    var resolvingTitle by remember { mutableStateOf<HsTitle?>(null) }

    LaunchedEffect(Unit) {
        val r = withContext(Dispatchers.IO) { runCatching { HsShopApi.subcategories("games") } }
        r.onSuccess { list ->
            subcats = list
            if (list.isEmpty()) error = "hShop returned no categories (challenge page?)"
        }
        r.onFailure { error = "categories: " + (it.message ?: it.toString()) }
    }

    LaunchedEffect(submitted, activeSub) {
        if (submitted.isBlank() && activeSub == null) { titles = emptyList(); return@LaunchedEffect }
        loading = true; error = null
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (submitted.isNotBlank()) HsShopApi.search(submitted.trim())
                else HsShopApi.titlesIn("games", activeSub!!)
            }
        }
        r.onSuccess { titles = it }
        r.onFailure { error = it.message ?: "hShop is unreachable" }
        loading = false
    }

    // ---- helpers ---------------------------------------------------------

    fun refreshInstalled() {
        scope.launch {
            withContext(Dispatchers.IO) {
                val dir = File(romsRoot, "n3ds")
                val done = mutableSetOf<String>()
                dir.listFiles()
                    ?.filter { it.isFile }
                    ?.forEach { f ->
                        val base = f.nameWithoutExtension.lowercase()
                        when (f.extension.lowercase()) {
                            "3ds", "cci" -> done.add(base)
                            // AzaharPlus 2127.1+ reads valid CIAs from this
                            // folder directly, so a verified .cia counts too.
                            "cia" -> if (looksLikeCia(f)) done.add(base)
                        }
                    }
                titles?.forEach { t ->
                    installed[t.id] = done.contains(hsBaseName(t).lowercase())
                }
            }
        }
    }


    fun startGet(title: HsTitle) {
        states[title.id] = DownloadUiState.Progress("Resolving link", 0f)
        val r = HsDownloadResolver(context, title.id) { result ->
            resolver?.destroy(); resolver = null; resolvingTitle = null
            val links = result.getOrNull()
            val link = links?.direct ?: links?.installer
            if (link == null) {
                states[title.id] = DownloadUiState.Failed(
                    if (links != null) "hShop returned no download link"
                    else result.exceptionOrNull()?.message ?: "verification failed")
                return@HsDownloadResolver
            }
            states[title.id] = DownloadUiState.Progress("Downloading", 0f)
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    downloadHsCi(context, romsRoot, title, link) { phase, frac ->
                        states[title.id] = DownloadUiState.Progress(phase, frac)
                    }
                }
                when (res) {
                    is DownloadOutcome.Success -> {
                        states.remove(title.id)
                        refreshInstalled()
                        android.widget.Toast.makeText(
                            context,
                            "Saved to ROMS/n3ds \u2014 launchable from Azahar and Cocoon.",
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                    is DownloadOutcome.Error ->
                        states[title.id] = DownloadUiState.Failed(res.message)
                }
            }
        }
        resolver = r; resolvingTitle = title
    }

    fun cancelResolver() {
        resolvingTitle?.let { states.remove(it.id) }
        resolver?.destroy(); resolver = null; resolvingTitle = null
    }

    LaunchedEffect(titles) { refreshInstalled() }

    val kbController = LocalSoftwareKeyboardController.current

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            placeholder = { Text("Search hShop 3DS library") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                kbController?.hide(); submitted = query
            }),
            trailingIcon = {
                IconButton(onClick = { kbController?.hide(); submitted = query }) {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                }
            },
        )
        val subs = subcats
        if (subs != null && subs.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    RegionChip(
                        label = "All",
                        selected = activeSub == null,
                        onClick = { activeSub = null; submitted = "" },
                    )
                }
                items(subs, key = { it.slug }) { s ->
                    RegionChip(
                        label = s.name,
                        selected = activeSub == s.slug,
                        onClick = {
                            activeSub = if (activeSub == s.slug) null else s.slug
                            submitted = ""
                        },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        val err = error
        if (err != null) {
            Text(
                err,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        val list = titles
        when {
            list == null && loading ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            list != null && list.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (submitted.isBlank()) "Pick a category above"
                        else "No results on hShop",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(list ?: emptyList(), key = { it.id }) { t ->
                    HsTitleRow(
                        title = t,
                        state = states[t.id],
                        installed = installed[t.id] == true,
                        onGet = { startGet(t) },
                    )
                }
            }
        }
    }

    val rt = resolvingTitle
    val rs = resolver
    if (rt != null && rs != null) {
        AlertDialog(
            onDismissRequest = { cancelResolver() },
            title = { Text("hShop verification") },
            text = {
                Column {
                    Text("Resolving download link\n\u201c" + rt.name + "\u201d")
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().height(300.dp)) {
                        AndroidView(
                            factory = { rs.webView },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { cancelResolver() }) { Text("Cancel") }
            },
        )
    }

}

// ---------- file helpers ----------

private fun hsSanitize(s: String): String =
    s.replace(Regex("[^A-Za-z0-9 .'-]"), "").trim()

private fun hsRegionSuffix(t: HsTitle): String = when (t.region.lowercase()) {
    "japan" -> " (Japan)"
    "china", "korea", "taiwan" -> " (" + t.region + ")"
    else -> ""
}

private fun hsBaseName(t: HsTitle): String =
    hsSanitize(t.name) + hsRegionSuffix(t)

private fun findInstalledByName(dir: File, base: String): File? =
    dir.listFiles()?.firstOrNull { it.nameWithoutExtension.equals(base, true) }

/** True when the file starts with a real CIA header (small LE header size). */
private fun looksLikeCia(file: File): Boolean {
    if (file.length() < 16) return false
    val m = ByteArray(4)
    val read = file.inputStream().use { input ->
        var r = 0
        while (r < m.size) {
            val n = input.read(m, r, m.size - r)
            if (n < 0) break
            r += n
        }
        r
    }
    if (read < m.size) return false
    val headerSize = (m[0].toInt() and 0xFF) or ((m[1].toInt() and 0xFF) shl 8) or
        ((m[2].toInt() and 0xFF) shl 16) or ((m[3].toInt() and 0xFF) shl 24)
    return headerSize in 0x200..0x100_0000
}

/** Downloads a CIA (or archive) from a resolved hShop CDN link. */
private fun downloadHsCi(
    context: Context, romsRoot: File, title: HsTitle, link: String,
    onPhase: (String, Float) -> Unit,
): DownloadOutcome {
    try {
        val targetDir = File(romsRoot, "n3ds").apply { mkdirs() }
        val base = hsBaseName(title)
        val existing = findInstalledByName(targetDir, base)
        if (existing != null) {
            val ext = existing.extension.lowercase()
            if (ext == "3ds") {
                onPhase("Done", 1f)
                return DownloadOutcome.Success(existing, needsAzaharInstall = false)
            }
            if (looksLikeCia(existing)) {
                // Legacy CIA on disk: convert it in place so Cocoon/ES-DE
                // can launch it too (ES-DE hands .cia paths to Azahar via a
                // content URI the native loader rejects).
                onPhase("Converting", 0f)
                val converted = DownloadManager(context).convertCiaTo3ds(existing) { _, pct ->
                    onPhase("Converting", pct / 100f)
                }
                onPhase("Done", 1f)
                converted.onFailure { t ->
                    android.util.Log.e("ThorStore", "in-place conversion failed for ${existing.name}", t)
                }
                return converted
                    .map { DownloadOutcome.Success(it, needsAzaharInstall = false) }
                    .getOrElse { DownloadOutcome.Success(existing, needsAzaharInstall = true) }
            }
            // Garbage placeholder (e.g. an HTML error page saved as .cia) —
            // remove it and download for real.
            existing.delete()
        }
        // hShop token links ("/content/19?token=...") carry no extension;
        // everything in the games categories is a CIA.
        val urlExt = link.substringBefore('?').substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        val ext = if (urlExt in setOf("cia", "3ds", "7z", "zip")) urlExt else "cia"
        val staging = File(romsRoot, ".downloads").apply { mkdirs() }
        val part = File(staging, base + "." + ext + ".part")
        val req = Request.Builder().url(link).build()
        OkHttpClient().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return DownloadOutcome.Error("HTTP " + resp.code)
            val body = resp.body ?: return DownloadOutcome.Error("Empty body")
            val total = body.contentLength()
            FileOutputStream(part).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L; var last = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 250) { last = now
                            onPhase("Downloading",
                                if (total > 0) done.toFloat() / total else -1f) }
                    }
                }
            }
        }
        return finishHsDownload(context, targetDir, staging, part, base, ext, onPhase)
    } catch (t: Throwable) {
        return DownloadOutcome.Error(t.message ?: t.javaClass.simpleName)
    }
}

/** Moves a finished download into place, unpacking archives if needed. */
private fun finishHsDownload(
    context: Context, targetDir: File, staging: File, part: File, base: String, ext: String,
    onPhase: (String, Float) -> Unit,
): DownloadOutcome {
    try {
        val final: File
        if (ext == "cia" || ext == "3ds") {
            // Validate the payload BEFORE promoting it into ROMS/n3ds: hShop
            // can hand back an error page or truncated body that still saves
            // fine, producing a ".cia" Azahar calls invalid.
            if (ext == "cia" && !looksLikeCia(part)) {
                part.delete()
                return DownloadOutcome.Error(
                    "hShop sent a broken file (not a valid CIA) \u2014 try again"
                )
            }
            final = File(targetDir, base + "." + ext)
            if (!part.renameTo(final)) { part.copyTo(final, overwrite = true); part.delete() }
        } else {
            onPhase("Extracting", 0.5f)
            val rom = extractFirstRom(part, staging, base)
                ?: return DownloadOutcome.Error("No CIA found inside the archive")
            final = File(targetDir, rom.name)
            if (!rom.renameTo(final)) { rom.copyTo(final, overwrite = true); rom.delete() }
            part.delete()
        }
        // Convert CIA -> .3ds so the game is launchable from BOTH Azahar and
        // Cocoon/ES-DE (ES-DE's content-URI launch path chokes on .cia).
        // The converter deletes the .cia on success; on failure we keep it
        // (AzaharPlus 2127.1+ can still boot a .cia from the folder).
        if (final.extension.equals("cia", true)) {
            onPhase("Converting", 0f)
            val converted = DownloadManager(context).convertCiaTo3ds(final) { stage, pct ->
                onPhase("Converting: $stage", pct / 100f)
            }
            converted.onSuccess { f ->
                onPhase("Done", 1f)
                return DownloadOutcome.Success(f, needsAzaharInstall = false)
            }
            converted.onFailure { t ->
                android.util.Log.e("ThorStore", "post-download conversion failed for ${final.name}", t)
            }
        }
        onPhase("Done", 1f)
        return DownloadOutcome.Success(final, needsAzaharInstall = final.extension.equals("cia", true))
    } catch (t: Throwable) {
        return DownloadOutcome.Error(t.message ?: t.javaClass.simpleName)
    }
}

/** Unpacks the first .cia entry of an hShop archive into staging. */
private fun extractFirstRom(archive: File, staging: File, base: String): File? {
    val outDir = File(staging, "hs-" + base.hashCode()).apply { mkdirs() }
    if (archive.name.endsWith(".7z")) {
        SevenZFile(archive).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name.endsWith(".cia", true)) {
                    val out = File(outDir, e.name)
                    FileOutputStream(out).use { fos ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = z.read(buf); if (n <= 0) break
                            fos.write(buf, 0, n)
                        }
                    }
                    return out
                }
                e = z.nextEntry
            }
        }
    } else {
        ZipFile(archive).use { zip ->
            for (e in zip.entries()) {
                if (!e.isDirectory && e.name.endsWith(".cia", true)) {
                    val out = File(outDir, e.name)
                    zip.getInputStream(e).use { i ->
                        FileOutputStream(out).use { fo -> i.copyTo(fo) }
                    }
                    return out
                }
            }
        }
    }
    return null
}

// ---------- row + chip + store card ----------

@Composable
private fun HsTitleRow(
    title: HsTitle,
    state: DownloadUiState?,
    installed: Boolean,
    onGet: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = HsShopApi.iconUrl(title.id),
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(title.region)
                        if (title.sizeText.isNotBlank())
                            append(" \u00b7 ").append(title.sizeText)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                state is DownloadUiState.Progress -> Column(
                    horizontalAlignment = Alignment.End) {
                    Text(state.phase, style = MaterialTheme.typography.labelSmall)
                    if (state.fraction >= 0f)
                        LinearProgressIndicator(
                            progress = { state.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.width(64.dp),
                        )
                    else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                installed -> Text(
                    "\u2713 Installed",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(8.dp),
                )
                state is DownloadUiState.Failed -> Column(
                    horizontalAlignment = Alignment.End) {
                    Text(
                        "Failed", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        state.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = onGet) { Text("Retry") }
                }
                else -> Button(onClick = onGet) { Text("Get") }
            }
        }
    }
}

@Composable
private fun RegionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Grid card on the home screen that opens the live hShop store. */
@Composable
fun HsShopCard(onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
                .copy(alpha = 0.35f),
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                HS_SYSTEM_NAME,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "live store \u00b7 search, download CIAs",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "installs into ROMS/n3ds",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
