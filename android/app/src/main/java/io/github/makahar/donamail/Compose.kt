@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One header line, as in Outlook: a grey label, the text, a hairline under it. */
@Composable
private fun Line(label: String, value: String, change: (String) -> Unit, email: Boolean = false, trailing: @Composable () -> Unit = {}) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (label.isNotEmpty()) Text(label, Modifier.padding(end = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            BasicTextField(value, change, Modifier.weight(1f).padding(vertical = 12.dp),
                textStyle = TextStyle(MaterialTheme.colorScheme.onSurface, 16.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = if (email) KeyboardOptions(keyboardType = KeyboardType.Email)
                else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                decorationBox = { field ->
                    if (value.isEmpty() && label.isEmpty()) Text("Subject", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
                    field()
                })
            trailing()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Recipients(model: Model, label: String, value: String, change: (String) -> Unit, trailing: @Composable () -> Unit = {}) {
    Line(label, value, change, email = true, trailing = trailing)
    model.suggest(value).forEach { found ->
        Row(Modifier.fillMaxWidth().clickable {
            val before = value.substringBeforeLast(',', "").trim()
            change((if (before.isEmpty()) "" else "$before, ") + found + ", ")
        }.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Avatar(found.substringBefore('<').trim().ifEmpty { found }, 30)
            Text(found, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ComposeScreen(model: Model, screen: Screen.Writing, notices: Notices) {
    val start = screen.draft
    var from by rememberSaveable(screen.id) { mutableStateOf(screen.from) }
    var to by rememberSaveable(screen.id) { mutableStateOf(start.to) }
    var cc by rememberSaveable(screen.id) { mutableStateOf(start.cc) }
    var bcc by rememberSaveable(screen.id) { mutableStateOf(start.bcc) }
    var subject by rememberSaveable(screen.id) { mutableStateOf(start.subject) }
    var copies by rememberSaveable(screen.id) { mutableStateOf(start.cc.isNotEmpty() || start.bcc.isNotEmpty()) }
    var important by rememberSaveable(screen.id) { mutableStateOf(start.important) }
    var files by remember(screen.id) { mutableStateOf(start.files) }
    var quoted by remember(screen.id) { mutableStateOf(screen.quoted) }
    var leaving by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf<String?>(null) }       // text given to the grammar check
    var issues by remember { mutableStateOf<List<Ai.Issue>?>(null) }
    var suggestion by remember { mutableStateOf<String?>(null) }
    var touched by remember(screen.id) { mutableStateOf(false) }
    val editor = remember(screen.id) { Editor() }
    val dark = isDark(model.settings.theme)

    fun draft(html: String) = Draft(to.trim().trimEnd(','), cc.trim().trimEnd(','), bcc.trim().trimEnd(','), subject, html,
        start.inReplyTo, start.references, important, files)

    fun current(done: (Draft) -> Unit) = editor.html { done(draft(it)) }
    val changed = { touched || to != start.to || cc != start.cc || bcc != start.bcc || subject != start.subject || files.size != start.files.size }
    fun leave() { if (changed()) leaving = true else model.screen = Screen.Home }
    BackHandler { leave() }

    val attach = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { chosen ->
        chosen.forEach { uri ->
            val file = model.read(uri) ?: return@forEach
            if (files.sumOf { it.data.size } + file.data.size > MAX_FILES) model.message = "Attachments can be 20 MB at most."
            else files = files + file
        }
    }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val file = uri?.let { model.read(it) } ?: return@rememberLauncherForActivityResult
        val data = pictureData(file.data, 1000)
        if (data == null) model.message = "That is not a picture."
        else { editor.insert("<img src=\"$data\" style=\"max-width:100%\">"); touched = true }
    }

    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text(if (start.inReplyTo.isNotEmpty()) "Reply" else "New message") }, navigationIcon = { Back { leave() } }, actions = {
            var help by remember { mutableStateOf(false) }
            IconButton({ help = true }) { Icon(Icons.Outlined.AutoAwesome, "Check and improve") }
            DropdownMenu(help, { help = false }) {
                DropdownMenuItem({ Text("Check grammar and style") }, {
                    help = false
                    editor.words { text ->
                        if (text.isBlank()) model.message = "Write something first."
                        else if (!model.settings.grammarOk) checking = text
                        else model.task({ Ai.grammar(text.trim(), model.settings.language) }) { issues = it }
                    }
                })
                DropdownMenuItem({ Text("Improve with AI") }, {
                    help = false
                    val config = model.ai
                    editor.words { text -> model.task({ Ai.task(config, "polish", text.trim(), "") }) { suggestion = it } }
                })
            }
            IconButton({ attach.launch("*/*") }) { Icon(Icons.Outlined.AttachFile, "Attach a file") }
            var more by remember { mutableStateOf(false) }
            IconButton({ more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text("Save draft") }, {
                    more = false
                    current { model.saveDraft(screen.id, from, it); model.message = "Draft saved on this phone"; model.screen = Screen.Home }
                })
                DropdownMenuItem({ Text(if (important) "Normal importance" else "High importance") }, { more = false; important = !important })
                DropdownMenuItem({ Text("Discard") }, { more = false; model.discard(screen.id); model.screen = Screen.Home })
            }
            IconButton({ current { model.send(from, it.copy(html = it.html + quoted), screen.id) } }, enabled = !model.busy) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary)
            }
        })
    }, bottomBar = {
        FormatBar(editor, { picture.launch("image/*") }, Modifier.navigationBarsPadding().imePadding())
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            var menu by remember { mutableStateOf(false) }
            Box {
                Row(Modifier.fillMaxWidth().clickable { menu = true }.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
                    Text("From", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(from, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.ExpandMore, "Change account", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(menu, { menu = false }) {
                    model.accounts.forEach { account -> DropdownMenuItem({ Text(account.address) }, { from = account.address; menu = false }) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Recipients(model, "To", to, { to = it }) {
                IconButton({ copies = !copies }) { Icon(if (copies) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, "Cc and Bcc") }
            }
            if (copies) {
                Recipients(model, "Cc", cc, { cc = it })
                Recipients(model, "Bcc", bcc, { bcc = it })
            }
            Line("", subject, { subject = it }, trailing = {
                if (important) Icon(Icons.Outlined.PriorityHigh, "High importance", tint = MaterialTheme.colorScheme.error)
            })
            if (files.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                files.forEach { file ->
                    InputChip(false, { files = files - file }, { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp)) })
                }
            }
            EditorView(editor, start.html, dark, Modifier.fillMaxWidth().heightIn(min = 280.dp)) { touched = true }
            if (quoted.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.FormatQuote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("The earlier message is included", Modifier.weight(1f).padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
                TextButton({ quoted = "" }) { Text("Remove") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (leaving) AlertDialog({ leaving = false }, title = { Text("Keep this message?") },
        text = { Text("Save it as a draft on this phone, or discard it.") },
        confirmButton = {
            TextButton({ leaving = false; current { model.saveDraft(screen.id, from, it); model.screen = Screen.Home } }) {
                Text("Save draft")
            }
        },
        dismissButton = {
            Row {
                TextButton({ leaving = false; model.discard(screen.id); model.screen = Screen.Home }) { Text("Discard") }
                TextButton({ leaving = false }) { Text("Keep writing") }
            }
        })
    checking?.let { text ->
        Confirm("Send this text to LanguageTool?",
            "The words you wrote are sent to languagetool.org to be checked. The signature and the earlier message are not sent. " +
                "You are asked only once.", "Allow", { checking = null }) {
            model.update(model.settings.copy(grammarOk = true))
            model.task({ Ai.grammar(text.trim(), model.settings.language) }) { issues = it }
        }
    }
    issues?.let { found ->
        AlertDialog({ issues = null }, title = { Text(if (found.isEmpty()) "No problems found" else "${found.size} suggestions") },
            confirmButton = { TextButton({ issues = null }) { Text("Close") } },
            text = {
                LazyColumn {
                    items(found) { issue ->
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(issue.original, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                            Text(issue.why, style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                                issue.choices.forEach { better ->
                                    SuggestionChip({ editor.replace(issue.original, better); touched = true; issues = found - issue }, { Text(better) })
                                }
                            }
                        }
                    }
                }
            })
    }
    suggestion?.let { text ->
        AlertDialog({ suggestion = null }, title = { Text("Suggested text") },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ editor.rewrite(text); touched = true; suggestion = null }) { Text("Use it") } },
            dismissButton = { TextButton({ suggestion = null }) { Text("Cancel") } })
    }
}
