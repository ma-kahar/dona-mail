package io.github.makahar.donamail

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Two-way calendar (CalDAV) and contacts (CardDAV) sync over HTTPS with the mailbox password.
 * A change made on both sides keeps both copies; only the details Dona Mail knows are rewritten;
 * and a run that would delete many items stops instead.
 */
class Dav(base: String, user: String, password: String) {
    private val base: HttpUrl = base.trim().let { if (it.endsWith("/")) it else "$it/" }.toHttpUrl()
    private val auth = Credentials.basic(user, password, Charsets.UTF_8)
    private val http = OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()

    init { require(this.base.isHttps) { "The calendar server address must start with https://" } }

    private class Reply(val code: Int, val body: String, val url: HttpUrl, val etag: String)

    private fun request(
        method: String, target: HttpUrl, body: String? = null, type: String = "application/xml; charset=utf-8",
        headers: Map<String, String> = emptyMap(), ok: List<Int> = listOf(200, 201, 204, 207),
    ): Reply {
        var url = target
        repeat(5) {
            // the password goes only to the chosen server, or a sister host of the same domain
            require(url.isHttps && Security.domainOf(url.host) == Security.domainOf(base.host)) {
                "The calendar server sent Dona Mail to another address (${url.host})."
            }
            val builder = Request.Builder().url(url).header("Authorization", auth).header("User-Agent", "DonaMail")
                .method(method, body?.toRequestBody(type.toMediaType()))
            headers.forEach { header -> builder.header(header.key, header.value) }
            http.newCall(builder.build()).execute().use { reply ->
                val location = reply.header("Location")
                if (reply.code in listOf(301, 302, 307, 308) && location != null) url = url.resolve(location) ?: url
                else {
                    if (reply.code == 401) error("The calendar server refused the password. With two-step sign-in, use an app password.")
                    if (reply.code !in ok) error("The calendar server answered ${reply.code} to $method.")
                    return Reply(reply.code, reply.peekBody(20_000_000).string(), url, reply.header("ETag").orEmpty())
                }
            }
        }
        error("The calendar server keeps redirecting.")
    }

    private fun Element.local() = tagName().substringAfter(':').lowercase()
    private fun Element.all(name: String) = getAllElements().filter { it.local() == name }

    /** (address, the properties found) of each entry of a multistatus answer. */
    private fun multi(method: String, url: HttpUrl, body: String, depth: Int): List<Pair<HttpUrl, Element>> {
        val reply = request(method, url, "<?xml version=\"1.0\" encoding=\"utf-8\"?>$body", headers = mapOf("Depth" to "$depth"), ok = listOf(207))
        return Jsoup.parse(reply.body, "", Parser.xmlParser()).all("response").mapNotNull { response ->
            val href = response.all("href").firstOrNull()?.wholeText()?.trim()
            val target = href?.let { reply.url.resolve(it) }
            if (target == null) null else target to response
        }
    }

    private val ns = "xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\" xmlns:a=\"urn:ietf:params:xml:ns:carddav\""

    private fun property(url: HttpUrl, name: String): HttpUrl? {
        for ((_, response) in multi("PROPFIND", url, "<d:propfind $ns><d:prop><$name/></d:prop></d:propfind>", 0)) {
            val href = response.all(name.substringAfter(':')).firstOrNull()?.all("href")?.firstOrNull()?.text()?.trim()
            if (!href.isNullOrEmpty()) return url.resolve(href)
        }
        return null
    }

    private fun collection(events: Boolean): HttpUrl {
        val dav = if (events) "caldav" else "carddav"
        val principal = runCatching { property(base.resolve("/.well-known/$dav")!!, "d:current-user-principal") }
            .getOrElse { if ("password" in it.message.orEmpty()) throw it else null }
            ?: property(base, "d:current-user-principal") ?: error("That server has no calendar or contacts service at this address.")
        val home = property(principal, if (events) "c:calendar-home-set" else "a:addressbook-home-set")
            ?: error("That account has no ${if (events) "calendar" else "address book"} on the server.")
        val found = multi("PROPFIND", home, "<d:propfind $ns><d:prop><d:resourcetype/></d:prop></d:propfind>", 1)
            .filter { (_, r) -> r.all("resourcetype").any { type -> type.all(if (events) "calendar" else "addressbook").isNotEmpty() } }
            .map { it.first }
        return found.minByOrNull { (if ("default" in it.toString().lowercase()) "0" else "1") + it }
            ?: error("No ${if (events) "calendar" else "address book"} was found on the server.")
    }

    /**
     * Brings one collection and the phone into step. [local] maps id -> file text of the items as they are now.
     * Returns the changes to make on the phone: id -> new file text, or null to delete; extra copies have the id "".
     */
    private fun sync(events: Boolean, local: Map<String, String>, state: JSONObject): List<Pair<String, String?>> {
        val collection = collection(events)
        val remote = multi("PROPFIND", collection, "<d:propfind $ns><d:prop><d:getetag/></d:prop></d:propfind>", 1)
            .mapNotNull { (url, r) ->
                val etag = r.all("getetag").firstOrNull()?.text()?.trim()
                if (etag.isNullOrEmpty() || url.encodedPath.endsWith("/")) null else URLDecoder.decode(url.encodedPath, "UTF-8") to (url to etag)
            }.toMap()
        val known = state.keys().asSequence().toList().associateWith { state.getJSONObject(it) }
        val gone = known.count { (path, row) -> path !in remote || row.getString("id") !in local }
        if (known.size >= 5 && gone >= 10 && gone * 2 > known.size || remote.isEmpty() && known.size >= 5)
            error("Sync stopped: it would delete $gone items. Turn sync off and on again only if you removed them on purpose.")

        val changes = mutableListOf<Pair<String, String?>>()
        val mime = if (events) "text/calendar; charset=utf-8" else "text/vcard; charset=utf-8"
        val extension = if (events) ".ics" else ".vcf"
        fun hash(text: String) = digest(events, text)
        fun remember(path: String, id: String, etag: String, text: String, raw: String) {
            state.put(path, JSONObject().put("id", id).put("etag", etag).put("hash", hash(text)).put("raw", raw))
        }

        for ((path, row) in known) {
            val id = row.getString("id")
            val mine = local[id]
            val there = remote[path]
            val edited = mine != null && hash(mine) != row.getString("hash")
            when {
                there == null -> {
                    if (mine != null && !edited) changes += id to null
                    state.remove(path)
                }
                there.second != row.getString("etag") -> {
                    val raw = request("GET", there.first).body
                    if (edited && hash(raw) != hash(mine!!)) changes += "" to mine      // both changed: keep a copy
                    changes += id to raw
                    remember(path, id, there.second, raw, raw)
                }
                mine == null -> {
                    request("DELETE", there.first, headers = mapOf("If-Match" to there.second), ok = listOf(200, 204, 404, 412))
                    state.remove(path)
                }
                edited -> {
                    val text = merge(events, row.optString("raw"), mine)
                    val reply = request("PUT", there.first, text, mime, mapOf("If-Match" to there.second), listOf(200, 201, 204, 412))
                    if (reply.code != 412) remember(path, id, reply.etag, mine, text)
                }
            }
        }
        val paired = state.keys().asSequence().map { state.getJSONObject(it).getString("id") }.toSet()
        val spare = local.filterKeys { it !in paired }.toMutableMap()
        for ((path, there) in remote) {
            if (state.has(path) || path in known) continue
            val raw = request("GET", there.first).body
            val twin = spare.entries.firstOrNull { hash(it.value) == hash(raw) || uidOf(it.value) == uidOf(raw) }?.key
            if (twin != null) spare.remove(twin)
            val id = twin ?: UUID.randomUUID().toString()
            changes += id to raw
            remember(path, id, there.second, raw, raw)
        }
        for ((id, text) in spare) {
            val url = collection.newBuilder().addPathSegment("$id$extension").build()
            val reply = request("PUT", url, text, mime, mapOf("If-None-Match" to "*"), listOf(200, 201, 204, 412))
            if (reply.code != 412) remember(URLDecoder.decode(url.encodedPath, "UTF-8"), id, reply.etag, text, text)
        }
        return changes
    }

    companion object {
        fun uidOf(text: String) = Pim.unfold(text).firstOrNull { it.first == "UID" }?.third?.trim().orEmpty().ifEmpty { "none" }

        /** What matters about an item, so that a change of stamp or line order is not seen as an edit. */
        fun digest(events: Boolean, text: String): String = if (events)
            Pim.readIcs(text).firstOrNull()?.let { e ->
                listOf(e.title, e.location, e.notes, e.start, e.end, e.allDay, e.repeat, e.interval, e.until, e.reminder).joinToString("|")
            }.orEmpty()
        else Pim.readVcards(text).firstOrNull()?.let { c ->
            listOf(c.name, c.emails, c.phone, c.company, c.address, c.notes, c.birthday).joinToString("|")
        }.orEmpty()

        /** The server's copy with the details Dona Mail knows rewritten; photos and other extras stay. */
        fun merge(events: Boolean, raw: String, fresh: String): String {
            if (raw.isBlank()) return fresh
            val kind = if (events) "VEVENT" else "VCARD"
            val owned = if (events) setOf("SUMMARY", "LOCATION", "DESCRIPTION", "DTSTART", "DTEND", "DURATION", "RRULE", "DTSTAMP")
            else setOf("FN", "N", "EMAIL", "TEL", "ORG", "ADR", "NOTE", "BDAY")
            fun lines(text: String) = text.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").lines().filter { it.isNotEmpty() }
            fun name(line: String) = line.substringBefore(':').substringBefore(';').substringAfterLast('.').uppercase()
            fun inner(all: List<String>) = all.drop(all.indexOf("BEGIN:$kind") + 1).takeWhile { it != "END:$kind" }
            val server = lines(raw)
            val start = server.indexOf("BEGIN:$kind")
            val end = server.indexOf("END:$kind")
            if (start < 0 || end < start) return fresh
            var alarm = false
            val added = inner(lines(fresh)).filter { line ->
                if (line == "BEGIN:VALARM") alarm = true
                val keep = !alarm && name(line) in owned
                if (line == "END:VALARM") alarm = false
                keep
            }
            var inAlarm = false
            val kept = inner(server).filter { line ->
                if (line == "BEGIN:VALARM") inAlarm = true
                val keep = inAlarm || name(line) !in owned
                if (line == "END:VALARM") inAlarm = false
                keep
            }
            return (server.take(start + 1) + added + kept + server.drop(end)).joinToString("\r\n", postfix = "\r\n")
        }

        val servers = mapOf("imap.purelymail.com" to "https://purelymail.com", "imap.mail.me.com" to "https://caldav.icloud.com",
            "imap.mail.yahoo.com" to "https://caldav.calendar.yahoo.com")

        fun contactsServer(url: String) = url.replace("https://caldav.icloud.com", "https://contacts.icloud.com")
            .replace("https://caldav.calendar.yahoo.com", "https://carddav.address.yahoo.com")

        /** Sync one account's calendar, and the address book too when it is the primary one. */
        fun run(store: Store, account: Account, url: String, primary: Boolean) {
            val address = account.address
            fun mine(e: Event) = e.account == address || primary && e.account.isEmpty()
            val eventState = JSONObject(store.syncState("$address/events"))
            val changes = Dav(url, account.login, account.password)
                .sync(true, store.events().filter(::mine).associate { it.id to Pim.writeIcs(listOf(it)) }, eventState)
            var events = store.events()
            for ((id, text) in changes) {
                val old = events.firstOrNull { it.id == id }
                events = events.filterNot { it.id == id && id.isNotEmpty() }
                val event = text?.let { Pim.readIcs(it).firstOrNull() } ?: continue
                events = events + event.copy(id = id.ifEmpty { UUID.randomUUID().toString() },
                    title = if (id.isEmpty()) "${event.title} (copy from this phone)" else event.title,
                    uid = if (id.isEmpty()) "" else event.uid, account = old?.account ?: address)
            }
            store.saveEvents(events)
            store.saveSyncState("$address/events", eventState.toString())
            if (!primary) return
            val contactState = JSONObject(store.syncState("$address/contacts"))
            val found = Dav(contactsServer(url), account.login, account.password)
                .sync(false, store.contacts().associate { it.id to Pim.writeVcards(listOf(it)) }, contactState)
            var contacts = store.contacts()
            for ((id, text) in found) {
                contacts = contacts.filterNot { it.id == id && id.isNotEmpty() }
                val person = text?.let { Pim.readVcards(it).firstOrNull() } ?: continue
                contacts = contacts + person.copy(id = id.ifEmpty { UUID.randomUUID().toString() },
                    name = if (id.isEmpty()) "${person.name} (copy from this phone)" else person.name,
                    uid = if (id.isEmpty()) "" else person.uid)
            }
            store.saveContacts(contacts)
            store.saveSyncState("$address/contacts", contactState.toString())
        }
    }
}
