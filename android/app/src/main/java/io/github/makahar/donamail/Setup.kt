@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.makahar.donamail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The first thing seen: what the app is, and the one way into the inbox. */
@Composable
private fun Welcome(notices: Notices, start: () -> Unit) {
    Scaffold(snackbarHost = notices) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 72.dp).size(104.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), Alignment.Center) {
                Icon(Icons.Outlined.Mail, null, Modifier.size(52.dp), MaterialTheme.colorScheme.onPrimary)
            }
            Text("Welcome to Dona Mail", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text("Your mail, calendar and contacts in one private app. Add your email account to open your inbox.",
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
                listOf(Icons.Outlined.Mail to "Server settings are found from your address",
                    Icons.Outlined.Lock to "Your password stays encrypted on this phone",
                    Icons.Outlined.People to "Calendar, contacts and several accounts together").forEach { (icon, text) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Button(start, Modifier.fillMaxWidth().height(52.dp)) { Text("Add your email account") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** First the address; the servers are found from it; then the password. */
@Composable
fun AddAccountScreen(model: Model, notices: Notices) {
    var address by rememberSaveable { mutableStateOf("") }
    // 0 is the welcome page, shown until there is an account
    var step by rememberSaveable { mutableIntStateOf(if (model.accounts.isEmpty()) 0 else 1) }
    var password by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var shown by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var imapHost by rememberSaveable { mutableStateOf("") }
    var imapPort by rememberSaveable { mutableStateOf("993") }
    var smtpHost by rememberSaveable { mutableStateOf("") }
    var smtpPort by rememberSaveable { mutableStateOf("465") }
    var user by rememberSaveable { mutableStateOf("") }
    val email = address.trim()
    val domain = Discover.domainPart(email)

    fun discover() {
        if (!Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(email)) { model.message = "Type your full email address."; return }
        model.task({ Discover.find(email) }) { found ->
            if (found != null) {
                imapHost = found.imap.host; imapPort = found.imap.port.toString()
                smtpHost = found.smtp.host; smtpPort = found.smtp.port.toString()
                user = found.username
                source = found.source
                advanced = false
            } else {
                imapHost = "imap.$domain"; imapPort = "993"
                smtpHost = "smtp.$domain"; smtpPort = "465"
                source = ""
                advanced = true
            }
            step = 2
        }
    }

    fun submit() {
        if (password.isEmpty()) { model.message = "Type the password."; return }
        fun server(host: String, port: String): Server? {
            val number = port.toIntOrNull()?.takeIf { it in 1..65535 }
            // 993 and 465 are encrypted from the start; other ports switch to encryption with STARTTLS
            return if (host.isBlank() || number == null) null else Server(host.trim(), number, if (number == 993 || number == 465) "ssl" else "starttls")
        }
        val imap = server(imapHost, imapPort)
        val smtp = server(smtpHost, smtpPort)
        if (imap == null || smtp == null) { advanced = true; model.message = "Fill in the server names and ports."; return }
        val secret = if (imap.host == "imap.gmail.com") password.replace(" ", "") else password      // app passwords are shown with spaces
        model.addAccount(Account(email, name.trim(), secret, imap, smtp, user.trim()))
    }

    val canStepBack = step == 2 || step == 1 && model.accounts.isEmpty()
    BackHandler(canStepBack) { step-- }
    if (step == 0) {
        Welcome(notices) { step = 1 }
        return
    }
    Scaffold(snackbarHost = notices, topBar = {
        TopAppBar(title = {}, navigationIcon = {
            if (canStepBack) Back { step-- } else Back { model.screen = Screen.Home }
        })
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 12.dp).size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), Alignment.Center) {
                Icon(Icons.Outlined.Mail, null, Modifier.size(42.dp), MaterialTheme.colorScheme.onPrimary)
            }
            Text(if (step == 1) "Add your account" else "Sign in", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(if (step == 1) "Type your email address. The server settings are found for you." else email,
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (step == 1) {
                OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Email address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { discover() }))
                Button({ discover() }, Modifier.fillMaxWidth().height(50.dp), enabled = !model.busy) {
                    Text(if (model.busy) "Finding your settings…" else "Continue")
                }
                Text("Your password stays encrypted on this phone.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                if (domain in listOf("gmail.com", "googlemail.com", "yahoo.com", "icloud.com", "me.com") || imapHost == "imap.gmail.com")
                    Text("This provider needs an app password, not your normal password. Create one in your account's security settings.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (imapHost == "outlook.office365.com")
                    Text("Microsoft has stopped passwords over IMAP for many mailboxes, so sign-in may be refused.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton({ shown = !shown }) { Text(if (shown) "Hide" else "Show") } })
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
                if (source.isNotEmpty()) Card(Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            Text("Settings found", fontWeight = FontWeight.Bold)
                        }
                        Text("Incoming $imapHost:$imapPort\nOutgoing $smtpHost:$smtpPort", style = MaterialTheme.typography.bodySmall)
                        Text("From $source", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else Text("No settings were found for $domain. Check these with your provider.", style = MaterialTheme.typography.bodySmall)
                TextButton({ advanced = !advanced }) { Text(if (advanced) "Hide server settings" else "Change server settings") }
                if (advanced) {
                    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
                    OutlinedTextField(imapHost, { imapHost = it; source = "" }, Modifier.fillMaxWidth(), label = { Text("IMAP server") }, singleLine = true)
                    OutlinedTextField(imapPort, { imapPort = it; source = "" }, Modifier.fillMaxWidth(), label = { Text("IMAP port") }, keyboardOptions = number, singleLine = true)
                    OutlinedTextField(smtpHost, { smtpHost = it; source = "" }, Modifier.fillMaxWidth(), label = { Text("SMTP server") }, singleLine = true)
                    OutlinedTextField(smtpPort, { smtpPort = it; source = "" }, Modifier.fillMaxWidth(), label = { Text("SMTP port") }, keyboardOptions = number, singleLine = true)
                    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("User name (if not the address)") }, singleLine = true)
                }
                Button({ submit() }, Modifier.fillMaxWidth().height(50.dp), enabled = !model.busy) {
                    Text(if (model.busy) "Signing in…" else "Sign in")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
