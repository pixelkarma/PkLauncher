package com.pixelkarma.pklauncher

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private enum class Filter(val label: String) { ALL("All apps"), INSTALLED("Installed"), UPDATES("Updates") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherScreen(
    model: CatalogModel,
    onOpen: (CatalogApp) -> Unit,
    onInstall: (AppEntry) -> Unit,
    onNotifications: (Boolean) -> Unit,
) {
    val state by model.state.collectAsState()
    val launcherPackage = LocalContext.current.packageName
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val catalogScrollState = rememberLazyListState()
    BackHandler(enabled = settingsOpen) { settingsOpen = false }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val notice = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(notice)
        model.message(null)
    }

    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFFA7D4BA), onPrimary = Color(0xFF13372A),
            primaryContainer = Color(0xFF254D3C), onPrimaryContainer = Color(0xFFC2F0D4),
            background = Color(0xFF141917), surface = Color(0xFF141917),
            surfaceContainerLow = Color(0xFF1D2420), onSurface = Color(0xFFE3E9E4),
            onSurfaceVariant = Color(0xFFB9C9BF),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF386650), onPrimary = Color.White,
            primaryContainer = Color(0xFFCCEBD7), onPrimaryContainer = Color(0xFF173B2A),
            background = Color(0xFFF6F8F3), surface = Color(0xFFF6F8F3),
            surfaceContainerLow = Color(0xFFF0F5ED), onSurface = Color(0xFF17211B),
            onSurfaceVariant = Color(0xFF405347),
        )
    }

    MaterialTheme(colorScheme = colors) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text(if (settingsOpen) "Settings" else "PkLauncher", fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        if (settingsOpen) {
                            TextButton(onClick = { settingsOpen = false }) { Text("Back") }
                        } else {
                            TextButton(onClick = model::refresh, enabled = !state.refreshing) {
                                Text("Refresh")
                            }
                        }
                    },
                    actions = {
                        if (!settingsOpen) {
                            TextButton(onClick = { settingsOpen = true }) { Text("Settings") }
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { insets ->
            if (settingsOpen) {
                SettingsScreen(
                    notifications = state.notifications,
                    onNotifications = onNotifications,
                    modifier = Modifier.padding(insets),
                )
                return@Scaffold
            }
            val updates = state.entries.count { it.hasUpdate }
            val installed = state.entries.count { it.installed != null }
            val entries = when (filter) {
                Filter.ALL -> state.entries
                Filter.INSTALLED -> state.entries.filter { it.installed != null }
                Filter.UPDATES -> state.entries.filter { it.hasUpdate }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(insets),
                state = catalogScrollState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                            .background(colors.primaryContainer).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Your apps", style = MaterialTheme.typography.headlineMedium,
                            color = colors.onPrimaryContainer)
                        Text(
                            if (state.refreshing) "Checking the catalog and releases…"
                            else "$installed installed · $updates ${if (updates == 1) "update" else "updates"} available",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
                if (state.refreshing) {
                    item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Filter.entries.forEach { option ->
                            FilterChip(selected = filter == option, onClick = { filter = option },
                                label = { Text(option.label) })
                        }
                    }
                }
                state.catalogIssue?.let { issue ->
                    item { Text(issue, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                }
                if (entries.isEmpty() && !state.refreshing) {
                    item {
                        Text(when (filter) {
                            Filter.ALL -> "The catalog is empty."
                            Filter.INSTALLED -> "No catalog apps are installed in this profile."
                            Filter.UPDATES -> if (state.entries.any { it.issue != null }) {
                                "No updates found. Some releases could not be checked."
                            } else "No updates available."
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(entries, key = { it.app.packageId }) { entry ->
                    val icon by produceState<Bitmap?>(null, entry.app.icon) {
                        value = model.repository.icon(entry.app)
                    }
                    AppCard(
                        entry, icon, state.progress[entry.app.packageId],
                        onOpen = if (entry.app.packageId == launcherPackage) null else {
                            { onOpen(entry.app) }
                        },
                        onDownload = { model.download(entry) },
                        onInstall = { onInstall(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    notifications: Boolean,
    onNotifications: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ListItem(
            headlineContent = { Text("Update alerts") },
            supportingContent = { Text("Notify me when installed apps have updates.") },
            trailingContent = { Switch(checked = notifications, onCheckedChange = null) },
            modifier = Modifier.toggleable(
                value = notifications,
                role = Role.Switch,
                onValueChange = onNotifications,
            ),
        )
    }
}

@Composable
private fun AppCard(
    entry: AppEntry,
    icon: Bitmap?,
    progress: Float?,
    onOpen: (() -> Unit)?,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
) {
    val installed = entry.installed
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(15.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (icon == null) {
                        Text(entry.app.name.take(1), style = MaterialTheme.typography.titleLarge)
                    } else {
                        Image(icon.asImageBitmap(), contentDescription = null,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(entry.app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        if (installed != null && onOpen != null) {
                            OutlinedButton(
                                onClick = onOpen,
                                modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 28.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp),
                            ) {
                                Text("Open", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    Text(entry.app.description, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val release = entry.release
            val versionText = when {
                installed != null && entry.hasUpdate -> "Installed ${installed.versionName} · Update ${release?.versionName}"
                installed != null -> "Installed ${installed.versionName ?: installed.longVersionCode}"
                release != null -> "Available ${release.versionName}"
                else -> "Not installed"
            }
            Text(versionText, style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
            entry.issue?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (progress != null) {
                if (progress >= 0f) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (progress < 0f || progress >= 1f) "Verifying APK…"
                else "Downloading ${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            }
            if (entry.canDownload) {
                Button(
                    onClick = if (entry.ready) onInstall else onDownload,
                    enabled = progress == null,
                    modifier = Modifier.align(Alignment.End),
                ) { Text(if (entry.ready) "Install" else "Download") }
            }
        }
    }
}
