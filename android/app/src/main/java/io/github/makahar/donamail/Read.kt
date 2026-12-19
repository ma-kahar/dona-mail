@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import java.text.DateFormat
import java.util.Date

private val harmful = setOf("exe", "apk", "bat", "cmd", "js", "scr", "msi", "jar", "htm", "html", "vbs", "ps1", "docm", "xlsm", "iso", "lnk")

private fun size(bytes: Int) = if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1048576.0) else "${maxOf(1, bytes / 1024)} KB"

@Composable
fun ReadScreen(model: Model, body: Body, notices: Notices) {
    val head = model.rows.firstOrNull { it.key == body.header.key }?.let { body.header.copy(flagged = it.flagged) } ?: body.header
    val context = LocalContext.current
    var pictures by remember(body) { mutableStateOf(model.settings.pictures && head.verdict.level.isEmpty() && !head.verdict.spam) }
    var link by remember(body) { mutableStateOf<String?>(null) }
    var risky by remember(body) { mutableStateOf<Attachment?>(null) }
    var saving by remember(body) { mutableStateOf<Attachment?>(null) }
    var moving by remember(body) { mutableStateOf(false) }
    var drafting by remember(body) { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val file = saving
        if (uri != null && file != null) model.saveAttachment(body, file, uri)
    }
    fun download(file: Attachment) { saving = file; save.launch(file.name) }
    fun dangerous(file: Attachment) = file.name.substringAfterLast('.', "").lowercase() in harmful

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = {}, navigationIcon = { Back { model.screen = Screen.Home } }, actions = {
            IconButton({ model.act(listOf(head), "archive") }) { Icon(Icons.Outlined.Archive, "Archive") }
            IconButton({ model.act(listOf(head), "trash") }) { Icon(Icons.Outlined.Delete, "Delete") }
            IconButton({ model.act(listOf(head), if (head.flagged) "unflag" else "flag") }) {
                if (head.flagged) Icon(Icons.Filled.Flag, "Remove flag", tint = Color(0xFFC50F1F)) else Icon(Icons.Outlined.Flag, "Flag")
            }
            var more by remember { mutableStateOf(false) }
            IconButton({ more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
            DropdownMenu(more, { more = false }) {
                @Composable fun item(label: String, action: () -> Unit) = DropdownMenuItem({ Text(label) }, { more = false; action() })
                item("Mark as unread") { model.act(listOf(head), "unseen") }
                item("Move to folder") { moving = true }
                item("Move to junk") { model.act(listOf(head), "junk") }
                item("Add sender to contacts") { model.screen = Screen.EditContact(Contact(name = head.fromName, emails = listOf(head.fromAddress))) }
                item("Add to calendar") {
                    val start = java.time.LocalDateTime.now().plusDays(1).withHour(9).withMinute(0)
                    model.screen = Screen.EditEvent(Event(title = head.subject, notes = body.text.take(1000),
                        start = Pim.text(start), end = Pim.text(start.plusHours(1)), account = head.account))
                }
                item("Trust sender") { model.trust(head.fromAddress) }
                item("Block sender") { model.block(head.fromAddress, true); model.act(listOf(head), "junk") }
            }
        })
    }, bottomBar = {
        Surface(tonalElevation = 0.dp, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ model.reply(body, false) }, Modifier.weight(1f), enabled = !body.loading, contentPadding = PaddingValues(4.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.Reply, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Reply")
                }
                OutlinedButton({ model.reply(body, true) }, Modifier.weight(1f), enabled = !body.loading, contentPadding = PaddingValues(4.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ReplyAll, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Reply all")
                }
                OutlinedButton({ model.forward(body) }, Modifier.weight(1f), enabled = !body.loading, contentPadding = PaddingValues(4.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.Forward, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Forward")
                }
            }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            if (model.busy || body.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.padding(horizontal = 16.dp)) {
                SelectionContainer { Text(head.subject, style = MaterialTheme.typography.headlineSmall) }
                var details by remember(body) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clickable { details = !details }.padding(vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
                    Avatar(head.fromName, 44)
                    Column(Modifier.weight(1f)) {
                        Text(head.fromName, fontWeight = FontWeight.Bold)
                        Text(if (details) "${head.fromAddress}\nTo: ${head.to}" + if (body.cc.isEmpty()) "" else "\nCc: ${body.cc}" else "to ${head.to}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (details) 12 else 1, overflow = TextOverflow.Ellipsis)
                        Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(head.date)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Warning(model, head)
                if (!body.loading) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    AssistChip({ model.assist("Summary", "summarize", body.text, model.settings.translateTo) }, { Text("Summarize") },
                        leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp)) }, shape = CircleShape)
                    AssistChip({ model.assist("Translation", "translate", body.text, model.settings.translateTo) }, { Text("Translate") },
                        leadingIcon = { Icon(Icons.Outlined.Translate, null, Modifier.size(16.dp)) }, shape = CircleShape)
                    AssistChip({ drafting = true }, { Text("Draft a reply") },
                        leadingIcon = { Icon(Icons.Outlined.EditNote, null, Modifier.size(16.dp)) }, shape = CircleShape)
                }
                model.answer?.let { (title, text) ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                IconButton({ model.answer = null }, Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Close") }
                            }
                            SelectionContainer { Text(text) }
                            if (title == "Reply draft") TextButton({ model.reply(body, false, text) }) { Text("Use this reply") }
                        }
                    }
                }
                body.attachments.forEach { file ->
                    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 3.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Row(Modifier.clickable { if (dangerous(file)) risky = file else model.view(body, file) }.padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (file.type.startsWith("image/")) Icons.Outlined.Image else Icons.Outlined.Description, null,
                                tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(size(file.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton({ if (dangerous(file)) risky = file else download(file) }) { Icon(Icons.Outlined.Download, "Save") }
                        }
                    }
                }
                if (body.html.isNotEmpty() && !pictures && Regex("<img[^>]+src\\s*=\\s*[\"']?http", RegexOption.IGNORE_CASE).containsMatchIn(body.html))
                    TextButton({ pictures = true }) { Text("Pictures are not loaded, to protect your privacy. Load them") }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            if (body.html.isEmpty()) SelectionContainer { Text(body.text, Modifier.padding(16.dp)) }
            else Box(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) { HtmlBody(body.html, pictures) { link = it } }
            Spacer(Modifier.height(24.dp))
        }
    }

    link?.let { url ->
        val warning = head.verdict.links[url]
        AlertDialog({ link = null }, title = { Text(if (warning == null) "Open this link?" else "Warning") },
            text = { Text((warning?.let { "$it\nDo not enter a password there unless you are sure.\n\n" } ?: "") + url.take(300)) },
            confirmButton = {
                TextButton({ link = null; runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) { Text("Open") }
            }, dismissButton = { TextButton({ link = null }) { Text("Cancel") } })
    }
    risky?.let { file ->
        Confirm("This file can be harmful",
            "${file.name} can harm your phone or computer, or steal a password. Save it only if you expected it from this person.",
            "Save anyway", { risky = null }) { download(file) }
    }
    if (drafting) Ask("Draft a reply", "What should it say?", { drafting = false }, first = "Polite and concise", ok = "Write") {
        model.assist("Reply draft", "reply", body.text, it)
    }
    if (moving) {
        var folders by remember { mutableStateOf<List<String>?>(null) }
        LaunchedEffect(Unit) {
            val account = model.accounts.first { it.address == head.account }
            model.task({ model.box(account.address) { it.folders() } }) { folders = it }
        }
        AlertDialog({ moving = false }, title = { Text("Move to") }, confirmButton = { TextButton({ moving = false }) { Text("Cancel") } },
            text = {
                if (folders == null) CircularProgressIndicator()
                else LazyColumn { items(folders!!.filterNot { it == head.folder }) { folder ->
                    ListItem({ Text(shortName(folder)) }, Modifier.clickable { moving = false; model.act(listOf(head), "move:$folder") })
                } }
            })
    }
}

@Composable
private fun Warning(model: Model, head: Header) {
    val verdict = head.verdict
    if (verdict.level.isEmpty() && !verdict.spam) return
    val danger = verdict.level == "danger"
    val ink = if (danger) Color(0xFF8E0B18) else Color(0xFF6B4E00)
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp),
        colors = CardDefaults.cardColors(if (danger) Color(0xFFFDE7E9) else Color(0xFFFFF4CE), ink)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.GppMaybe, null)
                Spacer(Modifier.width(8.dp))
                Text(if (danger) "This looks like a scam or a forged message" else if (verdict.level == "caution")
                    "Check this message before you trust it" else "This is marked as spam", fontWeight = FontWeight.Bold)
            }
            verdict.reasons.forEach { Text("•  $it", Modifier.padding(top = 6.dp)) }
            Row {
                TextButton({ model.act(listOf(head), "junk") }) { Text("Move to junk", color = ink, fontWeight = FontWeight.Bold) }
                TextButton({ model.trust(head.fromAddress) }) { Text("I trust the sender", color = ink) }
            }
        }
    }
}

/** Email HTML with no scripts, no file access, and nothing fetched from the internet until allowed. */
@Composable
fun HtmlBody(html: String, pictures: Boolean, onLink: (String) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clipToBounds(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        if (url.startsWith("http://", true) || url.startsWith("https://", true)) onLink(url)
                        return true
                    }
                }
            }
        },
        update = { view ->
            val key = html.hashCode() to pictures
            if (view.tag != key) {
                view.tag = key
                view.settings.blockNetworkLoads = !pictures
                val images = if (pictures) "data: https:" else "data:"
                view.loadDataWithBaseURL(null,
                    "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src $images; style-src 'unsafe-inline'\">" +
                        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                        "<style>body{margin:8px;overflow-wrap:anywhere;font-family:sans-serif}img{max-width:100%;height:auto}</style>$html",
                    "text/html", "utf-8", null)
            }
        },
    )
}

private fun pdfPages(file: File): List<Bitmap> = runCatching {
    PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
        (0 until minOf(pdf.pageCount, 20)).map { number ->
            pdf.openPage(number).use { page ->
                val width = 1080
                val bitmap = Bitmap.createBitmap(width, width * page.height / page.width, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }
}.getOrDefault(emptyList())

private fun picture(data: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) sample *= 2
    return BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Pictures, PDFs and text are shown here; anything else can be saved or opened in another app. */
@Composable
fun ViewerScreen(model: Model, file: Screen.Viewing, notices: Notices) {
    val context = LocalContext.current
    val name = file.name.lowercase()
    val image = remember(file) { if (file.type.startsWith("image/")) picture(file.data) else null }
    val pages = remember(file) {
        if (file.type == "application/pdf" || name.endsWith(".pdf")) {
            val temp = File(context.cacheDir, "view.pdf").apply { writeBytes(file.data) }
            pdfPages(temp).also { temp.delete() }
        } else emptyList()
    }
    val text = remember(file) {
        if (file.type.startsWith("text/") && !file.type.contains("html") || name.endsWith(".txt") || name.endsWith(".csv"))
            file.data.decodeToString().take(100_000) else null
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri != null) model.export(file.name, file.data, uri)
    }
    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
            navigationIcon = { Back { model.screen = Screen.Home } }, actions = {
                IconButton({ save.launch(file.name) }) { Icon(Icons.Outlined.Download, "Save") }
                IconButton({
                    val open = Intent(Intent.ACTION_VIEW).setDataAndType(model.share(file.name, file.data), file.type)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(open) }.onFailure { model.message = "No app on this phone opens that file." }
                }) { Icon(Icons.Outlined.OpenInNew, "Open in another app") }
            })
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
            when {
                image != null -> Image(image.asImageBitmap(), file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                pages.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pages) { Image(it.asImageBitmap(), "Page", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
                }
                text != null -> SelectionContainer { Text(text, Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(16.dp)) }
                else -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(56.dp))
                    Text("This file cannot be shown here. Save it, or open it in another app with the buttons above.", Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}
