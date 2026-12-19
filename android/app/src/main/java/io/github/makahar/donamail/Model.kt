package io.github.makahar.donamail

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.UnknownHostException

sealed interface Screen {
    data object Inbox : Screen
    data object AddAccount : Screen
    data object Settings : Screen
    data class Reading(val body: Body) : Screen
    data class Writing(val from: String, val draft: Draft) : Screen
}

class Model(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var accounts by mutableStateOf(store.accounts()); private set
    var screen by mutableStateOf<Screen>(if (accounts.isEmpty()) Screen.AddAccount else Screen.Inbox)
    /** null = the inboxes of all accounts together */
    var account by mutableStateOf<String?>(null); private set
    var folder by mutableStateOf("INBOX"); private set
    var folders by mutableStateOf<List<String>>(emptyList()); private set
    var rows by mutableStateOf<List<Header>>(emptyList()); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    private var loading: Job? = null

    init {
        if (accounts.isNotEmpty()) { NewMail.schedule(app); refresh() }
    }

    private fun explain(error: Throwable): String = when {
        generateSequence(error) { it.cause }.any { it is UnknownHostException } -> "Cannot find that server. Check the name and your internet connection."
        error is jakarta.mail.AuthenticationFailedException -> "The server refused the sign-in. Gmail, Yahoo and iCloud need an app password."
        else -> error.message?.take(200) ?: "Something went wrong."
    }

    /** Runs network work off the screen thread and shows what went wrong. */
    private fun run(work: () -> Unit, done: () -> Unit = {}) = viewModelScope.launch {
        busy = true
        try {
            withContext(Dispatchers.IO) { work() }
            done()
        } catch (error: Exception) {
            message = explain(error)
        } finally {
            busy = false
        }
    }

    private fun byAddress(address: String) = accounts.first { it.address == address }

    fun show(address: String?, name: String = "INBOX") {
        account = address
        folder = name
        rows = emptyList()
        folders = emptyList()
        screen = Screen.Inbox
        refresh()
    }

    fun refresh() {
        loading?.cancel()
        val chosen = accounts.filter { account == null || it.address == account }
        val name = folder
        val one = account
        loading = viewModelScope.launch {
            busy = true
            try {
                val (found, names, problem) = withContext(Dispatchers.IO) {
                    var names = emptyList<String>()
                    var problem: String? = null
                    val found = chosen.flatMap { account ->
                        runCatching {
                            Mailbox(account).use { box ->
                                if (one != null) names = box.folders()
                                box.list(name)
                            }
                        }.getOrElse { problem = "${account.address}: ${explain(it)}"; emptyList() }
                    }.sortedByDescending { it.date }
                    Triple(found, names, problem)
                }
                rows = found
                folders = names
                problem?.let { message = it }
            } finally {
                busy = false
            }
        }
    }

    fun addAccount(new: Account) {
        if (accounts.any { it.address.equals(new.address, true) }) { message = "That account is already added."; return }
        run({ Mailbox(new).use { box -> box.check(); store.setLastSeen(new.address, box.list("INBOX", 1).firstOrNull()?.uid ?: 0) } }) {
            accounts = accounts + new
            store.save(accounts)
            NewMail.schedule(getApplication())
            show(null)
        }
    }

    fun removeAccount(address: String) {
        accounts = accounts.filter { it.address != address }
        store.save(accounts)
        store.forget(address)
        if (accounts.isEmpty()) { rows = emptyList(); account = null; screen = Screen.AddAccount } else show(null)
    }

    fun open(row: Header) {
        var body: Body? = null
        run({ body = Mailbox(byAddress(row.account)).use { it.open(row.folder, row.uid) } }) {
            rows = rows.map { if (it.uid == row.uid && it.account == row.account) it.copy(seen = true) else it }
            screen = Screen.Reading(body!!)
        }
    }

    fun delete(row: Header) = remove(row, "Deleted") { it.delete(row.folder, row.uid) }

    fun junk(row: Header) = remove(row, "Moved to junk") { it.junk(row.folder, row.uid) }

    private fun remove(row: Header, said: String, work: (Mailbox) -> Unit) {
        run({ Mailbox(byAddress(row.account)).use(work) }) {
            rows = rows.filterNot { it.uid == row.uid && it.account == row.account }
            screen = Screen.Inbox
            message = said
        }
    }

    fun compose(draft: Draft = Draft(), from: String? = null) {
        val sender = from ?: account ?: accounts.firstOrNull()?.address ?: return
        screen = Screen.Writing(sender, draft)
    }

    fun reply(body: Body, all: Boolean) {
        val head = body.header
        val to = body.replyTo.ifBlank { head.fromAddress }
        val others = if (all) listOf(head.to, body.cc).filter { it.isNotBlank() }.joinToString(", ")
            .split(",").map { it.trim() }.filterNot { it.contains(head.account, true) || it.isEmpty() }.joinToString(", ") else ""
        val subject = if (head.subject.startsWith("Re:", true)) head.subject else "Re: ${head.subject}"
        val quoted = body.text.lineSequence().joinToString("\n") { "> $it" }
        compose(Draft(to, others, subject, "\n\n${head.fromName} wrote:\n$quoted", body.messageId), head.account)
    }

    fun forward(body: Body) {
        val head = body.header
        var files = emptyList<OutFile>()
        run({
            files = Mailbox(byAddress(head.account)).use { box ->
                body.attachments.map { OutFile(it.name, it.type, box.attachment(head.folder, head.uid, it.index)) }
            }
        }) {
            compose(Draft(subject = "Fwd: ${head.subject}",
                text = "\n\n---------- Forwarded message ----------\nFrom: ${head.fromName} <${head.fromAddress}>\nSubject: ${head.subject}\n\n${body.text}",
                files = files), head.account)
        }
    }

    fun send(from: String, draft: Draft) = run({ Mailbox(byAddress(from)).use { it.send(draft) } }) {
        screen = Screen.Inbox
        message = "Message sent"
    }

    fun save(body: Body, attachment: Attachment, target: Uri) = run({
        val head = body.header
        val data = Mailbox(byAddress(head.account)).use { it.attachment(head.folder, head.uid, attachment.index) }
        getApplication<Application>().contentResolver.openOutputStream(target)!!.use { it.write(data) }
    }) { message = "Saved ${attachment.name}" }
}
