@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch

private typealias Notices = @Composable () -> Unit

private val dangerBack = Color(0xFFFDE7E9)
private val dangerInk = Color(0xFF8E0B18)
private val cautionBack = Color(0xFFFFF4CE)
private val cautionInk = Color(0xFF6B4E00)

private fun shortName(folder: String) = if (folder.equals("INBOX", true)) "Inbox" else folder.substringAfterLast('/').substringAfterLast('.')

@Composable
private fun Back(onClick: () -> Unit) = IconButton(onClick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }

@Composable
private fun Avatar(name: String) {
    val colours = listOf(0xFF4F6BED, 0xFFCA5010, 0xFF498205, 0xFF8764B8, 0xFF038387, 0xFFC239B3)
    Box(Modifier.size(40.dp).clip(CircleShape).background(Color(colours[Math.floorMod(name.hashCode(), colours.size)])), Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

// ---------- the message list ----------

@Composable
fun InboxScreen(model: Model, notices: Notices) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var search by rememberSaveable { mutableStateOf("") }
    fun choose(action: () -> Unit) { scope.launch { drawer.close() }; action() }
    BackHandler(model.folder != "INBOX") { model.show(model.account) }       // back leaves a folder, not the app
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                Text("Dona Mail", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
                @Composable fun item(label: String, selected: Boolean, action: () -> Unit) =
                    NavigationDrawerItem(label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, selected = selected,
                        onClick = { choose(action) })
                item("All inboxes", model.account == null) { model.show(null) }
                model.accounts.forEach { account ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    item(account.address, model.account == account.address && model.folder == "INBOX") { model.show(account.address) }
                    if (model.account == account.address) model.folders.filterNot { it.equals("INBOX", true) }.forEach { folder ->
                        item("    ${shortName(folder)}", model.folder == folder) { model.show(account.address, folder) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                item("Add account", false) { model.screen = Screen.AddAccount }
                item("Settings and about", false) { model.screen = Screen.Settings }
            }
        }
    }) {
        Scaffold(
            snackbarHost = notices,
            topBar = {
                TopAppBar(
                    title = { Text(if (model.account == null) "All inboxes" else shortName(model.folder)) },
                    navigationIcon = { IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Filled.Menu, "Folders") } },
                    actions = { IconButton({ model.refresh() }) { Icon(Icons.Filled.Refresh, "Check for new mail") } },
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(onClick = { model.compose() }) { Icon(Icons.Filled.Create, null); Spacer(Modifier.width(8.dp)); Text("Compose") }
            },
        ) { padding ->
            Column(Modifier.padding(padding)) {
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text("Search these messages") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true,
                    shape = CircleShape)
                val shown = model.rows.filter { row ->
                    search.isBlank() || listOf(row.fromName, row.fromAddress, row.subject).any { it.contains(search.trim(), true) }
                }
                PullToRefreshBox(model.busy, { model.refresh() }, Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                        if (shown.isEmpty() && !model.busy) item {
                            Text("No messages", Modifier.fillMaxWidth().padding(48.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        items(shown, key = { "${it.account}/${it.folder}/${it.uid}" }) { row -> MessageRow(row) { model.open(row) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(row: Header, open: () -> Unit) {
    val weight = if (row.seen) FontWeight.Normal else FontWeight.Bold
    ListItem(
        modifier = Modifier.clickable(onClick = open),
        leadingContent = { Avatar(row.fromName) },
        headlineContent = { Text(row.fromName, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(row.subject, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val label = when { row.verdict.level == "danger" -> "Dangerous"; row.verdict.spam -> "Spam"; row.verdict.level == "caution" -> "Suspicious"; else -> "" }
                if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelSmall,
                    color = if (label == "Dangerous") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
            }
        },
        trailingContent = {
            Text(DateUtils.getRelativeTimeSpanString(row.date, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE).toString(), style = MaterialTheme.typography.labelSmall)
        },
    )
}

// ---------- reading ----------

@Composable
fun ReadScreen(model: Model, body: Body, notices: Notices) {
    val head = body.header
    val context = LocalContext.current
    var pictures by remember(body) { mutableStateOf(false) }
    var link by remember(body) { mutableStateOf<String?>(null) }
    var risky by remember(body) { mutableStateOf<Attachment?>(null) }
    var saving by remember(body) { mutableStateOf<Attachment?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val file = saving
        if (uri != null && file != null) model.save(body, file, uri)
    }
    fun download(file: Attachment) { saving = file; save.launch(file.name) }

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = {}, navigationIcon = { Back { model.screen = Screen.Inbox } }, actions = {
            IconButton({ model.delete(head) }) { Icon(Icons.Filled.Delete, "Delete") }
            var more by remember { mutableStateOf(false) }
            IconButton({ more = true }) { Icon(Icons.Filled.MoreVert, "More") }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text("Reply all") }, { more = false; model.reply(body, true) })
                DropdownMenuItem({ Text("Forward") }, { more = false; model.forward(body) })
                DropdownMenuItem({ Text("Move to junk") }, { more = false; model.junk(head) })
            }
        })
    }, bottomBar = {
        BottomAppBar {
            Button({ model.reply(body, false) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("Reply") }
        }
    }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(head.subject, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 8.dp))
            ListItem(leadingContent = { Avatar(head.fromName) }, headlineContent = { Text(head.fromName) },
                supportingContent = { Text("${head.fromAddress}\nto ${head.to}") })
            val verdict = head.verdict
            if (verdict.level.isNotEmpty() || verdict.spam) {
                val danger = verdict.level == "danger"
                val ink = if (danger) dangerInk else cautionInk
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp), colors = CardDefaults.cardColors(if (danger) dangerBack else cautionBack, ink)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (danger) "This looks like a scam or a forged message" else if (verdict.level == "caution")
                                "Check this message before you trust it" else "This is marked as spam", fontWeight = FontWeight.Bold)
                        }
                        verdict.reasons.forEach { Text("•  $it", Modifier.padding(top = 6.dp)) }
                        TextButton({ model.junk(head) }) { Text("Move to junk", color = ink, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            body.attachments.forEach { file ->
                AssistChip({
                    val program = file.name.substringAfterLast('.', "").lowercase() in setOf("exe", "apk", "bat", "cmd", "js", "scr", "msi", "jar", "htm", "html", "vbs", "ps1", "docm", "xlsm")
                    if (program) risky = file else download(file)
                }, { Text("${file.name}  (${maxOf(1, file.size / 1024)} KB)", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            if (body.html.isEmpty()) {
                SelectionContainer { Text(body.text, Modifier.padding(vertical = 12.dp)) }
            } else {
                if (!pictures && Regex("<img[^>]+src\\s*=\\s*[\"']?http", RegexOption.IGNORE_CASE).containsMatchIn(body.html))
                    TextButton({ pictures = true }) { Text("Pictures are not loaded, to protect your privacy. Load them") }
                HtmlBody(body.html, pictures) { link = it }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    link?.let { url ->
        val warning = head.verdict.links[url]
        AlertDialog({ link = null }, title = { Text(if (warning == null) "Open this link?" else "Warning") },
            text = { Text((warning?.let { "$it\nDo not enter a password there unless you are sure.\n\n" } ?: "") + url.take(300)) },
            confirmButton = {
                TextButton({
                    link = null
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }) { Text("Open") }
            }, dismissButton = { TextButton({ link = null }) { Text("Cancel") } })
    }
    risky?.let { file ->
        AlertDialog({ risky = null }, title = { Text("This file can be harmful") },
            text = { Text("${file.name} can harm your phone or computer, or steal a password. Save it only if you expected it from this person.") },
            confirmButton = { TextButton({ risky = null; download(file) }) { Text("Save anyway") } },
            dismissButton = { TextButton({ risky = null }) { Text("Cancel") } })
    }
}

/** Email HTML with no scripts, no file access, and nothing fetched from the internet until allowed. */
@Composable
private fun HtmlBody(html: String, pictures: Boolean, onLink: (String) -> Unit) {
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
                        "<style>body{margin:8px;overflow-wrap:anywhere}img{max-width:100%;height:auto}</style>$html",
                    "text/html", "utf-8", null)
            }
        },
    )
}

// ---------- writing ----------

@Composable
fun ComposeScreen(model: Model, screen: Screen.Writing, notices: Notices) {
    val context = LocalContext.current
    var from by rememberSaveable { mutableStateOf(screen.from) }
    var to by rememberSaveable { mutableStateOf(screen.draft.to) }
    var cc by rememberSaveable { mutableStateOf(screen.draft.cc) }
    var subject by rememberSaveable { mutableStateOf(screen.draft.subject) }
    var text by rememberSaveable { mutableStateOf(screen.draft.text) }
    var files by remember { mutableStateOf(screen.draft.files) }
    var leaving by remember { mutableStateOf(false) }
    val changed = to != screen.draft.to || subject != screen.draft.subject || text != screen.draft.text || files.size != screen.draft.files.size
    fun leave() { if (changed) leaving = true else model.screen = Screen.Inbox }
    BackHandler { leave() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { chosen ->
        chosen.forEach { uri ->
            val resolver = context.contentResolver
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "attachment"
            val data = runCatching { resolver.openInputStream(uri)!!.use { it.readNBytesCompat(MAX_FILES + 1) } }.getOrNull()
            if (data == null || data.size + files.sumOf { it.data.size } > MAX_FILES) model.message = "Attachments can be 20 MB at most."
            else files = files + OutFile(name, resolver.getType(uri) ?: "application/octet-stream", data)
        }
    }

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text("New message") }, navigationIcon = { Back { leave() } }, actions = {
            IconButton({ pick.launch("*/*") }) { Icon(Icons.Filled.Add, "Attach a file") }
            IconButton({ model.send(from, Draft(to, cc, subject, text, screen.draft.inReplyTo, files)) }, enabled = !model.busy) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        })
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            var menu by remember { mutableStateOf(false) }
            TextButton({ menu = true }) { Text("From: $from") }
            DropdownMenu(menu, { menu = false }) {
                model.accounts.forEach { account -> DropdownMenuItem({ Text(account.address) }, { from = account.address; menu = false }) }
            }
            val email = KeyboardOptions(keyboardType = KeyboardType.Email)
            OutlinedTextField(to, { to = it }, Modifier.fillMaxWidth(), label = { Text("To") }, keyboardOptions = email)
            OutlinedTextField(cc, { cc = it }, Modifier.fillMaxWidth(), label = { Text("Cc") }, keyboardOptions = email)
            OutlinedTextField(subject, { subject = it }, Modifier.fillMaxWidth(), label = { Text("Subject") }, singleLine = true)
            files.forEach { file ->
                InputChip(false, { files = files - file }, { Text("${file.name}  ✕", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 240.dp), label = { Text("Message") })
            Spacer(Modifier.height(16.dp))
        }
    }
    if (leaving) AlertDialog({ leaving = false }, title = { Text("Discard this message?") },
        confirmButton = { TextButton({ leaving = false; model.screen = Screen.Inbox }) { Text("Discard") } },
        dismissButton = { TextButton({ leaving = false }) { Text("Keep writing") } })
}

private const val MAX_FILES = 20 * 1024 * 1024

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(65536)
    while (out.size() < limit) {
        val read = read(buffer)
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

// ---------- accounts and settings ----------

@Composable
fun AddAccountScreen(model: Model, notices: Notices) {
    var address by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var shown by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var imapHost by rememberSaveable { mutableStateOf("") }
    var imapPort by rememberSaveable { mutableStateOf("993") }
    var smtpHost by rememberSaveable { mutableStateOf("") }
    var smtpPort by rememberSaveable { mutableStateOf("465") }
    var user by rememberSaveable { mutableStateOf("") }

    fun submit() {
        val email = address.trim()
        if (!Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(email)) { model.message = "Type your full email address."; return }
        if (password.isEmpty()) { model.message = "Type the password."; return }
        val (imap, smtp) = Presets.servers(email)
        fun server(host: String, port: String, usual: Server): Server {
            val number = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: usual.port
            val typed = host.trim()
            // 993 and 465 are encrypted from the start; other ports switch to encryption with STARTTLS
            return if (typed.isEmpty() && number == usual.port) usual
            else Server(typed.ifEmpty { usual.host }, number, if (number == 993 || number == 465) "ssl" else "starttls")
        }
        val secret = if (imap.host == "imap.gmail.com") password.replace(" ", "") else password
        model.addAccount(Account(email, name.trim(), secret, server(imapHost, imapPort, imap), server(smtpHost, smtpPort, smtp), user.trim()))
    }

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text("Add account") }, navigationIcon = { if (model.accounts.isNotEmpty()) Back { model.screen = Screen.Inbox } })
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Connect your mailbox", style = MaterialTheme.typography.headlineSmall)
            Text("Any mailbox with IMAP and SMTP. Your password stays encrypted on this phone.")
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Email address") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton({ shown = !shown }) { Text(if (shown) "Hide" else "Show") } })
            val domain = address.substringAfter('@', "").lowercase()
            if (domain in listOf("gmail.com", "googlemail.com", "yahoo.com", "icloud.com", "me.com"))
                Text("This provider needs an app password, not your normal password.", style = MaterialTheme.typography.bodySmall)
            if (domain.substringBefore('.') in listOf("outlook", "hotmail", "live", "msn"))
                Text("Microsoft no longer accepts passwords over IMAP for these mailboxes.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
            TextButton({ advanced = !advanced }) { Text(if (advanced) "Hide server settings" else "Server settings") }
            if (advanced) {
                val (imap, smtp) = Presets.servers(address)
                val number = KeyboardOptions(keyboardType = KeyboardType.Number)
                OutlinedTextField(imapHost, { imapHost = it }, Modifier.fillMaxWidth(), label = { Text("IMAP server") }, placeholder = { Text(imap.host) }, singleLine = true)
                OutlinedTextField(imapPort, { imapPort = it }, Modifier.fillMaxWidth(), label = { Text("IMAP port") }, keyboardOptions = number, singleLine = true)
                OutlinedTextField(smtpHost, { smtpHost = it }, Modifier.fillMaxWidth(), label = { Text("SMTP server") }, placeholder = { Text(smtp.host) }, singleLine = true)
                OutlinedTextField(smtpPort, { smtpPort = it }, Modifier.fillMaxWidth(), label = { Text("SMTP port") }, keyboardOptions = number, singleLine = true)
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("User name (if not the address)") }, singleLine = true)
            }
            Button({ submit() }, Modifier.fillMaxWidth(), enabled = !model.busy) { Text(if (model.busy) "Signing in…" else "Sign in") }
        }
    }
}

const val PROJECT = "https://github.com/ma-kahar/dona-mail"

@Composable
fun SettingsScreen(model: Model, notices: Notices) {
    val context = LocalContext.current
    var removing by remember { mutableStateOf<String?>(null) }
    fun browse(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text("Settings and about") }, navigationIcon = { Back { model.screen = Screen.Inbox } })
    }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            model.accounts.forEach { account ->
                ListItem(headlineContent = { Text(account.address) }, supportingContent = { Text(account.imap.host) },
                    trailingContent = { TextButton({ removing = account.address }) { Text("Remove") } })
            }
            HorizontalDivider()
            ListItem(headlineContent = { Text("New mail alerts") },
                supportingContent = { Text("Checked about every 15 minutes. Android may delay this to save battery.") })
            ListItem(headlineContent = { Text("Privacy policy") }, supportingContent = { Text("No server of ours, no tracking, no ads") },
                modifier = Modifier.clickable { browse("$PROJECT/blob/main/PRIVACY.md") })
            ListItem(headlineContent = { Text("Dona Mail ${BuildInfo.version(context)}") }, supportingContent = { Text("Free and open source (MIT)") },
                modifier = Modifier.clickable { browse(PROJECT) })
        }
    }
    removing?.let { address ->
        AlertDialog({ removing = null }, title = { Text("Remove this account?") },
            text = { Text("$address is removed from this phone. Mail on the server is not touched.") },
            confirmButton = { TextButton({ removing = null; model.removeAccount(address) }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
    }
}

private object BuildInfo {
    fun version(context: android.content.Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
}
