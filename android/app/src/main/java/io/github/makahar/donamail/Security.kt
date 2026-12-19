package io.github.makahar.donamail

import org.jsoup.Jsoup
import java.net.URI

/** Warnings about forged senders, deceptive links and risky files. The same checks as on Windows. */
object Security {
    data class Verdict(
        val level: String,                 // "", "caution" or "danger"
        val spam: Boolean,
        val reasons: List<String>,
        val links: Map<String, String>,    // address -> why it is suspicious
    )

    private val brands: Map<String, Set<String>> = mapOf(
        "paypal" to emptySet(), "google" to setOf("gmail.com", "googlemail.com", "youtube.com"), "netflix" to emptySet(),
        "dropbox" to emptySet(), "microsoft" to setOf("microsoftonline.com", "office.com", "office365.com", "outlook.com", "live.com", "sharepoint.com"),
        "apple" to setOf("icloud.com", "me.com"), "amazon" to setOf("amazonses.com", "amazonaws.com"),
        "facebook" to setOf("facebookmail.com", "meta.com"), "instagram" to setOf("facebook.com", "meta.com"),
        "linkedin" to emptySet(), "docusign" to setOf("docusign.net"), "whatsapp" to setOf("facebook.com"),
        "purelymail" to emptySet(), "hostinger" to emptySet(), "yahoo" to emptySet(), "revolut" to emptySet(),
        "fedex" to emptySet(), "westernunion" to emptySet(),
    )
    private val shorteners = setOf("bit.ly", "tinyurl.com", "goo.gl", "t.co", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly", "shorturl.at")
    private val programs = "exe scr com pif bat cmd ps1 vbs vbe js jse wsf hta msi msix jar lnk reg iso img vhd cpl dll apk".split(" ").toSet()
    private val risky = "htm html shtml svg docm xlsm pptm one".split(" ").toSet()
    private val pressure = Regex(
        "verify (your|the) (account|identity|email)|confirm your (password|account|identity)|" +
            "password (will |has |is about to )?expire|account (has been |will be |is )?(suspended|locked|limited|closed)|" +
            "unusual (sign-?in|activity|login)|you have won|lottery|gift ?cards?|bitcoin|crypto ?wallet", RegexOption.IGNORE_CASE)
    private val bank = Regex("(new|changed|updated) (bank|payment) (account|details)|bank details (have|has) changed", RegexOption.IGNORE_CASE)
    private val secondLevel = setOf("co", "com", "org", "net", "gov", "ac", "edu")
    private val notDomains = setOf("pdf", "doc", "docx", "xls", "xlsx", "jpg", "jpeg", "png", "gif", "zip", "html", "htm", "txt", "php")

    /** "mail.example.co.uk" -> "example.co.uk" */
    fun domainOf(host: String): String {
        val parts = host.lowercase().trim('.', ' ').split('.')
        val keep = if (parts.size > 2 && parts.last().length == 2 && parts[parts.size - 2] in secondLevel) 3 else 2
        return parts.takeLast(keep).joinToString(".")
    }

    private fun plain(name: String) = name.replace("rn", "m").replace("vv", "w").replace('0', 'o').replace('1', 'l').replace('5', 's')

    private fun oneApart(first: String, second: String): Boolean {
        if (first == second || kotlin.math.abs(first.length - second.length) > 1) return false
        val (a, b) = if (first.length <= second.length) first to second else second to first
        var i = 0
        while (i < a.length && a[i] == b[i]) i++
        return a.substring(minOf(a.length, i + if (a.length == b.length) 1 else 0)) == b.substring(i + 1)
    }

    private fun isBrand(domain: String, brand: String) = domain.substringBefore('.') == brand || domain in brands.getValue(brand)

    fun lookalike(domain: String, trusted: Set<String> = emptySet()): String {
        val familiar = trusted + brands.keys.map { "$it.com" } + brands.values.flatten()
        if (domain.isEmpty() || domain in familiar || brands.keys.any { isBrand(domain, it) }) return ""
        val name = domain.substringBefore('.')
        familiar.sorted().forEach { other ->
            val wanted = other.substringBefore('.')
            if (name != wanted && (plain(name) == plain(wanted) || wanted.length >= 6 && oneApart(name, wanted))) return other
        }
        brands.keys.forEach { if (it in name.split('-', '_') && name != it) return "$it.com" }
        return ""
    }

    private fun hostOf(url: String): String {
        val rough = url.substringAfter("//").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':')
        return (runCatching { URI(url.replace(" ", "%20")).host }.getOrNull() ?: rough).lowercase()
    }

    /** (level, why) for a suspicious link, or null. */
    fun checkLink(url: String, label: String, senderDomain: String = ""): Pair<String, String>? {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
        val host = hostOf(url)
        val domain = domainOf(host)
        val shown = Regex("(?:https?://)?((?:[\\w-]+\\.)+([a-z]{2,}))", RegexOption.IGNORE_CASE).find(label.trim())
        if (shown != null && shown.range.first == 0 && shown.groupValues[2].lowercase() !in notDomains &&
            domainOf(shown.groupValues[1]) != domain
        ) return "danger" to "A link shows ${domainOf(shown.groupValues[1])} but really opens $domain."
        if (url.substringAfter("//").substringBefore('/').contains('@')) return "danger" to "A link hides where it goes (it really opens $host)."
        if (host.matches(Regex("[\\d.]+")) || host.startsWith("[")) return "caution" to "A link goes to a bare internet address ($host)."
        if (host.split('.').any { it.startsWith("xn--") } || host.any { it.code > 127 })
            return "caution" to "A link uses foreign letters that can imitate another name ($host)."
        val fake = lookalike(domain, if (senderDomain.isEmpty()) emptySet() else setOf(senderDomain))
        if (fake.isNotEmpty()) return "danger" to "A link goes to $domain, which imitates $fake."
        if (domain in shorteners) return "caution" to "A shortened link ($domain) hides where it goes."
        return null
    }

    /** Only the receiving server is believed: any other header could have been written by the sender. */
    fun authentication(header: String?, imapHost: String, account: String): String {
        val value = header.orEmpty().split(Regex("\\s+")).joinToString(" ").trim()
        if (value.isEmpty()) return "unknown"
        val server = value.substringBefore(';').substringBefore(' ')
        val ours = mutableSetOf(domainOf(imapHost), domainOf(account.substringAfterLast('@')))
        if (domainOf(imapHost) == "gmail.com") ours += "google.com"
        if (domainOf(imapHost) == "me.com") ours += setOf("icloud.com", "apple.com")
        if (domainOf(server) !in ours) return "unknown"
        val found = mutableMapOf<String, String>()
        Regex("\\b(spf|dkim|dmarc)=(\\w+)", RegexOption.IGNORE_CASE).findAll(value)
            .forEach { found.putIfAbsent(it.groupValues[1].lowercase(), it.groupValues[2].lowercase()) }
        return when {
            found["dmarc"] == "fail" -> "failed"
            found["dmarc"] == "pass" -> "verified"
            found["spf"] in listOf("fail", "softfail") && found["dkim"] != "pass" -> "weak"
            else -> "unknown"
        }
    }

    /** Is the address, or its whole domain ("@example.com"), in a blocked or trusted list? */
    fun listed(address: String, entries: List<String>): Boolean {
        val value = address.lowercase()
        return entries.any { value == it || it.startsWith("@") && value.endsWith(it) }
    }

    fun analyse(
        name: String, address: String, replyTo: String = "", subject: String = "", html: String = "", text: String = "",
        files: List<String> = emptyList(), auth: String = "unknown", spam: Boolean = false, own: Set<String> = emptySet(),
        safe: List<String> = emptyList(), blocked: List<String> = emptyList(),
        known: Map<String, Set<String>> = emptyMap(), scan: Boolean = true,
    ): Verdict {
        val from = address.trim().lowercase()
        val domain = if ('@' in from) domainOf(from.substringAfterLast('@')) else ""
        val reasons = LinkedHashMap<String, String>()          // why -> level
        val links = LinkedHashMap<String, String>()
        fun flag(level: String, why: String) { reasons.putIfAbsent(why, level) }

        if (auth == "failed") flag("danger", "The sender could not be verified: ${domain.ifEmpty { "the domain" }} did not send this message. It may be forged.")
        if (auth == "weak") flag("caution", "The server this came from is not one the sender's domain allows.")

        if (!scan) return Verdict("", spam || listed(from, blocked), emptyList(), emptyMap())
        val trusted = listed(from, safe)
        val shown = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.-]+").find(name)?.value
        if (shown != null && shown.lowercase() != from) flag("danger", "The name shows $shown but the message is from $from.")
        val familiar = (own + known.values.flatten()).map { domainOf(it.substringAfterLast('@')) }.toSet()
        val fake = lookalike(domain, familiar)
        if (fake.isNotEmpty()) flag("danger", "The sender's domain $domain imitates $fake.")
        val words = Regex("[a-z]+").findAll(name.lowercase()).map { it.value }.toSet()
        val squashed = name.lowercase().filter { it in 'a'..'z' }
        brands.keys.forEach {
            if ((it in words || squashed == it) && domain.isNotEmpty() && !isBrand(domain, it))
                flag("danger", "It calls itself ${it.replaceFirstChar(Char::uppercase)} but is sent from $domain.")
        }
        if ('@' in replyTo && domainOf(replyTo.substringAfterLast('@').trimEnd('>')) != domain)
            flag("caution", "A reply would go to a different address: $replyTo.")

        val theirs = known[name.lowercase().trim().replace(Regex("\\s+"), " ")]
        if (theirs != null && from !in theirs && from !in own) flag("caution", "You know $name, but this is not their usual address.")

        var hasLink = Regex("https?://").containsMatchIn(text)
        if (html.isNotEmpty()) {
            val anchors = Jsoup.parse(html).select("a[href]").take(200)
            hasLink = hasLink || anchors.isNotEmpty()
            anchors.forEach { anchor ->
                val url = anchor.attr("href").trim()
                checkLink(url, anchor.text(), domain)?.let { links[url] = it.second; flag(it.first, it.second) }
            }
        }
        val said = "$subject\n$text".take(20000)
        if (hasLink && pressure.containsMatchIn(said)) flag("caution", "It presses you to act on an account, password or prize through a link, as scams do.")
        if (bank.containsMatchIn(said)) flag("caution", "It speaks of new bank or payment details. Confirm them by phone before paying anything.")
        files.forEach {
            val ending = it.substringAfterLast('.', "").lowercase()
            if (ending in programs) flag("danger", "The attachment $it is a program. Do not run it.")
            else if (ending in risky) flag("caution", "The attachment $it can hold a fake sign-in page or macros.")
        }
        if (trusted) {          // you vouch for the sender: only what the server or a file says still counts
            reasons.keys.removeAll { !it.startsWith("The sender could not be verified") && !it.startsWith("The attachment") &&
                !it.startsWith("It speaks of new bank") }
            links.clear()
        }
        val level = if ("danger" in reasons.values) "danger" else if (reasons.isNotEmpty()) "caution" else ""
        return Verdict(level, spam || listed(from, blocked), reasons.entries.sortedBy { if (it.value == "danger") 0 else 1 }.map { it.key }, links)
    }
}
