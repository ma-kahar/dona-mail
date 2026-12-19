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
import jakarta.mail.util.ByteArrayDataSource
import org.eclipse.angus.mail.imap.IMAPFolder
import org.eclipse.angus.mail.imap.IMAPMessage
import org.eclipse.angus.mail.imap.IMAPStore
import org.jsoup.Jsoup
import java.io.Closeable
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
)

data class Attachment(val index: Int, val name: String, val type: String, val size: Int)

data class Body(
    val header: Header, val html: String, val text: String, val replyTo: String, val cc: String, val messageId: String,
    val attachments: List<Attachment>,
)

class OutFile(val name: String, val type: String, val data: ByteArray)

data class Draft(
    val to: String = "", val cc: String = "", val subject: String = "", val text: String = "", val inReplyTo: String = "",
    val files: List<OutFile> = emptyList(),
)

object Presets {
    private val known = mapOf(
        "gmail.com" to ("imap.gmail.com" to "smtp.gmail.com"), "googlemail.com" to ("imap.gmail.com" to "smtp.gmail.com"),
        "yahoo.com" to ("imap.mail.yahoo.com" to "smtp.mail.yahoo.com"),
        "icloud.com" to ("imap.mail.me.com" to "smtp.mail.me.com"), "me.com" to ("imap.mail.me.com" to "smtp.mail.me.com"),
    )

    fun servers(address: String): Pair<Server, Server> {
        val domain = address.substringAfter('@', "").lowercase().trim()
        val (imap, smtp) = known[domain] ?: ("imap.$domain" to "smtp.$domain")
        val apple = smtp == "smtp.mail.me.com"
        return Server(imap, 993, "ssl") to Server(smtp, if (apple) 587 else 465, if (apple) "starttls" else "ssl")
    }
}

/** One open IMAP connection. Use it from one thread and close it when done. */
class Mailbox(private val account: Account) : Closeable {
    private val store: IMAPStore

    init {
        val protocol = if (account.imap.security == "ssl") "imaps" else "imap"
        store = Session.getInstance(properties(protocol, account.imap.security)).getStore(protocol) as IMAPStore
        store.connect(account.imap.host, account.imap.port, account.login, account.password)
    }

    override fun close() = store.close()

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
        val order = listOf("inbox", "sent", "draft", "junk", "spam", "archive", "trash", "deleted")
        return all.sortedBy { name -> order.indexOfFirst { name.lowercase().contains(it) }.let { if (it < 0) order.size else it } }
    }

    private fun special(attribute: String, vararg names: String): String? {
        val all = store.defaultFolder.list("*")
        all.firstOrNull { folder -> (folder as IMAPFolder).attributes.any { it.equals(attribute, true) } }?.let { return it.fullName }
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

    fun list(folderName: String, limit: Int = 60): List<Header> = inFolder(folderName, Folder.READ_ONLY) { folder ->
        val count = folder.messageCount
        if (count == 0) return@inFolder emptyList()
        val messages = folder.getMessages(maxOf(1, count - limit + 1), count)
        folder.fetch(messages, FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
            listOf("Reply-To", "Authentication-Results", "X-Spam-Flag", "X-Spam-Status").forEach { add(it) }
        })
        messages.map { header(folder, it as MimeMessage) }.sortedByDescending { it.date }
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
            spam, setOf(account.address),
        )
        return Header(
            account.address, folder.fullName, folder.getUID(message), name.ifBlank { address }, address,
            line(message.getRecipients(Message.RecipientType.TO)), subject.ifBlank { "(no subject)" },
            (message.sentDate ?: message.receivedDate ?: Date(0)).time, message.isSet(Flags.Flag.SEEN), verdict,
        )
    }

    private fun line(addresses: Array<Address>?) = addresses.orEmpty().joinToString(", ") { (it as InternetAddress).toUnicodeString() }

    private class Content {
        var html = ""
        var text = ""
        val files = mutableListOf<Part>()
    }

    private fun walk(part: Part, into: Content, depth: Int = 0) {
        if (depth > 12) return
        when {
            Part.ATTACHMENT.equals(part.disposition, true) || part.fileName != null -> into.files.add(part)
            part.isMimeType("multipart/*") -> (part.content as Multipart).let { m -> repeat(m.count) { walk(m.getBodyPart(it), into, depth + 1) } }
            part.isMimeType("text/html") && into.html.isEmpty() -> into.html = read(part)
            part.isMimeType("text/plain") && into.text.isEmpty() -> into.text = read(part)
            part.isMimeType("message/rfc822") -> into.files.add(part)
        }
    }

    private fun read(part: Part): String = try {
        part.content as? String ?: part.inputStream.readBytes().decodeToString()
    } catch (_: java.io.IOException) {           // a character set nobody knows
        part.inputStream.readBytes().decodeToString()
    }.take(2_000_000)

    private fun fileName(part: Part, index: Int): String {
        val raw = part.fileName?.let { runCatching { MimeUtility.decodeText(it) }.getOrDefault(it) } ?: "attachment-$index"
        return raw.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").trim('.', ' ').take(150).ifEmpty { "attachment-$index" }
    }

    private fun message(folder: IMAPFolder, uid: Long) =
        folder.getMessageByUID(uid) as IMAPMessage? ?: error("This message is no longer on the server.")

    fun open(folderName: String, uid: Long): Body = inFolder(folderName, Folder.READ_WRITE) { folder ->
        val message = message(folder, uid)
        message.peek = true
        val content = Content().also { walk(message, it) }
        val names = content.files.mapIndexed { i, part -> fileName(part, i + 1) }
        val text = content.text.ifEmpty { if (content.html.isEmpty()) "" else plainText(content.html) }
        message.setFlag(Flags.Flag.SEEN, true)
        Body(
            header(folder, message, content.html, text, names), content.html, text,
            line(message.replyTo), line(message.getRecipients(Message.RecipientType.CC)), message.messageID.orEmpty(),
            content.files.mapIndexed { i, part -> Attachment(i, names[i], part.contentType.substringBefore(';').lowercase(), maxOf(0, part.size)) },
        )
    }

    /** The words of an HTML message with its line breaks kept, for quoting in a reply. */
    private fun plainText(html: String): String {
        val page = Jsoup.parse(html)
        page.select("br").after("\n")
        page.select("p, div, li, tr, h1, h2, h3, h4, blockquote").before("\n")
        page.select("li").prepend("- ")
        return page.body().wholeText().replace(Regex("[ \\t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun attachment(folderName: String, uid: Long, index: Int): ByteArray = inFolder(folderName, Folder.READ_ONLY) { folder ->
        val message = message(folder, uid)
        message.peek = true
        Content().also { walk(message, it) }.files[index].inputStream.readBytes()
    }

    private fun move(folder: IMAPFolder, message: Message, target: String) {
        val destination = store.getFolder(target)
        if (store.hasCapability("MOVE")) {
            folder.moveMessages(arrayOf(message), destination)
        } else {
            folder.copyMessages(arrayOf(message), destination)
            message.setFlag(Flags.Flag.DELETED, true)
            if (store.hasCapability("UIDPLUS")) folder.expunge(arrayOf(message))   // never other deleted mail
        }
    }

    /** To the Deleted folder; from the Deleted folder itself, for good. */
    fun delete(folderName: String, uid: Long): Unit = inFolder(folderName, Folder.READ_WRITE) { folder ->
        val trash = special("\\Trash", "Trash", "Deleted Items", "Deleted Messages", "Bin")
        val message = message(folder, uid)
        when {
            trash != null && trash != folderName -> move(folder, message, trash)
            trash == folderName && store.hasCapability("UIDPLUS") -> {
                message.setFlag(Flags.Flag.DELETED, true)
                folder.expunge(arrayOf<Message>(message))
            }
            else -> error("This mail server has no folder for deleted messages.")
        }
    }

    fun junk(folderName: String, uid: Long): Unit = inFolder(folderName, Folder.READ_WRITE) { folder ->
        val target = special("\\Junk", "Junk", "Spam", "Junk Email") ?: error("This mail server has no junk folder.")
        move(folder, message(folder, uid), target)
    }

    fun send(draft: Draft) {
        val protocol = if (account.smtp.security == "ssl") "smtps" else "smtp"
        val session = Session.getInstance(properties(protocol, account.smtp.security))
        val message = MimeMessage(session)
        message.setFrom(InternetAddress(account.address, account.name.ifBlank { null }, "UTF-8"))
        message.setRecipients(Message.RecipientType.TO, recipients(draft.to))
        message.setRecipients(Message.RecipientType.CC, recipients(draft.cc))
        if (message.allRecipients.isNullOrEmpty()) error("Add at least one recipient.")
        message.setSubject(draft.subject.replace(Regex("[\r\n]+"), " "), "UTF-8")
        if (draft.inReplyTo.isNotBlank()) {
            val id = draft.inReplyTo.replace(Regex("[\r\n]+"), "")
            message.setHeader("In-Reply-To", id)
            message.setHeader("References", id)
        }
        if (draft.files.isEmpty()) {
            message.setText(draft.text, "UTF-8")
        } else {
            val parts = MimeMultipart()
            parts.addBodyPart(MimeBodyPart().apply { setText(draft.text, "UTF-8") })
            draft.files.forEach { file ->
                parts.addBodyPart(MimeBodyPart().apply {
                    dataHandler = DataHandler(ByteArrayDataSource(file.data, file.type))
                    fileName = MimeUtility.encodeText(file.name, "UTF-8", null)
                    disposition = Part.ATTACHMENT
                })
            }
            message.setContent(parts)
        }
        message.sentDate = Date()
        message.saveChanges()
        session.getTransport(protocol).use {
            it.connect(account.smtp.host, account.smtp.port, account.login, account.password)
            it.sendMessage(message, message.allRecipients)
        }
        if (account.imap.host != "imap.gmail.com") {          // Gmail files sent mail by itself
            runCatching {
                val sent = special("\\Sent", "Sent", "Sent Items", "Sent Messages") ?: return
                message.setFlag(Flags.Flag.SEEN, true)
                store.getFolder(sent).appendMessages(arrayOf(message))
            }
        }
    }

    private fun recipients(text: String): Array<InternetAddress> {
        if (text.isBlank()) return emptyArray()
        require('\r' !in text && '\n' !in text) { "An address cannot contain a line break." }
        return InternetAddress.parse(text.replace(';', ','), true)
    }

    private fun properties(protocol: String, security: String) = Properties().apply {
        put("mail.$protocol.connectiontimeout", "20000")
        put("mail.$protocol.timeout", "30000")
        put("mail.$protocol.writetimeout", "30000")
        put("mail.$protocol.auth", "true")
        if (security != "none") put("mail.$protocol.ssl.checkserveridentity", "true")
        if (security == "starttls") {
            put("mail.$protocol.starttls.enable", "true")
            put("mail.$protocol.starttls.required", "true")
        }
    }
}
