package com.aichatarchiver

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.content.Intent
import android.os.Bundle
import android.text.Html
import android.text.Spanned
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model: ArchiveViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) acceptShare(intent)
        setContent {
            val colors = if (androidx.compose.foundation.isSystemInDarkTheme()) {
                darkColorScheme(primary = Color(0xFFA7D8C4))
            } else {
                lightColorScheme(primary = Color(0xFF236451), secondaryContainer = Color(0xFFD6ECE2))
            }
            MaterialTheme(colorScheme = colors) { ArchiveScreen(model) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptShare(intent)
    }

    private fun acceptShare(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val clip = intent.clipData
            val texts = buildList {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { add(it.toString()) }
                intent.getStringExtra(Intent.EXTRA_HTML_TEXT)?.let { add(it) }
                intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.let { add(it.toString()) }
                if (clip != null) {
                    for (index in 0 until clip.itemCount) {
                        val item = clip.getItemAt(index)
                        item.text?.let { add(it.toString()) }
                        item.htmlText?.let { add(it) }
                        item.uri?.takeIf { it.scheme == "https" }?.let { add(it.toString()) }
                    }
                }
            }
            model.import(texts.joinToString("\n"))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveScreen(model: ArchiveViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val wordWarning = remember(state.matchedWords) {
        state.matchedWords.takeIf { it.isNotEmpty() }
            ?.joinToString(", ", prefix = "Markdown’da yasak kelime bulundu.\n")
    }
    var pasteBrowserText by remember(state.browserImportLink) { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var importSettingsOpen by remember { mutableStateOf(false) }
    var confirmUpload by remember(state.archive) { mutableStateOf(false) }
    var source by remember(state.archive) { mutableStateOf(false) }
    val createMarkdown = remember {
        object : ActivityResultContracts.CreateDocument("text/markdown") {
            override fun createIntent(context: Context, input: String): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }
    val save = rememberLauncherForActivityResult(createMarkdown, model::export)
    var selectedFor by rememberSaveable { mutableStateOf<String?>(null) }
    val openJson = rememberLauncherForActivityResult(remember {
        object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }) { uri ->
        if (uri != null) model.importSnapshotFile(uri, selectedFor)
        selectedFor = null
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("AI Chat Archiver") },
            actions = { TextButton(onClick = { settings = true }, enabled = !state.busy) { Text("GitHub ayarları") } }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedTextField(
                value = state.linkText,
                onValueChange = model::editLink,
                label = { Text("Sohbet paylaşım bağlantısı") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (!state.busy) model.import() }),
                maxLines = 3,
                enabled = !state.busy
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.import() }, enabled = !state.busy && state.linkText.isNotBlank()) {
                    Text("Sohbeti içe aktar")
                }
                TextButton(onClick = { importSettingsOpen = true }, enabled = !state.busy) {
                    Text("İçe aktarma ayarları")
                }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.notice?.let { SelectableNotice(it, state.error) }
            state.browserImportLink?.takeUnless { state.busy }?.let { link ->
                Text("Tam sohbeti Markdown olarak almak için Claude kaynağını açın. Açılan JSON metninin tamamını kopyalayıp buraya dönün.")
                Button(onClick = {
                    openBrowser(context, claudeSnapshotUri(link).toString(), model::browserOpenFailed)
                }) { Text("Claude kaynağını aç") }
                OutlinedButton(onClick = { model.importSnapshotClip(readBrowserClip(context)) }) {
                    Text("Kaynağı panodan al")
                }
                TextButton(onClick = {
                    selectedFor = link.uri.toString()
                    openJson.launch(arrayOf("*/*"))
                }) { Text("İndirilen JSON dosyasını seç") }
                TextButton(onClick = { pasteBrowserText = true }) { Text("Sayfadan seçili metni aktar") }
            }
            val archive = state.archive
            if (archive == null) {
                Text("Sohbet bağlantısını yapıştırın veya Android paylaşım menüsünden AI Chat Archiver’ı seçin.")
            } else {
                wordWarning?.let { SelectableNotice(it, isError = true) }
                if (archive.unavailableImages > 0) {
                    SelectableNotice("${archive.unavailableImages} görsel indirilemedi. Görsellerin bağlantıları Markdown’da saklandı.", isError = true)
                }
                if (archive.mediaMessageCount > 0) {
                    SelectableNotice(mediaArchiveNotice(archive.mediaMessageCount), isError = false)
                }
                if (archive.incomplete) {
                    SelectableNotice("Paylaşım içeriği eksik olabilir. Kaydetmeden önce önizlemeyi kontrol edin.", isError = true)
                }
                Button(
                    onClick = { model.prepareExport()?.let(save::launch) },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Markdown dosyasını kaydet") }
                OutlinedButton(
                    onClick = { if (state.hasToken && state.repository.isNotBlank()) confirmUpload = true else settings = true },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("GitHub’a yükle") }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Markdown önizlemesi", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { source = !source }) { Text(if (source) "Önizle" else "Kaynak") }
                }
                Card(Modifier.fillMaxWidth()) {
                    if (source) {
                        SelectionContainer {
                            Text(remember(archive) { archive.githubMarkdown() }, Modifier.padding(14.dp), fontFamily = FontFamily.Monospace)
                        }
                    } else MarkdownPreview(archive)
                }
            }
        }
    }
    if (settings) {
        GitHubSettings(state, dismiss = { settings = false },
            save = { repo, token ->
                settings = false
                model.saveSettings(repo, token)
            }, clear = {
                settings = false
                model.clearToken()
            })
    }
    val browserLink = state.browserImportLink
    if (pasteBrowserText && browserLink != null) {
        BrowserTextDialog(browserLink, state.importSettings.responseLimitBytes,
            openPage = { openBrowser(context, browserLink.uri.toString(), model::browserOpenFailed) },
            dismiss = { pasteBrowserText = false }) { title, text ->
            model.importBrowserText(title, text)
            pasteBrowserText = false
        }
    }
    if (importSettingsOpen) {
        ImportSettingsDialog(state.importSettings, dismiss = { importSettingsOpen = false }) {
            model.saveImportSettings(it)
            importSettingsOpen = false
        }
    }
    if (confirmUpload) {
        AlertDialog(
            onDismissRequest = { confirmUpload = false },
            title = { Text("GitHub’a yükle") },
            text = {
                val warning = if (state.archive?.incomplete == true) "\n\nPaylaşım içeriği eksik olabilir." else ""
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    wordWarning?.let { SelectableNotice(it, isError = true) }
                    val images = state.archive?.images?.size ?: 0
                    if (images > 0) Text("$images görsel de depoya yüklenecek. Yasak kelime kontrolü yalnızca metni tarar.")
                    Text("Önizlemedeki sohbet, ${state.repository} deposuna Markdown dosyası olarak gönderilecek. Depoya erişebilen kişiler arşivi görebilir.$warning")
                }
            },
            confirmButton = { TextButton(onClick = { confirmUpload = false; model.upload() }) { Text("Yükle") } },
            dismissButton = { TextButton(onClick = { confirmUpload = false }) { Text("Vazgeç") } }
        )
    }
}

private fun openBrowser(context: Context, url: String, failed: () -> Unit) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        context.startActivity(Intent.createChooser(intent, "Tarayıcı seçin"))
    } catch (_: ActivityNotFoundException) {
        failed()
    }
}

private fun readBrowserClip(context: Context): BrowserClip? {
    val manager = context.getSystemService(ClipboardManager::class.java)
    val item = try {
        manager.primaryClip?.let { if (it.itemCount > 0) it.getItemAt(0) else null }
    } catch (_: SecurityException) {
        null
    } ?: return null
    val text = item.text
    val html = item.htmlText ?: (text as? Spanned)?.takeIf {
        it.getSpans(0, it.length, android.text.style.CharacterStyle::class.java).isNotEmpty() ||
            it.getSpans(0, it.length, android.text.style.ParagraphStyle::class.java).isNotEmpty()
    }?.let { Html.toHtml(it, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE) }
    if (text.isNullOrBlank() && html.isNullOrBlank()) return null
    return BrowserClip(text?.toString().orEmpty(), html)
}

@Composable
private fun BrowserTextDialog(
    link: ShareLink, limit: Int, openPage: () -> Unit, dismiss: () -> Unit, importText: (String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Sayfadan seçili metni aktar") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Sohbetten istediğiniz bölümü kopyalayıp Biçimli yapıştır’a dokunun.")
                TextButton(onClick = openPage) { Text("Tarayıcıda aç") }
                OutlinedButton(enabled = !reading, onClick = {
                    val clip = readBrowserClip(context)
                    if (clip == null) {
                        notice = "Pano boş veya okunamadı. Tarayıcıdan sohbet metnini kopyalayın."
                    } else {
                        reading = true
                        scope.launch {
                            try {
                                val formatted = withContext(Dispatchers.Default) {
                                    BrowserImport.checkSize(clip.text, limit)
                                    clip.html?.let { BrowserImport.checkSize(it, limit) }
                                    clip.markdown(link)
                                }
                                text = formatted ?: clip.text
                                notice = if (formatted != null) "Biçimli içerik Markdown’a dönüştürüldü."
                                    else "Tarayıcı yalnızca düz metin verdi. Tüm biçimleri korumak için Claude kaynağını açın."
                            } catch (failure: ArchiveException) {
                                notice = failure.message
                            } finally {
                                reading = false
                            }
                        }
                    }
                }) { Text("Biçimli yapıştır") }
                notice?.let { SelectableNotice(it, isError = false) }
                OutlinedTextField(
                    title, { title = it }, label = { Text("Sohbet başlığı (isteğe bağlı)") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                OutlinedTextField(
                    text, { text = it }, label = { Text("Sohbet metni") },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 7, enabled = !reading
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { importText(title, text) }, enabled = !reading && text.isNotBlank()) { Text("Önizle") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Vazgeç") } }
    )
}

@Composable
private fun SelectableNotice(message: String, isError: Boolean) {
    SelectionContainer {
        Text(message, color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ImportSettingsDialog(
    current: ImportSettings,
    dismiss: () -> Unit,
    save: (ImportSettings) -> Unit
) {
    var megabytes by remember { mutableStateOf(current.responseLimitMb.toString()) }
    var seconds by remember { mutableStateOf(current.readTimeoutSeconds.toString()) }
    var forbiddenWords by remember { mutableStateOf(current.forbiddenWords) }
    val limit = megabytes.toIntOrNull()?.takeIf { it in ImportSettings.LIMIT_RANGE }
    val timeout = seconds.toIntOrNull()?.takeIf { it in ImportSettings.TIMEOUT_RANGE }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("İçe aktarma ayarları") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    megabytes, { megabytes = it }, singleLine = true,
                    label = { Text("Yanıt boyutu sınırı (MB)") },
                    supportingText = { Text("1–128 MB") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = limit == null
                )
                OutlinedTextField(
                    seconds, { seconds = it }, singleLine = true,
                    label = { Text("Okuma zaman aşımı (saniye)") },
                    supportingText = { Text("Veri gelmeden bekleme süresi, 5–600 saniye") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = timeout == null
                )
                TextButton(onClick = {
                    megabytes = ImportSettings.DEFAULT_LIMIT.toString()
                    seconds = ImportSettings.DEFAULT_TIMEOUT.toString()
                }) { Text("Boyut ve süreyi sıfırla") }
                OutlinedTextField(
                    value = forbiddenWords, onValueChange = { forbiddenWords = it },
                    label = { Text("Yasak kelimeler") },
                    placeholder = { Text("gizli, parola; proje adı") },
                    supportingText = { Text("Kelimeleri veya ifadeleri virgül ya da noktalı virgülle ayırın.") },
                    modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (limit != null && timeout != null) save(ImportSettings(limit, timeout, forbiddenWords)) },
                enabled = limit != null && timeout != null
            ) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Vazgeç") } }
    )
}

@Composable
private fun GitHubSettings(
    state: ArchiveState,
    dismiss: () -> Unit,
    save: (String, String) -> Unit,
    clear: () -> Unit
) {
    var repository by remember { mutableStateOf(state.repository) }
    var token by remember { mutableStateOf("") }
    var replacingToken by remember { mutableStateOf(false) }
    val showSavedToken = state.hasToken && !replacingToken
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("GitHub ayarları") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(repository, { repository = it }, label = { Text("GitHub deposu (sahip/depo)") }, singleLine = true)
                OutlinedTextField(
                    value = if (showSavedToken) "••••••••" else token,
                    onValueChange = { token = it },
                    label = { Text(if (showSavedToken) "Kayıtlı erişim anahtarı" else "Erişim anahtarı") },
                    readOnly = showSavedToken,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                if (state.hasToken) {
                    if (showSavedToken) {
                        TextButton(onClick = { replacingToken = true }) { Text("Anahtarı değiştir") }
                    }
                    TextButton(onClick = clear) { Text("Kayıtlı anahtarı sil") }
                } else {
                    Text("Yalnızca bu depoya erişen, Contents yazma iznine sahip bir anahtar kullanın.")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save(repository, token) }, enabled = repository.isNotBlank() && (state.hasToken || token.isNotBlank())) {
                Text("Kaydet")
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Vazgeç") } }
    )
}

@Composable
private fun MarkdownPreview(archive: Archive) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val content by produceState<String?>(null, archive) {
        value = withContext(Dispatchers.Default) { archive.previewHtml() }
    }
    if (content == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val html = remember(content, dark) {
        val background = if (dark) "#202723" else "#f7fbf8"
        val foreground = if (dark) "#ebf4ee" else "#15241c"
        val border = if (dark) "#56675e" else "#bccdc3"
        val link = if (dark) "#a7d8c4" else "#236451"
        """<!doctype html><html lang="tr"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:">
            <style>
            body{background:$background;color:$foreground;font:16px/1.55 system-ui,sans-serif;margin:16px;overflow-wrap:anywhere}
            h1{font-size:1.45em} h2{font-size:1.2em;border-bottom:1px solid $border;padding-bottom:6px}
            a{color:$link} pre{overflow:auto;padding:12px;border:1px solid $border;border-radius:8px;overflow-wrap:normal}
            table{border-collapse:collapse;display:block;overflow:auto} td,th{border:1px solid $border;padding:6px 10px}
            blockquote{margin-left:0;padding-left:12px;border-left:3px solid $border}
            img{max-width:100%;height:auto;border-radius:6px}
            li:has(> input[type=checkbox]){list-style:none}
            input[type=checkbox]{margin-left:-1.4em;vertical-align:middle;accent-color:$link}
            </style></head><body>$content</body></html>"""
    }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                }
            }
        },
        modifier = Modifier.fillMaxWidth().height(520.dp),
        onRelease = { it.destroy() },
        update = {
            if (it.tag != html) {
                it.tag = html
                it.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }
    )
}
