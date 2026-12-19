package io.github.makahar.donamail

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Finds the server settings from an email address. Only the domain ever leaves the phone here. */
object Discover {
    data class Found(val imap: Server, val smtp: Server, val source: String, val username: String = "")

    private fun ssl(host: String, port: Int = 993) = Server(host, port, "ssl")
    private fun pair(imap: String, smtp: String, smtpPort: Int = 465) =
        ssl(imap) to Server(smtp, smtpPort, if (smtpPort == 587) "starttls" else "ssl")

    private val providers = mapOf(
        "gmail" to pair("imap.gmail.com", "smtp.gmail.com"),
        "yahoo" to pair("imap.mail.yahoo.com", "smtp.mail.yahoo.com"),
        "icloud" to pair("imap.mail.me.com", "smtp.mail.me.com", 587),
        "microsoft" to pair("outlook.office365.com", "smtp.office365.com", 587),
        "purelymail" to pair("imap.purelymail.com", "smtp.purelymail.com"),
        "hostinger" to pair("imap.hostinger.com", "smtp.hostinger.com"),
        "zoho" to pair("imap.zoho.com", "smtp.zoho.com"),
        "zoho.eu" to pair("imap.zoho.eu", "smtp.zoho.eu"),
        "titan" to pair("imap.titan.email", "smtp.titan.email"),
        "fastmail" to pair("imap.fastmail.com", "smtp.fastmail.com"),
        "namecheap" to pair("mail.privateemail.com", "mail.privateemail.com"),
        "godaddy" to pair("imap.secureserver.net", "smtpout.secureserver.net"),
        "yandex" to pair("imap.yandex.com", "smtp.yandex.com"),
        "ionos" to pair("imap.ionos.com", "smtp.ionos.com"),
        "gmx" to pair("imap.gmx.com", "mail.gmx.com", 587),
        "aol" to pair("imap.aol.com", "smtp.aol.com"),
        "ovh" to pair("ssl0.ovh.net", "ssl0.ovh.net"),
    )
    private val domains = mapOf(
        "gmail.com" to "gmail", "googlemail.com" to "gmail", "yahoo.com" to "yahoo", "ymail.com" to "yahoo",
        "yahoo.co.uk" to "yahoo", "yahoo.fr" to "yahoo", "icloud.com" to "icloud", "me.com" to "icloud", "mac.com" to "icloud",
        "outlook.com" to "microsoft", "hotmail.com" to "microsoft", "live.com" to "microsoft", "msn.com" to "microsoft",
        "donamail.com" to "purelymail", "purelymail.com" to "purelymail", "zoho.com" to "zoho", "zohomail.com" to "zoho",
        "zoho.eu" to "zoho.eu", "fastmail.com" to "fastmail", "yandex.com" to "yandex", "gmx.com" to "gmx", "aol.com" to "aol",
    )
    /** Who runs the mail of a domain, told by the name of its mail exchanger. */
    private val exchangers = listOf(
        "google.com" to "gmail", "googlemail.com" to "gmail", "protection.outlook.com" to "microsoft",
        "purelymail.com" to "purelymail", "hostinger.com" to "hostinger", "zoho.eu" to "zoho.eu", "zoho.com" to "zoho",
        "titan.email" to "titan", "messagingengine.com" to "fastmail", "privateemail.com" to "namecheap",
        "secureserver.net" to "godaddy", "yandex.net" to "yandex", "kundenserver.de" to "ionos", "ionos.com" to "ionos",
        "icloud.com" to "icloud", "yahoodns.net" to "yahoo", "ovh.net" to "ovh",
    )

    private val http = OkHttpClient.Builder().callTimeout(6, TimeUnit.SECONDS).followSslRedirects(false).build()

    fun domainPart(address: String) = address.substringAfter('@', "").trim().lowercase()

    fun known(address: String): Found? = domains[domainPart(address)]?.let { providers.getValue(it).found("the provider's settings") }

    fun byExchanger(host: String): Pair<Server, Server>? {
        val name = host.lowercase().trimEnd('.')
        return exchangers.firstOrNull { name == it.first || name.endsWith("." + it.first) }?.let { providers.getValue(it.second) }
    }

    private fun Pair<Server, Server>.found(source: String, username: String = "") = Found(first, second, source, username)

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String? = runCatching {
        val request = Request.Builder().url(url.toHttpUrl()).apply { headers.forEach { header(it.key, it.value) } }.build()
        http.newCall(request).execute().use { if (it.isSuccessful) it.peekBody(200_000).string() else null }
    }.getOrNull()

    /** The Mozilla "autoconfig" XML that providers and Thunderbird's public list use. Encrypted servers only. */
    fun parseConfig(xml: String, address: String): Found? {
        val page = Jsoup.parse(xml, "", Parser.xmlParser())
        fun fill(value: String) = value.replace("%EMAILADDRESS%", address)
            .replace("%EMAILLOCALPART%", address.substringBefore('@')).replace("%EMAILDOMAIN%", domainPart(address))
        fun server(tag: String, type: String): Pair<Server, String>? = page.select("$tag[type=$type]").firstNotNullOfOrNull { node ->
            val security = when (node.selectFirst("socketType")?.text()?.uppercase()) { "SSL" -> "ssl"; "STARTTLS" -> "starttls"; else -> null }
            val host = node.selectFirst("hostname")?.text()?.let(::fill).orEmpty()
            val port = node.selectFirst("port")?.text()?.toIntOrNull()
            if (security == null || port == null || port !in 1..65535 || !Regex("[A-Za-z0-9.-]+").matches(host)) null
            else Server(host, port, security) to fill(node.selectFirst("username")?.text().orEmpty())
        }
        val incoming = server("incomingServer", "imap") ?: return null
        val outgoing = server("outgoingServer", "smtp") ?: return null
        val user = incoming.second.takeIf { it.isNotBlank() && !it.equals(address, true) }.orEmpty()
        return Found(incoming.first, outgoing.first, "published settings", user)
    }

    private fun records(domain: String, type: String): List<String> {
        val body = get("https://cloudflare-dns.com/dns-query?name=$domain&type=$type", mapOf("accept" to "application/dns-json"))
            ?: return emptyList()
        return Regex("\"data\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(body).map { it.groupValues[1] }.toList()
    }

    /** True when something answers there with a certificate that matches the name. */
    private fun answers(server: Server): Boolean = runCatching {
        Socket().use { plain ->
            plain.connect(InetSocketAddress(server.host, server.port), 3000)
            plain.soTimeout = 3000
            if (server.security == "ssl") {
                ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, server.host, server.port, true) as SSLSocket).use { secure ->
                    secure.sslParameters = secure.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    secure.startHandshake()
                }
            }
            true
        }
    }.getOrDefault(false)

    fun find(address: String): Found? {
        val domain = domainPart(address)
        if (!Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+").matches(domain)) return null
        known(address)?.let { return it }
        listOf(
            "https://autoconfig.$domain/mail/config-v1.1.xml",
            "https://$domain/.well-known/autoconfig/mail/config-v1.1.xml",
            "https://autoconfig.thunderbird.net/v1.1/$domain",
        ).forEach { url -> get(url)?.let { parseConfig(it, address) }?.let { return it } }

        val exchanger = records(domain, "MX").mapNotNull { line -> line.split(' ').takeIf { it.size == 2 } }
            .minByOrNull { it[0].toIntOrNull() ?: 99 }?.get(1)?.trimEnd('.').orEmpty()
        if (exchanger.isNotEmpty()) {
            byExchanger(exchanger)?.let { return it.found("who handles mail for $domain") }
            val base = Security.domainOf(exchanger)
            if (base != domain) get("https://autoconfig.thunderbird.net/v1.1/$base")?.let { parseConfig(it, address) }?.let { return it }
        }

        fun service(name: String): Server? = records("$name.$domain", "SRV").map { it.split(' ') }
            .filter { it.size == 4 && it[3] != "." }.minByOrNull { it[0].toIntOrNull() ?: 99 }
            ?.let { Server(it[3].trimEnd('.'), it[2].toInt(), if (name.startsWith("_submission._")) "starttls" else "ssl") }
        val incoming = service("_imaps._tcp")
        val outgoing = service("_submissions._tcp") ?: service("_submission._tcp")
        // a record that points elsewhere could have been forged: only names under the same domain are used unasked
        if (incoming != null && outgoing != null && listOf(incoming, outgoing).all { Security.domainOf(it.host) == Security.domainOf(domain) })
            return Found(incoming, outgoing, "the domain's service records")

        val hosts = listOfNotNull("imap.$domain", "mail.$domain", exchanger.takeIf { Security.domainOf(it) == Security.domainOf(domain) })
        val imap = hosts.map { ssl(it) }.firstOrNull(::answers) ?: return null
        val smtp = listOf("smtp.$domain", "mail.$domain", imap.host).distinct()
            .flatMap { listOf(Server(it, 465, "ssl"), Server(it, 587, "starttls")) }.firstOrNull(::answers) ?: return null
        return Found(imap, smtp, "servers found at $domain")
    }
}
