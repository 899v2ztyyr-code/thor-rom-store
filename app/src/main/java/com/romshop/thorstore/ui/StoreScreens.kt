package com.romshop.thorstore.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.romshop.thorstore.catalog.Catalog
import com.romshop.thorstore.catalog.GameEntry
import com.romshop.thorstore.catalog.SystemEntry
import com.romshop.thorstore.download.DownloadManager
import com.romshop.thorstore.download.DownloadResult
import com.romshop.thorstore.storage.StorageLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Simple status screens ----------

@Composable
fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Storage access needed", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Thor ROM Store needs \"All files access\" to read and write your ROMS folder " +
                "on the microSD card.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onGrant) { Text("Grant access") }
    }
}

@Composable
fun NoStorageScreen() {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No ROMS folder found", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Insert the microSD card with your ES-DE ROMS folder (the one with a folder per " +
                "system like nds, n3ds, switch), then reopen the app. It scans /storage for the " +
                "ROMS folder automatically.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun LoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

// ---------- System grid ----------

@Composable
fun SystemGridScreen(
    catalog: Catalog,
    romsRoot: File,
    onSelect: (SystemEntry) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Text(
            "Catalog " + catalog.updatedAt + "  -  " + catalog.systems.size + " systems  -  " +
                romsRoot.absolutePath,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(catalog.systems, key = { it.id }) { system ->
                SystemCard(system = system, onClick = { onSelect(system) })
            }
        }
    }
}

@Composable
private fun SystemCard(system: SystemEntry, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                system.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                system.games.size.toString() + " in catalog",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "ROMS/" + system.folder,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- System detail / game list ----------

sealed interface DownloadUiState {
    data class Progress(val phase: String, val fraction: Float) : DownloadUiState
    data class Failed(val message: String) : DownloadUiState
}

@Composable
fun SystemDetailScreen(
    system: SystemEntry,
    romsRoot: File,
    context: Context,
) {
    if (system.games.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Nothing here yet", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                system.name + " is not in the catalog yet.\n" +
                    "The full catalog (No-Intro, hShop, Switch sources) lands in the next phase.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    val downloadManager = remember { DownloadManager(context) }
    val downloadStates = remember { mutableStateMapOf<String, DownloadUiState>() }
    val installed = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var showPicker by remember { mutableStateOf(false) }

    LaunchedEffect(system.id) {
        withContext(Dispatchers.IO) {
            val dir = File(romsRoot, system.folder)
            val existing = dir.listFiles()
                ?.map { it.nameWithoutExtension.lowercase() }
                ?.toSet() ?: emptySet()
            for (g in system.games) {
                installed[g.id] = existing.contains(g.fileName.substringBeforeLast('.').lowercase())
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            val savedPkg = EmulatorPrefs.get(context, system.id)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Default emulator: " + (savedPkg?.let { EmulatorLauncher.appLabel(context, it) } ?: "not set"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    pendingFile = null
                    showPicker = true
                }) { Text("Change") }
            }
        }
        items(system.games, key = { it.id }) { game ->
            GameRow(
                game = game,
                state = downloadStates[game.id],
                isInstalled = installed[game.id] == true,
                onDownload = {
                    downloadStates[game.id] = DownloadUiState.Progress("Starting", 0f)
                    scope.launch {
                        val result = downloadManager.download(
                            game = game,
                            systemFolder = system.folder,
                            romsRoot = romsRoot,
                            stagingDir = File(romsRoot, ".downloads"),
                        ) { p ->
                            downloadStates[game.id] = DownloadUiState.Progress(p.phase, p.fraction)
                        }
                        when (result) {
                            is DownloadResult.Success -> {
                                installed[game.id] = true
                                downloadStates.remove(game.id)
                            }
                            is DownloadResult.Error ->
                                downloadStates[game.id] = DownloadUiState.Failed(result.message)
                        }
                    }
                },
                onPlay = {
                    val dir = File(romsRoot, system.folder)
                    val baseName = game.fileName.substringBeforeLast('.')
                    val file = dir.listFiles()?.firstOrNull {
                        it.nameWithoutExtension.equals(baseName, ignoreCase = true)
                    }
                    if (file != null) {
                        pendingFile = file
                        val uri = fileProviderUri(context, file)
                        val mime = context.contentResolver.getType(uri)
                        val saved = EmulatorPrefs.get(context, system.id)
                        if (saved == null || !EmulatorLauncher.launchWith(context, saved, uri, mime)) {
                            showPicker = true
                        }
                    }
                },
            )
        }
    }

    if (showPicker) {
        val apps = remember { EmulatorLauncher.listEmulatorApps(context) }
        AlertDialog(
            onDismissRequest = {
                showPicker = false
                pendingFile = null
            },
            title = { Text(if (pendingFile != null) "Open with" else "Default emulator") },
            text = {
                Column {
                    if (apps.isEmpty()) {
                        Text("No emulator apps detected on this device.")
                    }
                    apps.forEach { app ->
                        TextButton(
                            onClick = {
                                EmulatorPrefs.set(context, system.id, app.pkg)
                                val file = pendingFile
                                showPicker = false
                                pendingFile = null
                                if (file != null) {
                                    val uri = fileProviderUri(context, file)
                                    val mime = context.contentResolver.getType(uri)
                                    if (!EmulatorLauncher.launchWith(context, app.pkg, uri, mime)) {
                                        launchGameChooser(context, file)
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(app.label, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val file = pendingFile
                    showPicker = false
                    pendingFile = null
                    if (file != null) launchGameChooser(context, file)
                }) { Text("Other app...") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPicker = false
                    pendingFile = null
                }) { Text("Cancel") }
            },
        )
    }
}

private fun fileProviderUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)

@Composable
private fun GameRow(
    game: GameEntry,
    state: DownloadUiState?,
    isInstalled: Boolean,
    onDownload: () -> Unit,
    onPlay: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier.padding(12.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(game.title, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        game.region + "  -  " + formatBytes(game.sizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                when {
                    isInstalled -> Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("\u2713", color = MaterialTheme.colorScheme.secondary)
                        Button(onClick = onPlay) { Text("Play") }
                    }
                    state is DownloadUiState.Progress -> Column(
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(state.phase, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { state.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.width(90.dp),
                        )
                    }
                    state is DownloadUiState.Failed -> Column(
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            "Failed",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        TextButton(onClick = onDownload) { Text("Retry") }
                    }
                    else -> Button(onClick = onDownload) { Text("Get") }
                }
            }
            if (state is DownloadUiState.Failed) {
                Text(
                    state.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "?"
    val mb = bytes / 1024.0 / 1024.0
    return if (mb >= 1024) {
        String.format("%.1f GB", mb / 1024)
    } else {
        String.format("%.0f MB", mb)
    }
}

private fun launchGameChooser(context: Context, file: File) {
    try {
        val uri = fileProviderUri(context, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            )
        }
        context.startActivity(Intent.createChooser(intent, file.name))
    } catch (t: Throwable) {
        // No app registered to handle this file type yet
    }
}
