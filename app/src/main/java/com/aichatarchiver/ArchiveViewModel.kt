package com.aichatarchiver

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ArchiveState(
    val linkText: String = "",
    val archive: Archive? = null,
    val matchedWords: List<String> = emptyList(),
    val busy: Boolean = false,
    val notice: String? = null,
    val error: Boolean = false,
    val repository: String = "",
    val hasToken: Boolean = false,
    val importSettings: ImportSettings = ImportSettings(),
    val browserImportLink: ShareLink? = null
)

class ArchiveViewModel(application: Application, private val savedState: SavedStateHandle) : AndroidViewModel(application) {
    private val restoredBrowserLink = savedState.get<String>("browserShare")?.let(ShareLink::from)
    private val repository = ArchiveRepository()
    private val tokens = TokenStore(application)
    private val savedDocuments = application.getSharedPreferences("saved_documents", Context.MODE_PRIVATE)
    private val importPreferences = application.getSharedPreferences("import_settings", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(ArchiveState(
        linkText = restoredBrowserLink?.uri?.toString().orEmpty(),
        browserImportLink = restoredBrowserLink,
        repository = tokens.repository(),
        hasToken = tokens.hasToken(),
        importSettings = ImportSettings(
            importPreferences.getInt("response_limit", ImportSettings.DEFAULT_LIMIT),
            importPreferences.getInt("read_timeout", ImportSettings.DEFAULT_TIMEOUT),
            importPreferences.getString("forbidden_words", "").orEmpty()
        )
    ))
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var pendingExport: Archive? = null

    fun editLink(text: String) {
        savedState.remove<String>("browserShare")
        mutableState.update { it.copy(linkText = text, browserImportLink = null) }
    }

    fun import(text: String = state.value.linkText) {
        operation?.cancel()
        savedState.remove<String>("browserShare")
        val link = ShareLink.from(text)
        mutableState.update { it.copy(linkText = link?.uri?.toString() ?: text, archive = null, matchedWords = emptyList(), busy = false, browserImportLink = null) }
        if (link == null) {
            show(
                if (text.isBlank()) "Paylaşımda bağlantı bulunamadı. Sohbetin paylaşım bağlantısını kopyalayıp yapıştırın."
                else "Herkese açık sohbet paylaşım bağlantısı girin. Desteklenenler: ${Provider.supportedNames}.",
                error = true
            )
            return
        }
        val settings = state.value.importSettings
        runOperation {
            try {
                val archive = withContext(Dispatchers.IO) { repository.import(link, settings) }
                displayArchive(archive)
            } catch (failure: BrowserImportRequired) {
                savedState["browserShare"] = link.uri.toString()
                mutableState.update {
                    it.copy(browserImportLink = link, notice = failure.message, error = true)
                }
            }
        }
    }

    fun importBrowserText(title: String, text: String) {
        val link = state.value.browserImportLink ?: return
        if (text.isBlank() || ShareLink.from(text.trim())?.uri?.toString() == text.trim()) {
            show("Sohbetin bağlantısı yerine tarayıcıda görünen sohbet metnini yapıştırın.", error = true)
            return
        }
        runOperation {
            val archive = withContext(Dispatchers.Default) { browserTextArchive(link, title, text) }
            displayArchive(archive, "Tarayıcıdan kopyalanan metin içe aktarıldı.")
        }
    }

    internal fun importSnapshotClip(clip: BrowserClip?) = importSnapshot { link, limit ->
        if (clip == null) throw ArchiveException("Pano boş veya okunamadı. Kaynağı kopyalayın veya JSON dosyasını seçin.")
        BrowserImport.checkSize(clip.text, limit)
        clip.html?.let { BrowserImport.checkSize(it, limit) }
        clip.snapshotText(link)
    }

    fun importSnapshotFile(uri: Uri, selectedFor: String?) {
        if (state.value.browserImportLink?.uri?.toString() != selectedFor) return
        importSnapshot { _, limit ->
            if (uri.scheme != "content") throw ArchiveException("Telefondaki JSON dosyasını dosya seçiciden seçin.")
            val resolver = getApplication<Application>().contentResolver
            resolver.openInputStream(uri)?.use { BrowserImport.readSource(it, limit) }
                ?: throw ArchiveException("Seçilen dosya okunamadı.")
        }
    }

    private fun importSnapshot(read: (ShareLink, Int) -> String) {
        val link = state.value.browserImportLink ?: return
        val limit = state.value.importSettings.responseLimitBytes
        runOperation {
            val archive = withContext(Dispatchers.IO) { BrowserImport.snapshot(link, read(link, limit)) }
            displayArchive(archive, "Claude sohbeti Markdown olarak içe aktarıldı.")
        }
    }

    private suspend fun displayArchive(imported: Archive, notice: String? = null) {
        val settings = state.value.importSettings
        val archive = withContext(Dispatchers.IO) { ArchiveImages.capture(imported, settings) }
        val matches = withContext(Dispatchers.Default) { settings.matchingForbiddenWords(archive.markdown) }
        savedState.remove<String>("browserShare")
        mutableState.update {
            it.copy(archive = archive, matchedWords = matches, browserImportLink = null, notice = notice, error = false)
        }
    }

    fun browserOpenFailed() {
        show("Tarayıcı açılamadı. Paylaşım bağlantısını telefondaki tarayıcıda açın.", error = true)
    }

    fun saveImportSettings(settings: ImportSettings) {
        val previous = state.value
        importPreferences.edit()
            .putInt("response_limit", settings.responseLimitMb)
            .putInt("read_timeout", settings.readTimeoutSeconds)
            .putString("forbidden_words", settings.forbiddenWords)
            .apply()
        mutableState.update { it.copy(importSettings = settings) }
        val archive = previous.archive
        if (archive != null && previous.importSettings.forbiddenWords != settings.forbiddenWords) {
            runOperation { displayArchive(archive, "İçe aktarma ayarları kaydedildi.") }
        } else {
            show("İçe aktarma ayarları kaydedildi.")
        }
    }

    fun prepareExport(): String? {
        val archive = state.value.archive ?: return null
        val saved = savedDocuments.getString(archive.legacyFilename, null)
        if (saved != null) {
            writeDocument(archive, Uri.parse(saved), existing = true)
            return null
        }
        pendingExport = archive
        return archive.filename
    }

    fun export(uri: Uri?) {
        val archive = pendingExport
        pendingExport = null
        if (uri == null) return
        if (archive == null) {
            show("Kaydedilecek sohbeti yeniden içe aktarın.", error = true)
            return
        }
        writeDocument(archive, uri, existing = false)
    }

    private fun writeDocument(archive: Archive, uri: Uri, existing: Boolean) = runOperation {
        val updated = withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            try {
                resolver.openOutputStream(uri, "wt")?.use { archive.writeLocal(it) }
                    ?: throw ArchiveException("Dosya açılamadı.")
            } catch (_: Exception) {
                if (existing) savedDocuments.edit().remove(archive.legacyFilename).apply()
                return@withContext false
            }
            if (!existing) {
                runCatching {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    savedDocuments.edit().putString(archive.legacyFilename, uri.toString()).apply()
                }
            }
            true
        }
        when {
            updated && existing -> show("Markdown dosyası güncellendi.")
            updated -> show("Markdown dosyası kaydedildi.")
            existing -> show("Önceki dosya güncellenemedi. Yeni bir konum seçmek için tekrar kaydedin.", error = true)
            else -> show("Markdown dosyası kaydedilemedi.", error = true)
        }
    }

    fun saveSettings(repo: String, token: String) = runOperation {
        withContext(Dispatchers.IO) { tokens.save(repo, token) }
        mutableState.update { it.copy(repository = tokens.repository(), hasToken = tokens.hasToken()) }
        show("GitHub ayarları kaydedildi.")
    }

    fun clearToken() = runOperation {
        withContext(Dispatchers.IO) { tokens.clear() }
        mutableState.update { it.copy(hasToken = false) }
        show("GitHub erişim anahtarı silindi.")
    }

    fun upload() {
        val archive = state.value.archive ?: return
        val repo = state.value.repository
        runOperation {
            val path = withContext(Dispatchers.IO) {
                val token = runCatching { tokens.token() }.getOrElse {
                    throw ArchiveException("GitHub erişim anahtarı okunamadı. Anahtarı ayarlardan yeniden girin.")
                } ?: throw ArchiveException("GitHub ayarlarından bir erişim anahtarı girin.")
                repository.upload(archive, GitHubTarget(repo, token))
            }
            show("GitHub dosyası kaydedildi: $path")
        }
    }

    private fun runOperation(action: suspend () -> Unit) {
        mutableState.update { it.copy(busy = true, notice = null) }
        operation = viewModelScope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: ArchiveException) {
                show(failure.message.orEmpty(), error = true)
            } catch (_: Exception) {
                show("İşlem tamamlanamadı. Lütfen tekrar deneyin.", error = true)
            } finally {
                if (kotlin.coroutines.coroutineContext[Job]?.isCancelled == false) {
                    mutableState.update { it.copy(busy = false) }
                }
            }
        }
    }

    private fun show(text: String, error: Boolean = false) {
        mutableState.update { it.copy(notice = text, error = error) }
    }
}
