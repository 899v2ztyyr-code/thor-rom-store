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
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var showPicker by remember { mutableStateOf(false) }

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
                val set = dir.listFiles()
                    ?.filter { it.isFile }
                    ?.map { it.nameWithoutExtension.lowercase() }
                    ?.toSet() ?: emptySet()
                titles?.forEach { t ->
                    installed[t.id] = set.contains(hsBaseName(t).lowercase())
                }
            }
        }
    }

    fun onLaunch(title: HsTitle) {
        val base = hsBaseName(title)
        val files = File(romsRoot, "n3ds").listFiles()
            ?.filter { it.isFile && it.nameWithoutExtension.equals(base, ignoreCase = true) }
            ?: return
        android.util.Log.d("ThorStore", "onLaunch '${title.name}' base='$base' matches=${files.map { it.name }}")

        fun launchIt(file: File) {
            android.util.Log.d("ThorStore", "launchIt ${file.name} (${file.length()} bytes)")
            pendingFile = file
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val mime = context.contentResolver.getType(uri)
            val saved = EmulatorPrefs.get(context, "hshop3ds")
            val ok = saved != null && EmulatorLauncher.launchFile(context, saved, file)
            android.util.Log.d("ThorStore", "launchIt saved='$saved' launched=$ok")
            if (saved == null || !ok) {
                showPicker = true
            }
        }

        // Prefer a bootable file (.3ds etc.) over an unconverted .cia.
        val bootable = files.firstOrNull { !it.extension.equals("cia", ignoreCase = true) }
        if (bootable != null) {
            launchIt(bootable)
            return
        }
        // Only an unconverted CIA is on disk (e.g. downloaded before the converter
        // existed) — convert it now, then launch the result.
        val cia = files.first()
        android.util.Log.d("ThorStore", "onLaunch: only CIA on disk (${cia.name}) — converting")
        states[title.id] = DownloadUiState.Progress("Converting CIA", 0f)
        scope.launch {
            val conv = withContext(Dispatchers.IO) {
                DownloadManager(context).convertCiaTo3ds(cia) { _, pct ->
                    states[title.id] = DownloadUiState.Progress("Converting CIA", pct / 100f)
                }
            }
            android.util.Log.d("ThorStore", "onLaunch: conversion result=${conv.isSuccess} ${conv.exceptionOrNull()?.message ?: ""}")
            conv.fold(
                onSuccess = { f ->
                    if (f != cia) cia.delete()
                    states.remove(title.id)
                    launchIt(f)
                },
                onFailure = {
                    states[title.id] = DownloadUiState.Failed("CIA conversion failed: ${it.message}")
                },
            )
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
                    downloadHsCi(romsRoot, title, link, DownloadManager(context)) { phase, frac ->
                        states[title.id] = DownloadUiState.Progress(phase, frac)
                    }
                }
                when (res) {
                    is DownloadResult.Success -> {
                        states.remove(title.id); refreshInstalled()
                    }
                    is DownloadResult.Error ->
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
                        onPlay = { onLaunch(t) },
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

    val pf = pendingFile
    if (showPicker && pf != null) {
        val apps = remember(pf) {
            EmulatorLauncher.listEmulatorApps(context)
                .filter { it.pkg != context.packageName }
        }
        AlertDialog(
            onDismissRequest = { showPicker = false; pendingFile = null },
            title = { Text("Open with") },
            text = {
                Column {
                    apps.forEach { app ->
                        TextButton(onClick = {
                            showPicker = false
                            EmulatorPrefs.set(context, HS_SYSTEM_ID, app.pkg)
                            EmulatorLauncher.launchFile(context, app.pkg, pf)
                        }) { Text(app.label) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false; pendingFile = null }) {
                    Text("Cancel")
                }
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

/** Downloads a CIA (or archive) from a resolved hShop CDN link. */
private fun downloadHsCi(
    romsRoot: File, title: HsTitle, link: String, dm: DownloadManager,
    onPhase: (String, Float) -> Unit,
): DownloadResult {
    try {
        val targetDir = File(romsRoot, "n3ds").apply { mkdirs() }
        val base = hsBaseName(title)
        val existing = findInstalledByName(targetDir, base)
        if (existing != null && !existing.extension.equals("cia", true)) {
            onPhase("Done", 1f); return DownloadResult.Success(existing)
        }
        if (existing != null) {
            // A stale unconverted CIA is on disk — convert it instead of re-downloading.
            onPhase("Converting CIA", 0f)
            return dm.convertCiaTo3ds(existing) { _, pct -> onPhase("Converting CIA", pct / 100f) }
                .fold(
                    onSuccess = { f -> existing.delete(); onPhase("Done", 1f); DownloadResult.Success(f) },
                    onFailure = { DownloadResult.Error("CIA conversion failed: ${it.message}") },
                )
        }
        // hShop token links ("/content/19?token=...") carry no extension;
        // everything in the games categories is a CIA.
        val urlExt = link.substringBefore('?').substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        val ext = if (urlExt in setOf("cia", "3ds", "7z", "zip")) urlExt else "cia"
        val staging = File(romsRoot, ".downloads").apply { mkdirs() }
        val part = File(staging, base + "." + ext + ".part")
        val req = Request.Builder().url(link).build()
        OkHttpClient().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return DownloadResult.Error("HTTP " + resp.code)
            val body = resp.body ?: return DownloadResult.Error("Empty body")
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
        return finishHsDownload(targetDir, staging, part, base, ext, dm, onPhase)
    } catch (t: Throwable) {
        return DownloadResult.Error(t.message ?: t.javaClass.simpleName)
    }
}

/** Moves a finished download into place, unpacking archives and converting CIAs if needed. */
private fun finishHsDownload(
    targetDir: File, staging: File, part: File, base: String, ext: String,
    dm: DownloadManager,
    onPhase: (String, Float) -> Unit,
): DownloadResult {
    try {
        if (ext == "cia" || ext == "3ds") {
            val final = File(targetDir, base + "." + ext)
            if (!part.renameTo(final)) { part.copyTo(final, overwrite = true); part.delete() }
            if (ext == "3ds") {
                onPhase("Done", 1f)
                return DownloadResult.Success(final)
            }
            onPhase("Converting CIA", 0f)
            return dm.convertCiaTo3ds(final) { _, pct -> onPhase("Converting CIA", pct / 100f) }
                .fold(
                    onSuccess = { f -> final.delete(); onPhase("Done", 1f); DownloadResult.Success(f) },
                    onFailure = { DownloadResult.Error("CIA conversion failed: ${it.message}") },
                )
        }
        onPhase("Extracting", 0.5f)
        val rom = extractFirstRom(part, staging, base)
            ?: return DownloadResult.Error("No CIA found inside the archive")
        val final = File(targetDir, rom.name)
        if (!rom.renameTo(final)) { rom.copyTo(final, overwrite = true); rom.delete() }
        part.delete()
        onPhase("Converting CIA", 0f)
        return dm.convertCiaTo3ds(final) { _, pct -> onPhase("Converting CIA", pct / 100f) }
            .fold(
                onSuccess = { f -> final.delete(); onPhase("Done", 1f); DownloadResult.Success(f) },
                onFailure = { DownloadResult.Error("CIA conversion failed: ${it.message}") },
            )
    } catch (t: Throwable) {
        return DownloadResult.Error(t.message ?: t.javaClass.simpleName)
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
    onPlay: () -> Unit,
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
                installed -> Button(onClick = onPlay) { Text("Play") }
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
