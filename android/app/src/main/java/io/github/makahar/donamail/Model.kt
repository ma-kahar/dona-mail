package io.github.makahar.donamail

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.UnknownHostException
import java.util.UUID

sealed interface Screen {
    data object Home : Screen
    data object AddAccount : Screen
    data class Reading(val body: Body) : Screen
    data class Writing(val from: String, val draft: Draft, val id: String, val quoted: String = "") : Screen
    data class Options(val page: String = "", val account: String = "") : Screen
    data class EditEvent(val event: Event) : Screen
    data class EditContact(val contact: Contact) : Screen
    class Viewing(val name: String, val type: String, val data: ByteArray) : Screen
}

enum class Tab { Mail, Calendar, Contacts }

const val MAX_FILES = 20 * 1024 * 1024

class Model(app: Application) : AndroidViewModel(app) {
    val store = Store(app)

    var accounts by mutableStateOf(store.accounts()); private set
    var settings by mutableStateOf(store.settings()); private set
    var events by mutableStateOf(store.events()); private set
    var contacts by mutableStateOf(store.contacts()); private set
    var drafts by mutableStateOf(store.drafts()); private set
    var ai by mutableStateOf(store.ai()); private set
    var screen by mutableStateOf<Screen>(if (accounts.isEmpty()) Screen.AddAccount else Screen.Home)
    var tab by mutableStateOf(Tab.Mail)
    /** null = the inboxes of all accounts together */
    var account by mutableStateOf(accounts.singleOrNull()?.address); private set
    var folder by mutableStateOf("INBOX"); private set
    var folders by mutableStateOf<List<String>>(emptyList()); private set
    var rows by mutableStateOf<List<Header>>(emptyList()); private set
    var selected by mutableStateOf<Set<String>>(emptySet())
    var query by mutableStateOf("")
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    /** the answer of an AI task on the open message */
    var answer by mutableStateOf<Pair<String, String>?>(null)
    private var limit = 50
    private var loading: Job? = null
    private var ahead: Job? = null
    private var opening: Job? = null

    init {
        // connections made over the old network would only be found dead after a long wait
        app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = Pool.clear()
        })
        if (accounts.isNotEmpty()) { NewMail.schedule(app); refresh() }
    }

    private fun explain(error: Throwable): String = when {
        generateSequence(error) { it.cause }.any { it is UnknownHostException } -> "Cannot reach the server. Check your internet connection."
        error is jakarta.mail.AuthenticationFailedException -> "The server refused the sign-in. Check the password; Gmail, Yahoo and iCloud need an app password."
        else -> error.message?.take(300) ?: "Something went wrong."
    }

    /** Runs slow work off the screen thread and shows what went wrong. */
    fun <T> task(work: () -> T, done: (T) -> Unit = {}) {
        viewModelScope.launch {
            busy = true
            try {
                done(withContext(Dispatchers.IO) { work() })
            } catch (error: Exception) {
                message = explain(error)
            } finally {
                busy = false
            }
        }
    }

    private fun byAddress(address: String) = accounts.first { it.address == address }
    fun <T> box(address: String, retry: Boolean = true, lane: String = "read", work: (Mailbox) -> T): T =
        Pool.use(byAddress(address), lane, store.screening(), retry, work)

    // ---------- the list ----------

    private val cacheKey get() = "${account ?: "*"}/$folder"

    fun show(chosen: String?, name: String = "INBOX") {
        val address = chosen ?: accounts.singleOrNull()?.address      // one account: show its folders
        if (address != account) folders = emptyList()
        account = address
        folder = name
        rows = emptyList()
        selected = emptySet()
        query = ""
        limit = 50
        tab = Tab.Mail
        screen = Screen.Home
        refresh()
    }

    fun more() { limit += 50; refresh() }

    fun refresh() {
        loading?.cancel()
        val chosen = accounts.filter { account == null || it.address == account }
        val name = folder
        val one = account
        val words = query.trim()
        val key = cacheKey
        val amount = limit
        loading = viewModelScope.launch {
            busy = true
            try {
                if (rows.isEmpty() && words.isEmpty()) rows = withContext(Dispatchers.IO) { store.cached(key) }
                val shown = rows
                val old = shown.associate { it.key to it.preview }
                var names = folders
                var problem: String? = null
                val found = withContext(Dispatchers.IO) {
                    val screening = store.screening()
                    chosen.flatMap { mailbox ->
                        runCatching {
                            Pool.use(mailbox, "list", screening) { box ->
                                if (one != null) names = box.folders()
                                val list = box.list(name, amount, words)
                                if (name == "INBOX" && words.isEmpty()) filter(box, list, settings) else list
                            }
                        }.getOrElse { problem = "${mailbox.address}: ${explain(it)}"; shown.filter { r -> r.account == mailbox.address } }
                    }.sortedByDescending { it.date }.map { it.copy(preview = old[it.key].orEmpty()) }
                }
                rows = found
                folders = names
                problem?.let { message = it }
                busy = false
                if (settings.preview) {
                    val previews = withContext(Dispatchers.IO) {
                        found.filter { it.preview.isEmpty() }.take(30).groupBy { it.account }.flatMap { (address, mails) ->
                            runCatching { box(address, lane = "list") { it.previews(name, mails.map { m -> m.uid }) } }
                                .getOrDefault(emptyMap()).map { "$address/$name/${it.key}" to it.value }
                        }.toMap()
                    }
                    rows = rows.map { it.copy(preview = previews[it.key] ?: it.preview) }
                }
                if (words.isEmpty()) {
                    val latest = rows
                    withContext(Dispatchers.IO) { store.cache(key, latest) }
                }
                downloadAhead(rows.take(25))
            } finally {
                busy = false
            }
        }
    }

    /** Fetches the newest messages before they are tapped, without marking them read. */
    private fun downloadAhead(newest: List<Header>) {
        ahead?.cancel()
        ahead = viewModelScope.launch(Dispatchers.IO) {
            newest.filterNot { store.hasBody(it) }.groupBy { it.account to it.folder }.forEach { (where, list) ->
                val (address, name) = where
                runCatching {
                    val sizes = box(address, lane = "ahead") { it.sizes(name, list.map { m -> m.uid }) }
                    for (row in list) {
                        ensureActive()
                        if ((sizes[row.uid] ?: Int.MAX_VALUE) <= 2_000_000)
                            runCatching { store.saveBody(box(address, lane = "ahead") { it.open(name, row.uid, false) }) }
                    }
                }
            }
            store.trimBodies()
        }
    }

    private fun change(mails: List<Header>, work: (Header) -> Header?) {
        val keys = mails.map { it.key }.toSet()
        rows = rows.mapNotNull { if (it.key in keys) work(it) else it }
        selected = selected - keys
    }

    /** action: seen, unseen, flag, unflag, archive, trash, junk, or move:<folder>. */
    fun act(mails: List<Header>, action: String) {
        if (mails.isEmpty()) return
        val before = rows
        val stays = action in listOf("seen", "unseen", "flag", "unflag")
        when (action) {
            "seen", "unseen" -> change(mails) { it.copy(seen = action == "seen") }
            "flag", "unflag" -> change(mails) { it.copy(flagged = action == "flag") }
            else -> change(mails) { null }
        }
        if (screen is Screen.Reading && (!stays || action == "unseen")) screen = Screen.Home
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    mails.groupBy { it.account to it.folder }.forEach { (where, list) ->
                        val (address, name) = where
                        val uids = list.map { it.uid }
                        box(address) {
                            when (action) {
                                "seen", "unseen" -> it.setFlag(name, uids, "seen", action == "seen")
                                "flag", "unflag" -> it.setFlag(name, uids, "flagged", action == "flag")
                                "archive" -> it.archive(name, uids)
                                "trash" -> it.delete(name, uids)
                                "junk" -> it.junk(name, uids)
                                else -> it.move(name, uids, action.removePrefix("move:"))
                            }
                        }
                    }
                }
                when (action) {
                    "archive" -> message = "Archived"
                    "trash" -> message = "Deleted"
                    "junk" -> message = "Moved to junk"
                    else -> if (action.startsWith("move:")) message = "Moved"
                }
            } catch (error: Exception) {
                rows = before
                message = explain(error)
            }
        }
    }

    fun createFolder(name: String) {
        val address = account ?: return
        task({ box(address, retry = false) { it.createFolder(name); it.folders() } }) { folders = it }
    }

    // ---------- accounts ----------

    fun addAccount(new: Account) {
        if (accounts.any { it.address.equals(new.address, true) }) { message = "That account is already added."; return }
        task({
            Mailbox(new).use { box -> box.check(); store.setLastSeen(new.address, box.list("INBOX", 1).firstOrNull()?.uid ?: 0) }
        }) {
            accounts = accounts + new
            store.save(accounts)
            val profile = store.profile(new.address)
            store.save(new.address, profile.copy(davUrl = profile.davUrl.ifEmpty { Dav.servers[new.imap.host].orEmpty() }))
            NewMail.schedule(getApplication())
            show(null)
        }
    }

    fun rename(address: String, name: String) {
        accounts = accounts.map { if (it.address == address) it.copy(name = name) else it }
        store.save(accounts)
    }

    fun removeAccount(address: String) {
        accounts = accounts.filter { it.address != address }
        store.save(accounts)
        store.forget(address)
        store.clearCache()
        Pool.clear(address)
        if (accounts.isEmpty()) { rows = emptyList(); account = null; screen = Screen.AddAccount } else show(null)
    }

    fun update(new: Settings) {
        val rescan = new.scan != settings.scan || new.safe != settings.safe || new.blocked != settings.blocked
        settings = new
        store.save(new)
        if (rescan) { store.clearCache(); refresh() }
    }

    fun update(config: AiConfig) { ai = config; store.save(config) }

    fun block(address: String, blocked: Boolean) {
        val entry = address.lowercase()
        if (accounts.any { it.address.equals(entry, true) }) { message = "That is your own address."; return }
        update(settings.copy(blocked = settings.blocked - entry + if (blocked) listOf(entry) else emptyList(),
            safe = if (blocked) settings.safe - entry else settings.safe))
        message = if (blocked) "Blocked $entry" else "Unblocked $entry"
    }

    fun trust(address: String) {
        val entry = address.lowercase()
        update(settings.copy(safe = settings.safe - entry + entry, blocked = settings.blocked - entry))
        message = "Trusted $entry"
        (screen as? Screen.Reading)?.let { open(it.body.header) }
    }

    // ---------- reading and writing ----------

    /** Shows the screen at once; the message is usually here already. */
    fun open(row: Header) {
        answer = null
        opening?.cancel()
        screen = Screen.Reading(Body(row, "", row.preview, "", "", "", "", emptyList(), loading = true))
        opening = viewModelScope.launch {
            fun showing() = (screen as? Screen.Reading)?.body?.header?.key == row.key
            try {
                val body = withContext(Dispatchers.IO) {
                    store.body(row) ?: box(row.account) { it.open(row.folder, row.uid, false) }.also { store.saveBody(it) }
                }
                if (!showing()) return@launch
                screen = Screen.Reading(body.copy(header = body.header.copy(seen = true, flagged = row.flagged)))
                if (!row.seen) {
                    rows = rows.map { if (it.key == row.key) it.copy(seen = true) else it }
                    withContext(Dispatchers.IO) { box(row.account) { it.setFlag(row.folder, listOf(row.uid), "seen", true) } }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                if (showing() && (screen as Screen.Reading).body.loading) screen = Screen.Home
                message = explain(error)
            }
        }
    }

    private fun signature(from: String, reply: Boolean): String {
        val p = store.profile(from)
        val use = if (reply) p.signatureReply else p.signatureNew
        var html = if (p.signature.isNotBlank() && use) "<div><br></div><div id=\"dona-signature\">${p.signature}</div>" else ""
        if (p.noticeOn && p.notice.isNotBlank()) html += Signature.notice(p.notice)
        return html
    }

    private fun words(text: String) =
        if (text.isEmpty()) "<div><br></div>" else "<div>${Signature.escape(text).replace("\n", "<br>")}</div>"

    private fun write(from: String, draft: Draft, quoted: String = "") {
        screen = Screen.Writing(from, draft, UUID.randomUUID().toString(), quoted)
    }

    fun compose(to: String = "", subject: String = "", text: String = "", files: List<OutFile> = emptyList()) {
        val sender = account ?: accounts.firstOrNull()?.address ?: return
        write(sender, Draft(to = to, subject = subject, html = words(text) + signature(sender, false), files = files))
    }

    private fun quote(body: Body): String {
        val h = body.header
        val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(h.date))
        val head = listOf("From" to "${h.fromName} <${h.fromAddress}>", "Sent" to date, "To" to h.to, "Subject" to h.subject)
            .joinToString("") { "<b>${it.first}:</b> ${Signature.escape(it.second)}<br>" }
        // only words, lists, tables and links of the original go into the editor, which can run scripts
        val original = if (body.html.isNotEmpty()) Jsoup.clean(body.html, Safelist.relaxed().removeTags("img"))
        else Signature.escape(body.text).replace("\n", "<br>")
        return "<hr><div>$head</div><div><br></div><div>$original</div>"
    }

    fun reply(body: Body, all: Boolean, start: String = "") {
        val head = body.header
        val to = body.replyTo.ifBlank { "${head.fromName} <${head.fromAddress}>" }
        val others = if (!all) "" else listOf(head.to, body.cc).filter { it.isNotBlank() }.joinToString(", ")
            .split(",").map { it.trim() }
            .filterNot { it.isEmpty() || it.contains(head.account, true) || it.contains(head.fromAddress, true) }.joinToString(", ")
        val subject = if (head.subject.startsWith("Re:", true)) head.subject else "Re: ${head.subject}"
        write(head.account, Draft(to, others, subject = subject, html = words(start) + signature(head.account, true),
            inReplyTo = body.messageId, references = "${body.references} ${body.messageId}".trim()), quote(body))
    }

    fun forward(body: Body) {
        val head = body.header
        task({ box(head.account) { box -> body.attachments.map { OutFile(it.name, it.type, box.attachment(head.folder, head.uid, it.index)) } } }) { files ->
            write(head.account, Draft(subject = "Fwd: ${head.subject}", html = words("") + signature(head.account, true), files = files), quote(body))
        }
    }

    fun read(uri: Uri): OutFile? {
        val resolver = getApplication<Application>().contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "attachment"
        val data = runCatching {
            resolver.openInputStream(uri)!!.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(65536)
                while (out.size() <= MAX_FILES) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                out.toByteArray()
            }
        }.getOrNull()
        if (data == null || data.size > MAX_FILES) { message = "Attachments can be 20 MB at most."; return null }
        return OutFile(name, resolver.getType(uri) ?: "application/octet-stream", data)
    }

    fun send(from: String, draft: Draft, id: String) = task({ box(from) { it.send(draft) } }) {
        discard(id)
        screen = Screen.Home
        message = "Message sent"
    }

    fun openDraft(saved: SavedDraft) { screen = Screen.Writing(saved.from, saved.draft, saved.id) }

    fun saveDraft(id: String, from: String, draft: Draft) {
        drafts = listOf(SavedDraft(id, from, draft, System.currentTimeMillis())) + drafts.filterNot { it.id == id }
        store.saveDrafts(drafts)
    }

    fun discard(id: String) {
        if (drafts.none { it.id == id }) return
        drafts = drafts.filterNot { it.id == id }
        store.saveDrafts(drafts)
    }

    // ---------- attachments ----------

    private fun fetch(body: Body, file: Attachment) = box(body.header.account) { it.attachment(body.header.folder, body.header.uid, file.index) }

    fun view(body: Body, file: Attachment) = task({ fetch(body, file) }) { data ->
        val name = file.name.lowercase()
        when {
            name.endsWith(".ics") -> {
                val found = Pim.readIcs(data.decodeToString())
                if (found.isEmpty()) message = "No event was found in that file." else screen = Screen.EditEvent(found.first())
            }
            name.endsWith(".vcf") -> {
                val found = Pim.readVcards(data.decodeToString())
                if (found.isEmpty()) message = "No contact was found in that file." else screen = Screen.EditContact(found.first())
            }
            else -> screen = Screen.Viewing(file.name, file.type, data)
        }
    }

    fun export(name: String, data: ByteArray, target: Uri) = task({
        getApplication<Application>().contentResolver.openOutputStream(target)!!.use { it.write(data) }
    }) { message = "Saved $name" }

    fun saveAttachment(body: Body, file: Attachment, target: Uri) = task({
        getApplication<Application>().contentResolver.openOutputStream(target)!!.use { it.write(fetch(body, file)) }
    }) { message = "Saved ${file.name}" }

    /** A copy another app may read, to open a file the app cannot show itself. */
    fun share(name: String, data: ByteArray): Uri {
        val context = getApplication<Application>()
        val folder = File(context.cacheDir, "open").apply { deleteRecursively(); mkdirs() }
        val file = File(folder, name.replace('/', '_'))
        file.writeBytes(data)
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    // ---------- calendar and contacts ----------

    fun save(event: Event) {
        events = events.filterNot { it.id == event.id } + event
        store.saveEvents(events)
        Reminders.schedule(getApplication())
        screen = Screen.Home
        tab = Tab.Calendar
    }

    fun delete(event: Event) {
        events = events.filterNot { it.id == event.id }
        store.saveEvents(events)
        Reminders.schedule(getApplication())
        screen = Screen.Home
    }

    fun save(contact: Contact) {
        contacts = contacts.filterNot { it.id == contact.id } + contact
        store.saveContacts(contacts)
        screen = Screen.Home
        tab = Tab.Contacts
    }

    fun delete(contact: Contact) {
        contacts = contacts.filterNot { it.id == contact.id }
        store.saveContacts(contacts)
        screen = Screen.Home
    }

    fun importEvents(uri: Uri) {
        val file = read(uri) ?: return
        val found = Pim.readIcs(file.data.decodeToString())
        val have = events.map { Triple(it.title, it.start, it.end) }.toSet()
        events = events + found.filterNot { Triple(it.title, it.start, it.end) in have }
        store.saveEvents(events)
        Reminders.schedule(getApplication())
        message = "${found.size} events read"
    }

    fun importContacts(uri: Uri) {
        val file = read(uri) ?: return
        val text = file.data.decodeToString()
        val found = if (file.name.endsWith(".csv", true)) Pim.readCsv(text) else Pim.readVcards(text)
        val have = contacts.flatMap { it.emails.map(String::lowercase) }.toSet()
        val fresh = found.filterNot { c -> c.emails.isNotEmpty() && c.emails.all { it.lowercase() in have } }
        contacts = contacts + fresh
        store.saveContacts(contacts)
        message = "${fresh.size} contacts added"
    }

    fun sync(address: String) {
        val profile = store.profile(address)
        task({ Dav.run(store, byAddress(address), profile.davUrl, settings.davPrimary == address) }) {
            events = store.events()
            contacts = store.contacts()
            Reminders.schedule(getApplication())
            message = "Calendar and contacts are up to date"
        }
    }

    /** Addresses to suggest while a recipient is typed. */
    fun suggest(typed: String): List<String> {
        val part = typed.substringAfterLast(',').trim()
        if (part.length < 2 || part.endsWith(">")) return emptyList()
        val known = contacts.flatMap { c -> c.emails.map { "${c.name} <$it>" } } +
            rows.filter { it.verdict.level.isEmpty() && !it.verdict.spam }.map { "${it.fromName} <${it.fromAddress}>" }
        return known.distinctBy { it.substringAfter('<').lowercase() }
            .filter { it.contains(part, true) && !it.substringAfter('<').trimEnd('>').equals(part, true) }.take(5)
    }

    // ---------- AI ----------

    fun assist(title: String, kind: String, text: String, option: String) {
        val config = ai
        task({ Ai.task(config, kind, text, option) }) { answer = title to it }
    }
}
