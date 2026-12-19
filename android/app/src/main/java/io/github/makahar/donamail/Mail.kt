package io.github.makahar.donamail

import jakarta.activation.DataHandler
import jakarta.mail.Address
import jakarta.mail.FetchProfile
import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.Message
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.UIDFolder
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.internet.MimeUtility
import jakarta.mail.search.BodyTerm
import jakarta.mail.search.FromStringTerm
import jakarta.mail.search.OrTerm
import jakarta.mail.search.RecipientStringTerm
import jakarta.mail.search.SearchTerm
import jakarta.mail.search.SubjectTerm
import jakarta.mail.util.ByteArrayDataSource
import org.eclipse.angus.mail.imap.IMAPBodyPart
import org.eclipse.angus.mail.imap.IMAPFolder
import org.eclipse.angus.mail.imap.IMAPMessage
import org.eclipse.angus.mail.imap.IMAPStore
import org.jsoup.Jsoup
import java.io.Closeable
import java.util.Base64
import java.util.Date
import java.util.Properties

/** "ssl" or "starttls". "none" exists only for the tests against a server on this computer. */
data class Server(val host: String, val port: Int, val security: String)

data class Account(
    val address: String, val name: String, val password: String, val imap: Server, val smtp: Server, val username: String = "",
) {
    val login get() = username.ifBlank { address }
}

data class Header(
    val account: String, val folder: String, val uid: Long, val fromName: String, val fromAddress: String,
    val to: String, val subject: String, val date: Long, val seen: Boolean, val verdict: Security.Verdict,
    val flagged: Boolean = false, val answered: Boolean = false, val hasFiles: Boolean = false, val preview: String = "",
) {
    val key get() = "$account/$folder/$uid"
}

data class Attachment(val index: Int, val name: String, val type: String, val size: Int)

data class Body(
    val header: Header, val html: String, val text: String, val replyTo: String, val cc: String, val messageId: String,
    val references: String, val attachments: List<Attachment>,
    /** only the heading is here yet */
    val loading: Boolean = false,
)

class OutFile(val name: String, val type: String, val data: ByteArray)

data class Draft(
    val to: String = "", val cc: String = "", val bcc: String = "", val subject: String = "", val html: String = "",
    val inReplyTo: String = "", val references: String = "", val important: Boolean = false, val files: List<OutFile> = emptyList(),
)

/** Who counts as known, trusted or blocked while messages are checked. */
data class Screening(
    val scan: Boolean = true, val safe: List<String> = emptyList(), val blocked: List<String> = emptyList(),
    val known: Map<String, Set<String>> = emptyMap(), val own: Set<String> = emptySet(),
)

/** The words of an HTML message with its line breaks kept. */
fun plainText(html: String): String {
    val page = Jsoup.parse(html)
    page.select("style, script, head").remove()
    page.select("br").after("\n")
    page.select("p, div, li, tr, h1, h2, h3, h4, blockquote").before("\n")
    page.select("li").prepend("- ")
    return page.body().wholeText().replace(Regex("[ \\t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
}

/** One open IMAP connection. Use it from one thread and close it when done. */
class Mailbox(private val account: Account, var screening: Screening = Screening()) : Closeable {
    private val store: IMAPStore

    init {
        val protocol = if (account.imap.security == "ssl") "imaps" else "imap"
        store = Session.getInstance(properties(protocol, account.imap.security)).getStore(protocol) as IMAPStore
        store.connect(account.imap.host, account.imap.port, account.login, account.password)
    }

    override fun close() = store.close()

    fun alive() = store.isConnected

    /** The size of each message on the server, so large ones are left until asked for. */
    fun sizes(folderName: String, uids: List<Long>): Map<Long, Int> = inFolder(folderName, Folder.READ_ONLY) { folder ->
        val messages = found(folder, uids)
        folder.fetch(messages, FetchProfile().apply { add(FetchProfile.Item.SIZE); add(UIDFolder.FetchProfileItem.UID) })
        messages.associate { folder.getUID(it) to (it as MimeMessage).size }
    }

    /** Signs in to the sending server too, so a wrong setting shows before the account is saved. */
    fun check() {
        val protocol = if (account.smtp.security == "ssl") "smtps" else "smtp"
        Session.getInstance(properties(protocol, account.smtp.security)).getTransport(protocol).use {
            it.connect(account.smtp.host, account.smtp.port, account.login, account.password)
        }
    }

    /** Inbox first, then the standard folders, then the rest. */
    fun folders(): List<String> {
        val all = store.defaultFolder.list("*").filter { it.type and Folder.HOLDS_MESSAGES != 0 }.map { it.fullName }
        val order = listOf("inbox", "draft", "sent", "archive", "junk", "spam", "trash", "deleted")
        return all.sortedBy { name -> order.indexOfFirst { name.lowercase().contains(it) }.let { if (it < 0) order.size else it } }
    }

    fun createFolder(name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.none { it.isISOControl() || it in "*%\\\"" }) { "That folder name is not allowed." }
        if (!store.getFolder(clean).create(Folder.HOLDS_MESSAGES)) error("The server did not create the folder.")
    }

    fun special(label: String): String? {
        val names = when (label) {
            "Trash" -> listOf("Trash", "Deleted Items", "Deleted Messages", "Bin")
            "Junk" -> listOf("Junk", "Spam", "Junk Email")
            "Sent" -> listOf("Sent", "Sent Items", "Sent Messages")
            "Archive" -> listOf("Archive", "All Mail")
            else -> listOf(label)
        }
        val all = store.defaultFolder.list("*")
        val attributes = if (label == "Archive") listOf("\\Archive", "\\All") else listOf("\\$label")
        attributes.forEach { wanted ->
            all.firstOrNull { folder -> (folder as IMAPFolder).attributes.any { it.equals(wanted, true) } }?.let { return it.fullName }
        }
        return names.firstNotNullOfOrNull { wanted -> all.firstOrNull { it.name.equals(wanted, true) }?.fullName }
    }

    private fun <T> inFolder(name: String, mode: Int, work: (IMAPFolder) -> T): T {
        val folder = store.getFolder(name) as IMAPFolder
        folder.open(mode)
        return try {
            work(folder)
        } finally {
            if (folder.isOpen) folder.close(false)
        }
    }

    /** The newest [limit] messages; with [query], those the server finds for it. */
    fun list(folderName: String, limit: Int = 50, query: String = ""): List<Header> = inFolder(folderName, Folder.READ_ONLY) { folder ->
        val count = folder.messageCount
        if (count == 0) return@inFolder emptyList()
        val messages: Array<Message> = if (query.isBlank()) folder.getMessages(maxOf(1, count - limit + 1), count) else {
            val term = OrTerm(arrayOf<SearchTerm>(
                FromStringTerm(query), SubjectTerm(query), BodyTerm(query), RecipientStringTerm(Message.RecipientType.TO, query)))
            folder.search(term).toList().takeLast(limit).toTypedArray()
        }
        folder.fetch(messages, FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.FLAGS)
            add(FetchProfile.Item.CONTENT_INFO)
            add(UIDFolder.FetchProfileItem.UID)
            listOf("Reply-To", "Authentication-Results", "X-Spam-Flag", "X-Spam-Status").forEach { add(it) }
        })
        // marked as deleted by another program but not removed yet: not shown
        messages.filterNot { it.isSet(Flags.Flag.DELETED) }.map { header(folder, it as MimeMessage) }.sortedByDescending { it.date }
    }

    /** The first words of each message, read without marking it as read. */
    fun previews(folderName: String, uids: List<Long>): Map<Long, String> = inFolder(folderName, Folder.READ_ONLY) { folder ->
        uids.associateWith { uid ->
            runCatching {
                val message = folder.getMessageByUID(uid) as IMAPMessage
                message.peek = true
                snippet(message)
            }.getOrDefault("")
        }
    }

    private fun snippet(part: Part, depth: Int = 0): String {
        if (depth > 6 || Part.ATTACHMENT.equals(part.disposition, true)) return ""
        if (part.isMimeType("multipart/*")) {
            val parts = part.content as Multipart
            for (i in 0 until parts.count) {
                val found = snippet(parts.getBodyPart(i), depth + 1)
                if (found.isNotEmpty()) return found
            }
            return ""
        }
        if (!part.isMimeType("text/plain") && !part.isMimeType("text/html") || part.size > 300_000) return ""
        val raw = read(part)
        val text = if (part.isMimeType("text/html")) Jsoup.parse(raw).text() else raw
        return text.lineSequence().filterNot { it.startsWith(">") }.joinToString(" ").replace(Regex("\\s+"), " ").trim().take(120)
    }

    private fun header(
        folder: IMAPFolder, message: MimeMessage, html: String = "", text: String = "", files: List<String> = emptyList(),
    ): Header {
        val from = message.from?.firstOrNull() as? InternetAddress
        val name = from?.personal.orEmpty()
        val address = from?.address.orEmpty()
        val subject = message.subject.orEmpty()
        val spam = message.getHeader("X-Spam-Flag", null)?.trim().equals("yes", true) ||
            message.getHeader("X-Spam-Status", null)?.trim()?.startsWith("yes", true) == true
        val verdict = Security.analyse(
            name, address, message.getHeader("Reply-To", null).orEmpty(), subject, html, text, files,
            Security.authentication(message.getHeader("Authentication-Results")?.firstOrNull(), account.imap.host, account.address),
            spam, screening.own + account.address, screening.safe, screening.blocked, screening.known, screening.scan,
        )
        return Header(
            account.address, folder.fullName, folder.getUID(message), name.ifBlank { address }, address,
            line(message.getRecipients(Message.RecipientType.TO)), subject.ifBlank { "(no subject)" },
            (message.sentDate ?: message.receivedDate ?: Date(0)).time, message.isSet(Flags.Flag.SEEN), verdict,
            message.isSet(Flags.Flag.FLAGGED), message.isSet(Flags.Flag.ANSWERED),
            files.isNotEmpty() || runCatching { message.isMimeType("multipart/mixed") }.getOrDefault(false),
        )
    }

    private fun line(addresses: Array<Address>?) = addresses.orEmpty().joinToString(", ") { (it as InternetAddress).toUnicodeString() }

    private class Content {
        var html = ""
        var text = ""
        val files = mutableListOf<Part>()
        val inline = mutableMapOf<String, Part>()      // Content-ID -> picture shown inside the message
    }

    private fun walk(part: Part, into: Content, depth: Int = 0) {
        if (depth > 12) return
        val id = (part as? MimeBodyPart)?.contentID ?: (part as? IMAPBodyPart)?.contentID
        when {
            id != null && part.isMimeType("image/*") && !Part.ATTACHMENT.equals(part.disposition, true) ->
                into.inline[id.trim('<', '>')] = part
            Part.ATTACHMENT.equals(part.disposition, true) || part.fileName != null -> into.files.add(part)
            part.isMimeType("multipart/*") -> (part.content as Multipart).let { m -> repeat(m.count) { walk(m.getBodyPart(it), into, depth + 1) } }
            part.isMimeType("text/html") && into.html.isEmpty() -> into.html = read(part)
            part.isMimeType("text/plain") && into.text.isEmpty() -> into.text = read(part)
            part.isMimeType("message/rfc822") || part.isMimeType("text/calendar") -> into.files.add(part)
        }
    }

    private fun read(part: Part): String = try {
        part.content as? String ?: part.inputStream.readBytes().decodeToString()
    } catch (_: java.io.IOException) {           // a character set nobody knows
        part.inputStream.readBytes().decodeToString()
    }.take(2_000_000)

    private fun fileName(part: Part, index: Int): String {
        val fallback = if (part.isMimeType("text/calendar")) "invitation.ics" else "attachment-$index"
        val raw = part.fileName?.let { runCatching { MimeUtility.decodeText(it) }.getOrDefault(it) } ?: fallback
        return raw.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").trim('.', ' ').take(150).ifEmpty { fallback }
    }

    private fun message(folder: IMAPFolder, uid: Long) =
        folder.getMessageByUID(uid) as IMAPMessage? ?: error("This message is no longer on the server.")

    /** With [mark] false the message is only fetched: it stays unread on the server. */
    fun open(folderName: String, uid: Long, mark: Boolean = true): Body =
        inFolder(folderName, if (mark) Folder.READ_WRITE else Folder.READ_ONLY) { folder ->
        val message = message(folder, uid)
        message.peek = true
        val content = Content().also { walk(message, it) }
        val names = content.files.mapIndexed { i, part -> fileName(part, i + 1) }
        // pictures that travel inside the message are shown from the message itself
        var html = content.html
        var budget = 8_000_000
        content.inline.forEach { (id, part) ->
            if (html.contains("cid:$id")) {
                val data = part.inputStream.readBytes()
                budget -= data.size
                if (budget >= 0) html = html.replace("cid:$id",
                    "data:${part.contentType.substringBefore(';').lowercase()};base64,${Base64.getEncoder().encodeToString(data)}")
            }
        }
        val text = content.text.ifEmpty { if (content.html.isEmpty()) "" else plainText(content.html) }
        if (mark) message.setFlag(Flags.Flag.SEEN, true)
        Body(
            header(folder, message, content.html, text, names), html, text,
            line(message.replyTo), line(message.getRecipients(Message.RecipientType.CC)), message.messageID.orEmpty(),
            message.getHeader("References", " ").orEmpty(),
            content.files.mapIndexed { i, part -> Attachment(i, names[i], part.contentType.substringBefore(';').lowercase(), maxOf(0, part.size)) },
        )
    }

    fun attachment(folderName: String, uid: Long, index: Int): ByteArray = inFolder(folderName, Folder.READ_ONLY) { folder ->
        val message = message(folder, uid)
        message.peek = true
        Content().also { walk(message, it) }.files[index].inputStream.readBytes()
    }

    private fun found(folder: IMAPFolder, uids: List<Long>): Array<Message> =
        folder.getMessagesByUID(uids.toLongArray()).toList().filterNotNull().toTypedArray()

    /** flag is "seen", "flagged" or "answered". */
    fun setFlag(folderName: String, uids: List<Long>, flag: String, on: Boolean): Unit = inFolder(folderName, Folder.READ_WRITE) { folder ->
        val value = when (flag) { "seen" -> Flags.Flag.SEEN; "flagged" -> Flags.Flag.FLAGGED; else -> Flags.Flag.ANSWERED }
        folder.setFlags(found(folder, uids), Flags(value), on)
    }

    fun move(folderName: String, uids: List<Long>, target: String): Unit = inFolder(folderName, Folder.READ_WRITE) { folder ->
        val messages = found(folder, uids)
        if (messages.isEmpty() || target == folderName) return@inFolder
        val destination = store.getFolder(target)
        if (store.hasCapability("MOVE")) {
            folder.moveMessages(messages, destination)
        } else {
            folder.copyMessages(messages, destination)
            folder.setFlags(messages, Flags(Flags.Flag.DELETED), true)
            if (store.hasCapability("UIDPLUS")) folder.expunge(messages)   // never other deleted mail
        }
    }

    fun delete(folderName: String, uid: Long) = delete(folderName, listOf(uid))

    /** To the Deleted folder; from the Deleted folder itself, for good. */
    fun delete(folderName: String, uids: List<Long>) {
        val trash = special("Trash")
        when {
            trash != null && trash != folderName -> move(folderName, uids, trash)
            trash == folderName && store.hasCapability("UIDPLUS") -> inFolder(folderName, Folder.READ_WRITE) { folder ->
                val messages = found(folder, uids)
                folder.setFlags(messages, Flags(Flags.Flag.DELETED), true)
                folder.expunge(messages)
                Unit
            }
            else -> error("This mail server has no folder for deleted messages.")
        }
    }

    fun junk(folderName: String, uid: Long) = junk(folderName, listOf(uid))

    fun junk(folderName: String, uids: List<Long>) =
        move(folderName, uids, special("Junk") ?: error("This mail server has no junk folder."))

    fun archive(folderName: String, uids: List<Long>) {
        val target = special("Archive") ?: "Archive".also { createFolder(it) }
        move(folderName, uids, target)
    }

    fun send(draft: Draft) {
        val protocol = if (account.smtp.security == "ssl") "smtps" else "smtp"
        val session = Session.getInstance(properties(protocol, account.smtp.security))
        val message = compose(session, draft)
        session.getTransport(protocol).use {
            it.connect(account.smtp.host, account.smtp.port, account.login, account.password)
            it.sendMessage(message, message.allRecipients)
        }
        if (account.imap.host != "imap.gmail.com") {          // Gmail files sent mail by itself
            runCatching {
                val sent = special("Sent") ?: return
                message.setFlag(Flags.Flag.SEEN, true)
                store.getFolder(sent).appendMessages(arrayOf(message))
            }
        }
    }

    private fun compose(session: Session, draft: Draft): MimeMessage {
        val message = MimeMessage(session)
        message.setFrom(InternetAddress(account.address, account.name.ifBlank { null }, "UTF-8"))
        message.setRecipients(Message.RecipientType.TO, recipients(draft.to))
        message.setRecipients(Message.RecipientType.CC, recipients(draft.cc))
        message.setRecipients(Message.RecipientType.BCC, recipients(draft.bcc))
        if (message.allRecipients.isNullOrEmpty()) error("Add at least one recipient.")
        message.setSubject(oneLine(draft.subject), "UTF-8")
        if (draft.inReplyTo.isNotBlank()) message.setHeader("In-Reply-To", oneLine(draft.inReplyTo))
        if (draft.references.isNotBlank()) message.setHeader("References", oneLine(draft.references))
        if (draft.important) {
            message.setHeader("Importance", "High")
            message.setHeader("X-Priority", "1")
        }

        // pictures inside the message go as attached pictures: many mail programs hide data: images
        val pictures = mutableListOf<MimeBodyPart>()
        val html = Regex("data:(image/(?:png|jpeg|gif|webp));base64,([A-Za-z0-9+/=]+)").replace(draft.html) { match ->
            val id = "img${pictures.size + 1}.${System.nanoTime()}@donamail"
            pictures += MimeBodyPart().apply {
                dataHandler = DataHandler(ByteArrayDataSource(Base64.getDecoder().decode(match.groupValues[2]), match.groupValues[1]))
                setHeader("Content-ID", "<$id>")
                setHeader("Content-Transfer-Encoding", "base64")
                disposition = Part.INLINE
            }
            "cid:$id"
        }
        val words = MimeMultipart("alternative").apply {
            addBodyPart(MimeBodyPart().apply { setText(plainText(draft.html), "UTF-8") })
            addBodyPart(MimeBodyPart().apply { setText("<html><body>$html</body></html>", "UTF-8", "html") })
        }
        var content = words
        if (pictures.isNotEmpty()) content = MimeMultipart("related").apply {
            addBodyPart(MimeBodyPart().apply { setContent(words) })
            pictures.forEach { addBodyPart(it) }
        }
        if (draft.files.isNotEmpty()) {
            val body = content
            content = MimeMultipart("mixed").apply {
                addBodyPart(MimeBodyPart().apply { setContent(body) })
                draft.files.forEach { file ->
                    addBodyPart(MimeBodyPart().apply {
                        dataHandler = DataHandler(ByteArrayDataSource(file.data, file.type))
                        fileName = MimeUtility.encodeText(file.name, "UTF-8", null)
                        disposition = Part.ATTACHMENT
                    })
                }
            }
        }
        message.setContent(content)
        message.sentDate = Date()
        message.saveChanges()
        return message
    }

    private fun oneLine(text: String) = text.replace(Regex("[\r\n]+"), " ").trim()

    private fun recipients(text: String): Array<InternetAddress> {
        if (text.isBlank()) return emptyArray()
        require('\r' !in text && '\n' !in text) { "An address cannot contain a line break." }
        return InternetAddress.parse(text.trim().trimEnd(',', ';').replace(';', ','), true)
    }

    private fun properties(protocol: String, security: String) = Properties().apply {
        put("mail.$protocol.connectiontimeout", "20000")
        put("mail.$protocol.timeout", "30000")
        put("mail.$protocol.writetimeout", "30000")
        put("mail.$protocol.auth", "true")
        // folders are opened over connections that stay signed in between taps
        put("mail.$protocol.connectionpoolsize", "2")
        put("mail.$protocol.connectionpooltimeout", "300000")
        if (security != "none") put("mail.$protocol.ssl.checkserveridentity", "true")
        if (security == "starttls") {
            put("mail.$protocol.starttls.enable", "true")
            put("mail.$protocol.starttls.required", "true")
        }
    }
}
