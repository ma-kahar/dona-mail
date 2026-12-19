package io.github.makahar.donamail

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A filter: when [field] (from, to, subject) contains [text], do [action] (junk, archive, trash, flag, read). */
data class Rule(val field: String, val text: String, val action: String)

data class Settings(
    val theme: String = "system", val pictures: Boolean = false, val preview: Boolean = true, val notify: Boolean = true,
    val swipeRight: String = "archive", val swipeLeft: String = "trash", val scan: Boolean = true, val junkDangerous: Boolean = false,
    val blocked: List<String> = emptyList(), val safe: List<String> = emptyList(), val rules: List<Rule> = emptyList(),
    val language: String = "en-GB", val translateTo: String = "English", val grammarOk: Boolean = false, val davPrimary: String = "",
)

/** What each account keeps besides its password and servers. */
data class Profile(
    val signature: String = "", val signatureData: Map<String, String> = emptyMap(), val signatureNew: Boolean = true,
    val signatureReply: Boolean = true, val notice: String = "", val noticeOn: Boolean = false, val notify: Boolean = true,
    val davOn: Boolean = false, val davUrl: String = "",
)

data class SavedDraft(val id: String, val from: String, val draft: Draft, val saved: Long)

data class AiConfig(
    val provider: String = "", val models: Map<String, String> = emptyMap(), val keys: Map<String, String> = emptyMap(),
    val customUrl: String = "", val consent: List<String> = emptyList(),
)

private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }
private fun <T> JSONArray?.objects(read: (JSONObject) -> T) = if (this == null) emptyList<T>() else List(length()) { read(getJSONObject(it)) }
private fun JSONObject?.map() = if (this == null) emptyMap<String, String>() else keys().asSequence().associateWith { getString(it) }
private fun <T> array(items: List<T>, write: (T) -> Any) = JSONArray().apply { items.forEach { put(write(it)) } }
private fun obj(map: Map<String, String>) = JSONObject().apply { map.forEach { put(it.key, it.value) } }
private fun base64(data: ByteArray) = android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP)
private fun bytes(text: String) = android.util.Base64.decode(text, android.util.Base64.NO_WRAP)

/** Everything the app keeps, each part in a file encrypted with a key that never leaves the phone's Keystore. */
class Store(context: Context) {
    private val folder = File(context.filesDir, "data").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("donamail", Context.MODE_PRIVATE)

    private fun read(name: String): String? = synchronized(lock) {
        runCatching { decrypt(File(folder, name).readBytes()) }.getOrNull()     // the key is gone: start afresh
    }

    private fun write(name: String, text: String) = synchronized(lock) {
        val temp = File(folder, "$name.tmp")
        temp.writeBytes(encrypt(text))
        temp.renameTo(File(folder, name))
        Unit
    }

    fun accounts(): List<Account> {
        // version 1 kept the accounts in the preferences
        prefs.getString("accounts", null)?.let { old ->
            runCatching { write("accounts", decrypt(bytes(old))) }
            prefs.edit().remove("accounts").apply()
        }
        val saved = read("accounts") ?: return emptyList()
        return JSONArray(saved).objects { a ->
            Account(a.getString("address"), a.getString("name"), a.getString("password"),
                server(a.getJSONObject("imap")), server(a.getJSONObject("smtp")), a.optString("username"))
        }
    }

    fun save(accounts: List<Account>) = write("accounts", array(accounts) {
        JSONObject().put("address", it.address).put("name", it.name).put("password", it.password)
            .put("username", it.username).put("imap", json(it.imap)).put("smtp", json(it.smtp))
    }.toString())

    private fun server(o: JSONObject) = Server(o.getString("host"), o.getInt("port"), o.getString("security"))
    private fun json(s: Server) = JSONObject().put("host", s.host).put("port", s.port).put("security", s.security)

    fun settings(): Settings {
        val o = JSONObject(read("settings") ?: "{}")
        val d = Settings()
        return Settings(
            o.optString("theme", d.theme), o.optBoolean("pictures", d.pictures), o.optBoolean("preview", d.preview),
            o.optBoolean("notify", d.notify), o.optString("swipeRight", d.swipeRight), o.optString("swipeLeft", d.swipeLeft),
            o.optBoolean("scan", d.scan), o.optBoolean("junkDangerous", d.junkDangerous),
            o.optJSONArray("blocked").strings(), o.optJSONArray("safe").strings(),
            o.optJSONArray("rules").objects { Rule(it.getString("field"), it.getString("text"), it.getString("action")) },
            o.optString("language", d.language), o.optString("translateTo", d.translateTo),
            o.optBoolean("grammarOk"), o.optString("davPrimary"),
        )
    }

    fun save(s: Settings) = write("settings", JSONObject()
        .put("theme", s.theme).put("pictures", s.pictures).put("preview", s.preview).put("notify", s.notify)
        .put("swipeRight", s.swipeRight).put("swipeLeft", s.swipeLeft).put("scan", s.scan).put("junkDangerous", s.junkDangerous)
        .put("blocked", array(s.blocked) { it }).put("safe", array(s.safe) { it })
        .put("rules", array(s.rules) { JSONObject().put("field", it.field).put("text", it.text).put("action", it.action) })
        .put("language", s.language).put("translateTo", s.translateTo)
        .put("grammarOk", s.grammarOk).put("davPrimary", s.davPrimary).toString())

    fun profile(address: String): Profile {
        val o = JSONObject(read("profiles") ?: "{}").optJSONObject(address) ?: return Profile()
        return Profile(
            o.optString("signature"), o.optJSONObject("signatureData").map(), o.optBoolean("signatureNew", true),
            o.optBoolean("signatureReply", true), o.optString("notice"), o.optBoolean("noticeOn"), o.optBoolean("notify", true),
            o.optBoolean("davOn"), o.optString("davUrl"),
        )
    }

    fun save(address: String, p: Profile) = write("profiles", JSONObject(read("profiles") ?: "{}").put(address, JSONObject()
        .put("signature", p.signature).put("signatureData", obj(p.signatureData)).put("signatureNew", p.signatureNew)
        .put("signatureReply", p.signatureReply).put("notice", p.notice).put("noticeOn", p.noticeOn).put("notify", p.notify)
        .put("davOn", p.davOn).put("davUrl", p.davUrl)).toString())

    fun drafts(): List<SavedDraft> = JSONArray(read("drafts") ?: "[]").objects { o ->
        SavedDraft(o.getString("id"), o.getString("from"), Draft(
            o.optString("to"), o.optString("cc"), o.optString("bcc"), o.optString("subject"), o.optString("html"),
            o.optString("inReplyTo"), o.optString("references"), o.optBoolean("important"),
            o.optJSONArray("files").objects { OutFile(it.getString("name"), it.getString("type"), bytes(it.getString("data"))) },
        ), o.getLong("saved"))
    }

    fun saveDrafts(drafts: List<SavedDraft>) = write("drafts", array(drafts) { s ->
        val d = s.draft
        JSONObject().put("id", s.id).put("from", s.from).put("saved", s.saved).put("to", d.to).put("cc", d.cc).put("bcc", d.bcc)
            .put("subject", d.subject).put("html", d.html).put("inReplyTo", d.inReplyTo).put("references", d.references)
            .put("important", d.important)
            .put("files", array(d.files) { JSONObject().put("name", it.name).put("type", it.type).put("data", base64(it.data)) })
    }.toString())

    fun events(): List<Event> = JSONArray(read("events") ?: "[]").objects { o ->
        Event(o.getString("id"), o.getString("title"), o.optString("location"), o.optString("notes"), o.getString("start"), o.getString("end"),
            o.optBoolean("allDay"), o.optString("repeat", "none"), o.optInt("interval", 1), o.optString("until"),
            if (o.has("reminder")) o.getInt("reminder") else null, o.optString("account"), o.optString("uid"))
    }

    fun saveEvents(events: List<Event>) = write("events", array(events) { e ->
        JSONObject().put("id", e.id).put("title", e.title).put("location", e.location).put("notes", e.notes).put("start", e.start)
            .put("end", e.end).put("allDay", e.allDay).put("repeat", e.repeat).put("interval", e.interval).put("until", e.until)
            .put("account", e.account).put("uid", e.uid).apply { e.reminder?.let { put("reminder", it) } }
    }.toString())

    fun contacts(): List<Contact> = JSONArray(read("contacts") ?: "[]").objects { o ->
        Contact(o.getString("id"), o.getString("name"), o.optJSONArray("emails").strings(), o.optString("phone"), o.optString("company"),
            o.optString("address"), o.optString("notes"), o.optString("birthday"), o.optString("uid"))
    }

    fun saveContacts(contacts: List<Contact>) = write("contacts", array(contacts) { c ->
        JSONObject().put("id", c.id).put("name", c.name).put("emails", array(c.emails) { it }).put("phone", c.phone).put("company", c.company)
            .put("address", c.address).put("notes", c.notes).put("birthday", c.birthday).put("uid", c.uid)
    }.toString())

    /** The last list seen of a folder, so the app opens at once and works without a connection. */
    fun cached(key: String): List<Header> = runCatching {
        JSONArray(read(cacheName(key)) ?: "[]").objects { o ->
            Header(o.getString("account"), o.getString("folder"), o.getLong("uid"), o.getString("fromName"), o.getString("fromAddress"),
                o.getString("to"), o.getString("subject"), o.getLong("date"), o.getBoolean("seen"),
                Security.Verdict(o.getString("level"), o.getBoolean("spam"), o.optJSONArray("reasons").strings(), o.optJSONObject("links").map()),
                o.getBoolean("flagged"), o.getBoolean("answered"), o.getBoolean("hasFiles"), o.getString("preview"))
        }
    }.getOrDefault(emptyList())

    fun cache(key: String, rows: List<Header>) = write(cacheName(key), array(rows.take(200)) { h ->
        JSONObject().put("account", h.account).put("folder", h.folder).put("uid", h.uid).put("fromName", h.fromName)
            .put("fromAddress", h.fromAddress).put("to", h.to).put("subject", h.subject).put("date", h.date).put("seen", h.seen)
            .put("level", h.verdict.level).put("spam", h.verdict.spam).put("reasons", array(h.verdict.reasons) { it })
            .put("links", obj(h.verdict.links)).put("flagged", h.flagged).put("answered", h.answered).put("hasFiles", h.hasFiles)
            .put("preview", h.preview)
    }.toString())

    /** Messages already downloaded, so they open at once. The name keeps them inside clearCache(). */
    fun hasBody(row: Header) = File(folder, bodyName(row.key)).exists()

    fun body(row: Header): Body? = runCatching {
        val o = JSONObject(read(bodyName(row.key)) ?: return null)
        // the server may renumber a folder, so the heading has to match as well
        if (o.getString("key") != row.key || o.getString("subject") != row.subject || o.getLong("date") != row.date) return null
        Body(
            row.copy(verdict = Security.Verdict(o.getString("level"), o.getBoolean("spam"), o.optJSONArray("reasons").strings(),
                o.optJSONObject("links").map())),
            o.getString("html"), o.getString("text"), o.getString("replyTo"), o.getString("cc"), o.getString("messageId"),
            o.getString("references"),
            o.optJSONArray("files").objects { f -> Attachment(f.getInt("index"), f.getString("name"), f.getString("type"), f.getInt("size")) },
        )
    }.getOrNull()

    fun saveBody(body: Body) {
        val h = body.header
        write(bodyName(h.key), JSONObject().put("key", h.key).put("subject", h.subject).put("date", h.date)
            .put("level", h.verdict.level).put("spam", h.verdict.spam).put("reasons", array(h.verdict.reasons) { it })
            .put("links", obj(h.verdict.links)).put("html", body.html).put("text", body.text).put("replyTo", body.replyTo)
            .put("cc", body.cc).put("messageId", body.messageId).put("references", body.references)
            .put("files", array(body.attachments) {
                JSONObject().put("index", it.index).put("name", it.name).put("type", it.type).put("size", it.size)
            }).toString())
    }

    /** Keeps the newest few hundred. */
    fun trimBodies() {
        folder.listFiles()?.filter { it.name.startsWith("cache-body-") }?.sortedByDescending { it.lastModified() }
            ?.drop(300)?.forEach { it.delete() }
    }

    private fun bodyName(key: String) = "cache-body-" + java.security.MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    private fun cacheName(key: String) = "cache-" + key.hashCode().toUInt().toString(16)
    fun clearCache() { folder.listFiles()?.filter { it.name.startsWith("cache-") }?.forEach { it.delete() } }

    fun ai(): AiConfig {
        val o = JSONObject(read("ai") ?: "{}")
        return AiConfig(o.optString("provider"), o.optJSONObject("models").map(), o.optJSONObject("keys").map(),
            o.optString("customUrl"), o.optJSONArray("consent").strings())
    }

    fun save(a: AiConfig) = write("ai", JSONObject().put("provider", a.provider).put("models", obj(a.models))
        .put("keys", obj(a.keys)).put("customUrl", a.customUrl).put("consent", array(a.consent) { it }).toString())

    /** Where calendar and contact sync stands. */
    fun syncState(key: String): String = read("sync-" + key.hashCode().toUInt().toString(16)) ?: "{}"
    fun saveSyncState(key: String, value: String) = write("sync-" + key.hashCode().toUInt().toString(16), value)

    /** The newest message already announced, so a notification is shown once. */
    fun lastSeen(address: String) = prefs.getLong("seen:$address", -1)
    fun setLastSeen(address: String, uid: Long) = prefs.edit().putLong("seen:$address", uid).apply()
    fun forget(address: String) = prefs.edit().remove("seen:$address").apply()

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey("donamail", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("donamail", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(text: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(text.toByteArray())
    }

    private fun decrypt(data: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }

    private companion object { val lock = Any() }
}
