@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

const val PROJECT = "https://github.com/ma-kahar/dona-mail"

private val titles = mapOf("" to "Settings", "account" to "Account", "look" to "Appearance and swipes", "security" to "Privacy and security",
    "rules" to "Filters", "ai" to "AI and grammar")

@Composable
private fun Item(title: String, detail: String, icon: ImageVector, open: () -> Unit) {
    ListItem({ Text(title) }, Modifier.clickable(onClick = open), leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        supportingContent = if (detail.isEmpty()) null else ({ Text(detail) }))
}

@Composable
fun SettingsScreen(model: Model, screen: Screen.Options, notices: Notices) {
    fun open(page: String, account: String = "") { model.screen = Screen.Options(page, account) }
    fun back() {
        model.screen = when (screen.page) {
            "" -> Screen.Home
            "signature" -> Screen.Options("account", screen.account)
            else -> Screen.Options()
        }
    }
    if (screen.page == "signature") { SignatureScreen(model, screen.account, notices) { back() }; return }
    BackHandler { back() }
    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = { Text(titles[screen.page] ?: "Settings") }, navigationIcon = { Back { back() } })
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState())) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (screen.page) {
                "account" -> AccountPage(model, screen.account) { open("signature", screen.account) }
                "look" -> LookPage(model)
                "security" -> SecurityPage(model)
                "rules" -> RulesPage(model)
                "ai" -> AiPage(model)
                else -> MainPage(model, ::open)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun MainPage(model: Model, open: (String, String) -> Unit) {
    val context = LocalContext.current
    fun browse(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
    Section("Accounts")
    model.accounts.forEach { account ->
        ListItem({ Text(account.address) }, Modifier.clickable { open("account", account.address) },
            leadingContent = { Avatar(account.name.ifBlank { account.address }, 36) }, supportingContent = { Text("Signature, sync, alerts") })
    }
    Item("Add account", "", Icons.Outlined.Add) { model.screen = Screen.AddAccount }
    Section("General")
    Item("Appearance and swipes", "Theme, previews, swipe actions", Icons.Outlined.Palette) { open("look", "") }
    Item("Privacy and security", "Warnings, pictures, blocked and trusted senders", Icons.Outlined.Shield) { open("security", "") }
    Item("Filters", "Move or mark new mail by itself", Icons.Outlined.FilterList) { open("rules", "") }
    Item("AI and grammar", "Your own API key; off until you add one", Icons.Outlined.AutoAwesome) { open("ai", "") }
    SwitchRow("New mail alerts", model.settings.notify, "Checked about every 15 minutes. Android may delay this to save battery.") {
        model.update(model.settings.copy(notify = it))
    }
    Section("About")
    Item("Privacy policy", "No server of ours, no tracking, no ads", Icons.Outlined.Policy) { browse("$PROJECT/blob/main/PRIVACY.md") }
    val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    Item("Dona Mail $version", "Free and open source (MIT)", Icons.Outlined.Info) { browse(PROJECT) }
}

@Composable
private fun AccountPage(model: Model, address: String, signature: () -> Unit) {
    val account = model.accounts.firstOrNull { it.address == address } ?: return
    var profile by remember(address) { mutableStateOf(model.store.profile(address)) }
    var name by remember(address) { mutableStateOf(account.name) }
    var removing by remember { mutableStateOf(false) }
    fun change(new: Profile) { profile = new; model.store.save(address, new) }
    val field = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)

    Section(address)
    Text("${account.imap.host} · ${account.smtp.host}", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(name, { name = it; model.rename(address, it) }, field, label = { Text("Your name, as others see it") }, singleLine = true)
    Item("Signature", if (profile.signature.isBlank()) "None yet" else "Set", Icons.Outlined.Draw, signature)
    SwitchRow("Alerts for this account", profile.notify) { change(profile.copy(notify = it)) }

    Section("Calendar and contacts sync")
    Text("CalDAV and CardDAV, with the mailbox password. Purelymail, iCloud and Yahoo are filled in; other providers give an address if they offer it.",
        Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(profile.davUrl, { change(profile.copy(davUrl = it.trim())) }, field, label = { Text("Server address (https://…)") },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    SwitchRow("Sync this calendar", profile.davOn) { on ->
        if (on && !profile.davUrl.startsWith("https://")) model.message = "Enter a server address that starts with https://"
        else {
            // starting again compares both sides afresh and deletes nothing
            if (!on) { model.store.saveSyncState("$address/events", "{}"); model.store.saveSyncState("$address/contacts", "{}") }
            change(profile.copy(davOn = on))
            if (on && model.settings.davPrimary.isEmpty()) model.update(model.settings.copy(davPrimary = address))
        }
    }
    SwitchRow("Keep the address book here too", model.settings.davPrimary == address, "Contacts sync with one account only") {
        model.store.saveSyncState("$address/contacts", "{}")
        model.update(model.settings.copy(davPrimary = if (it) address else ""))
    }
    if (profile.davOn) Button({ model.sync(address) }, field, enabled = !model.busy) { Text("Sync now") }

    Section("Remove")
    OutlinedButton({ removing = true }, field) { Text("Remove this account from the phone") }
    if (removing) Confirm("Remove this account?", "$address is removed from this phone. Mail on the server is not touched.",
        "Remove", { removing = false }) { model.removeAccount(address) }
}

@Composable
private fun LookPage(model: Model) {
    val s = model.settings
    ChoiceRow("Theme", s.theme, listOf("system" to "Same as the phone", "light" to "Light", "dark" to "Dark")) { model.update(s.copy(theme = it)) }
    SwitchRow("Show the first words of messages", s.preview) { model.update(s.copy(preview = it)) }
    val actions = listOf("archive" to "Archive", "trash" to "Delete", "flag" to "Flag", "seen" to "Read or unread", "none" to "Nothing")
    Section("Swipe actions")
    ChoiceRow("Swipe right", s.swipeRight, actions) { model.update(s.copy(swipeRight = it)) }
    ChoiceRow("Swipe left", s.swipeLeft, actions) { model.update(s.copy(swipeLeft = it)) }
    Section("Writing")
    ChoiceRow("Grammar check language", s.language, listOf("en-GB" to "English (UK)", "en-US" to "English (US)", "fr" to "French",
        "de-DE" to "German", "es" to "Spanish", "it" to "Italian", "pt-PT" to "Portuguese", "nl" to "Dutch", "auto" to "Detect")) {
        model.update(s.copy(language = it))
    }
    ChoiceRow("Translate and summarise into", s.translateTo, listOf("English", "French", "Bangla", "German", "Spanish", "Italian", "Arabic",
        "Albanian", "Hindi", "Urdu").map { it to it }) { model.update(s.copy(translateTo = it)) }
}

@Composable
private fun Senders(title: String, list: List<String>, detail: String, change: (List<String>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    Section(title)
    Text(detail, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    list.forEach { entry ->
        ListItem({ Text(entry) }, trailingContent = { IconButton({ change(list - entry) }) { Icon(Icons.Outlined.Close, "Remove") } })
    }
    TextButton({ adding = true }, Modifier.padding(horizontal = 8.dp)) { Text("Add an address or @domain") }
    if (adding) Ask(title, "name@example.com or @example.com", { adding = false }, ok = "Add") {
        val entry = it.lowercase()
        if ('@' in entry && '.' in entry) change(list - entry + entry)
    }
}

@Composable
private fun SecurityPage(model: Model) {
    val s = model.settings
    SwitchRow("Warn about scams and forged senders", s.scan, "Checked on this phone; it can miss a careful attack") { model.update(s.copy(scan = it)) }
    SwitchRow("Move dangerous mail to junk", s.junkDangerous) { model.update(s.copy(junkDangerous = it)) }
    SwitchRow("Load pictures from the internet", s.pictures, "Off protects your privacy: senders cannot see that you opened their message. Never for flagged mail.") {
        model.update(s.copy(pictures = it))
    }
    Senders("Blocked senders", s.blocked, "Their new mail goes to junk.") { model.update(s.copy(blocked = it)) }
    Senders("Trusted senders", s.safe, "No scam warnings for them, unless the server cannot verify the message.") { model.update(s.copy(safe = it)) }
}

private val fields = listOf("from" to "From", "to" to "To", "subject" to "Subject")
private val outcomes = listOf("junk" to "Move to junk", "archive" to "Archive", "trash" to "Delete", "flag" to "Flag", "read" to "Mark as read")

@Composable
private fun RulesPage(model: Model) {
    val rules = model.settings.rules
    var field by remember { mutableStateOf("from") }
    var text by remember { mutableStateOf("") }
    var action by remember { mutableStateOf("archive") }
    Text("Filters run on new, unread mail in the inbox while the app checks for mail.", Modifier.padding(20.dp),
        style = MaterialTheme.typography.bodySmall)
    rules.forEach { rule ->
        ListItem({ Text("${fields.toMap()[rule.field]} contains “${rule.text}”") },
            supportingContent = { Text(outcomes.toMap()[rule.action].orEmpty()) },
            trailingContent = { IconButton({ model.update(model.settings.copy(rules = rules - rule)) }) { Icon(Icons.Outlined.Close, "Remove") } })
    }
    Section("New filter")
    ChoiceRow("When", field, fields) { field = it }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("contains") }, singleLine = true)
    ChoiceRow("Then", action, outcomes) { action = it }
    Button({ model.update(model.settings.copy(rules = rules + Rule(field, text.trim(), action))); text = "" },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp), enabled = text.isNotBlank()) { Text("Add filter") }
}

@Composable
private fun AiPage(model: Model) {
    val config = model.ai
    val id = config.provider
    var models by remember(id) { mutableStateOf<List<String>>(emptyList()) }
    var key by remember(id) { mutableStateOf("") }
    var agreeing by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val field = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)

    Text("Summaries, translation, reply drafts and rewriting use your own account with an AI service. " +
        "The text of the message you choose is sent to that service only when you press one of those buttons.",
        Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall)
    ChoiceRow("AI service", id, listOf("" to "Off") + Ai.providers.map { it.key to it.value.label }) { chosen ->
        if (chosen.isEmpty() || chosen in config.consent) model.update(config.copy(provider = chosen)) else agreeing = chosen
    }
    if (id.isNotEmpty()) {
        if (id == "custom") OutlinedTextField(config.customUrl, {
            // a new address must never receive the old key
            model.update(config.copy(customUrl = it.trim(), keys = config.keys - "custom", consent = config.consent - "custom"))
        }, field, label = { Text("Server address (https://…)") }, singleLine = true)
        val saved = !config.keys[id].isNullOrEmpty()
        OutlinedTextField(key, { key = it }, field, label = { Text(if (saved) "API key saved — type to replace it" else "API key") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Button({ model.update(config.copy(keys = config.keys + (id to key.trim()))); key = ""; model.message = "Key saved, encrypted" },
                enabled = key.isNotBlank()) { Text("Save key") }
            if (saved) OutlinedButton({ model.update(config.copy(keys = config.keys - id)) }) { Text("Delete key") }
        }
        ListItem({ Text("Model") }, Modifier.clickable { model.task({ Ai.models(model.ai, id) }) { models = it; choosing = true } },
            supportingContent = { Text(config.models[id] ?: "Choose a model") })
    }
    if (choosing) AlertDialog({ choosing = false }, title = { Text("Choose a model") },
        confirmButton = { TextButton({ choosing = false }) { Text("Cancel") } },
        text = {
            LazyColumn {
                items(models) { name ->
                    Text(name, Modifier.fillMaxWidth().clickable { choosing = false; model.update(model.ai.copy(models = model.ai.models + (id to name))) }
                        .padding(vertical = 10.dp))
                }
            }
        })
    agreeing?.let { chosen ->
        val label = Ai.providers.getValue(chosen).label
        Confirm("Use $label?", "When you ask for a summary, translation, draft or rewrite, the text of that message is sent to $label under your account, " +
            "and their terms and prices apply.", "Agree", { agreeing = null }) {
            model.update(model.ai.copy(provider = chosen, consent = model.ai.consent + chosen))
        }
    }
}
