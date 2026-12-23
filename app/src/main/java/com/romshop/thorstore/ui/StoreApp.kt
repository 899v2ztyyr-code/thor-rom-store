package com.romshop.thorstore.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.romshop.thorstore.catalog.Catalog
import com.romshop.thorstore.catalog.CatalogRepository
import com.romshop.thorstore.catalog.SystemEntry
import com.romshop.thorstore.storage.StorageLocator
import com.romshop.thorstore.ui.theme.ThorRomStoreTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreApp() {
    val context = LocalContext.current
    var hasPermission by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var romsRoot by remember { mutableStateOf<File?>(null) }
    var catalog by remember { mutableStateOf<Catalog?>(null) }
    var selectedSystem by remember { mutableStateOf<SystemEntry?>(null) }
    val scope = rememberCoroutineScope()

    var refreshing by remember { mutableStateOf(false) }
    var refreshNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        catalog = withContext(Dispatchers.IO) { CatalogRepository.load(context) }
        romsRoot = withContext(Dispatchers.IO) { StorageLocator.findRomsRoot() }
        // Background catalog refresh: only once a day, never blocks the UI.
        val last = CatalogRepository.lastChecked(context)
        if (System.currentTimeMillis() - last > 24 * 60 * 60 * 1000L) {
            refreshing = true
            val fresh = withContext(Dispatchers.IO) {
                val r = CatalogRepository.refresh(context)
                CatalogRepository.markChecked(context)
                r
            }
            refreshing = false
            if (fresh.version > (catalog?.version ?: 0)) {
                catalog = fresh
                refreshNote = "Catalog updated to " + fresh.updatedAt
            }
        }
    }

    // Re-check permission / storage when returning from system settings
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = Environment.isExternalStorageManager()
                hasPermission = granted
                if (granted && romsRoot == null) {
                    scope.launch {
                        romsRoot = withContext(Dispatchers.IO) { StorageLocator.findRomsRoot() }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    ThorRomStoreTheme {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(selectedSystem?.name ?: "Thor ROM Store") },
                    navigationIcon = {
                        if (selectedSystem != null) {
                            IconButton(onClick = { selectedSystem = null }) {
                                Text("\u2190", style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.primary,
                        navigationIconContentColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            },
        ) { padding ->
            Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                val root = romsRoot
                val cat = catalog
                when {
                    !hasPermission -> PermissionScreen(onGrant = { openAppStorageSettings(context) })
                    root == null -> NoStorageScreen()
                    cat == null -> LoadingScreen()
                    selectedSystem == null -> SystemGridScreen(
                        catalog = cat,
                        romsRoot = root,
                        refreshing = refreshing,
                        refreshNote = refreshNote,
                        onSelect = { selectedSystem = it },
                    )
                    selectedSystem!!.id == "hshop3ds" ->
                        HsShopScreen(romsRoot = root, context = context)
                    else -> SystemDetailScreen(
                        system = selectedSystem!!,
                        romsRoot = root,
                        context = context,
                    )
                }
            }
        }
    }
}

private fun openAppStorageSettings(context: Context) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + context.packageName),
            )
        )
    } catch (t: Throwable) {
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        } catch (t2: Throwable) {
            // Nothing else we can do
        }
    }
}
