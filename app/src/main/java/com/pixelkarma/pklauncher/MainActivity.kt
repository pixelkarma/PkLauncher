package com.pixelkarma.pklauncher

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: CatalogModel by viewModels()
    private val install = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.refreshInstalled()
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setNotifications(granted)
        if (!granted) model.message("Android notification permission is off.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LauncherScreen(
                model = model,
                onOpen = { app ->
                    val intent = packageManager.getLaunchIntentForPackage(app.packageId)
                    if (intent != null) startActivity(intent) else model.message("This app cannot be opened.")
                },
                onInstall = { entry ->
                    model.prepareInstall(entry) { apk ->
                        val uri = FileProvider.getUriForFile(this, "$packageName.apk", apk)
                        install.launch(Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                },
                onNotifications = { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= 33) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else model.setNotifications(enabled)
                },
            )
        }
        if (UpdateJob.enabled(this)) UpdateJob.setEnabled(this, true)
    }

    override fun onResume() {
        super.onResume()
        model.refreshInstalled()
    }
}

internal data class CatalogState(
    val entries: List<AppEntry> = emptyList(),
    val refreshing: Boolean = true,
    val progress: Map<String, Float> = emptyMap(),
    val catalogIssue: String? = null,
    val message: String? = null,
    val notifications: Boolean = false,
)

internal class CatalogModel(application: Application) : AndroidViewModel(application) {
    val repository = CatalogRepository(application)
    val state = MutableStateFlow(CatalogState(notifications = UpdateJob.enabled(application)))
    private var refreshJob: Job? = null

    init { refresh() }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            state.update { it.copy(refreshing = true) }
            try {
                val local = repository.localEntries()
                state.update { it.copy(entries = local) }
                val entries = repository.refresh { apps, issue ->
                    state.update { it.copy(entries = apps, catalogIssue = issue) }
                }
                state.update { it.copy(entries = entries.map { entry -> refreshed(entry) }) }
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                state.update { it.copy(catalogIssue = "Couldn't read the app catalog.") }
            } finally {
                state.update { it.copy(refreshing = false) }
            }
        }
    }

    fun refreshInstalled() {
        state.update { it.copy(entries = it.entries.map(::refreshed)) }
    }

    fun download(entry: AppEntry) {
        val release = entry.release ?: return
        runForApp(entry, 0f) {
            var lastPercent = -1
            repository.download(entry.app, release) { progress ->
                val percent = (progress * 100).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    state.update { it.copy(progress = it.progress + (entry.app.packageId to progress)) }
                }
            }
        }
    }

    fun prepareInstall(entry: AppEntry, openInstaller: (java.io.File) -> Unit) {
        val release = entry.release ?: return
        runForApp(entry, -1f) {
            openInstaller(repository.apkForInstall(entry.app, release))
        }
    }

    private fun runForApp(entry: AppEntry, progress: Float, action: suspend () -> Unit) {
        val id = entry.app.packageId
        if (id in state.value.progress) return
        state.update { it.copy(progress = it.progress + (id to progress)) }
        viewModelScope.launch {
            try {
                action()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                message("${entry.app.name} · ${e.message ?: "Action failed"}")
            } finally {
                state.update { it.copy(progress = it.progress - id, entries = it.entries.map(::refreshed)) }
            }
        }
    }

    fun setNotifications(enabled: Boolean) {
        UpdateJob.setEnabled(getApplication(), enabled)
        state.update { it.copy(notifications = enabled) }
    }

    fun message(text: String?) {
        state.update { it.copy(message = text) }
    }

    private fun refreshed(entry: AppEntry) =
        repository.entry(entry.app, entry.release).copy(issue = entry.issue)
}
