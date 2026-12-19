package io.github.makahar.donamail

/** The same three signature designs as on Windows, filled from a form. */
object Signature {
    val templates = listOf("classic" to "Classic", "modern" to "Modern", "minimal" to "Minimal")
    val fields = listOf(
        "name" to "Full name", "title" to "Designation", "department" to "Department", "company" to "Company", "tagline" to "Tagline",
        "phone" to "Phone", "mobile" to "Mobile", "whatsapp" to "WhatsApp", "email" to "Email", "website" to "Website", "address" to "Address",
        "linkedin" to "LinkedIn", "facebook" to "Facebook", "instagram" to "Instagram", "x" to "X (Twitter)", "youtube" to "YouTube",
    )
    val colours = listOf("#0f6cbd", "#1f3a5f", "#0b6a0b", "#0e7c7b", "#8764b8", "#c50f1f", "#ca5010", "#394146")
    val notices = linkedMapOf(
        "Confidentiality" to "CONFIDENTIALITY NOTICE: This email and any attachments are intended only for the person named above and may contain confidential information. If you received it by mistake, please tell the sender and delete it. Do not copy, share or use its contents.",
        "Fraud warning" to "WARNING: We never ask for passwords by email, and we do not change our bank details by email. Before any payment, please confirm the details with us by phone.",
        "Virus notice" to "Please check attachments for viruses before opening them. We accept no liability for damage caused by any virus sent with this email.",
        "Environment" to "Please consider the environment before printing this email.",
    )
    private val social = listOf(
        Triple("linkedin", "LinkedIn", "linkedin.com/in/"), Triple("facebook", "Facebook", "facebook.com/"),
        Triple("instagram", "Instagram", "instagram.com/"), Triple("x", "X", "x.com/"), Triple("youtube", "YouTube", "youtube.com/@"),
    )

    fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun web(value: String, base: String = ""): String {
        val text = value.trim()
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(text)) return text
        return "https://" + if (base.isNotEmpty() && '/' !in text && ".com" !in text) base + text.removePrefix("@") else text
    }

    fun notice(text: String) = "<div style=\"margin-top:12px;padding-top:8px;border-top:1px solid #ccc;font-family:Segoe UI,Arial,sans-serif;" +
        "font-size:11px;line-height:1.4;color:#777\">${escape(text.trim()).replace("\n", "<br>")}</div>"

    /** [badge] draws the round icon for a kind of detail; without it the details are labelled with words. */
    fun html(data: Map<String, String>, badge: ((String, String) -> String?)? = null): String {
        fun v(key: String) = data[key].orEmpty().trim()
        fun e(text: String) = escape(text)
        val colour = v("colour").takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) } ?: "#0f6cbd"
        val ink = "#1f2933"
        val soft = "#5f6b76"
        fun link(url: String, text: String) = "<a href=\"${e(url)}\" style=\"color:$ink;text-decoration:none\">${e(text)}</a>"
        fun digits(value: String) = value.filter { it.isDigit() || it == '+' }
        val contacts = buildList {
            if (v("phone").isNotEmpty()) add("Phone" to link("tel:${digits(v("phone"))}", v("phone")))
            if (v("mobile").isNotEmpty()) add("Mobile" to link("tel:${digits(v("mobile"))}", v("mobile")))
            if (v("whatsapp").isNotEmpty()) add("WhatsApp" to link("https://wa.me/${v("whatsapp").filter { it.isDigit() }}", v("whatsapp")))
            if (v("email").isNotEmpty()) add("Email" to link("mailto:${v("email")}", v("email")))
            if (v("website").isNotEmpty()) add("Web" to link(web(v("website")), v("website").replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").trimEnd('/')))
            if (v("address").isNotEmpty()) add("Address" to e(v("address")))
        }
        val icons = if (v("labels") == "words") null else badge
        fun round(key: String, label: String) = icons?.invoke(key, colour)?.let { "<img src=\"$it\" width=\"18\" height=\"18\" alt=\"$label\" style=\"vertical-align:middle;border:0\">" }
        fun mark(label: String) = round(label, label) ?: "<span style=\"color:$colour;font-weight:600;font-size:12px\">$label</span>"
        fun table(rows: String, style: String = "") = "<table cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"border-collapse:collapse;$style\">$rows</table>"
        val lines = table(contacts.joinToString("") { (label, value) ->
            "<tr><td valign=\"middle\" style=\"padding:2px 9px 2px 0\">${mark(label)}</td><td valign=\"middle\" style=\"padding:2px 0\">$value</td></tr>"
        })
        val gap = if (icons == null) " <span style=\"color:#c4cad1\">&nbsp;|&nbsp;</span> " else "&nbsp;&nbsp;"
        val networks = social.filter { v(it.first).isNotEmpty() }.joinToString(gap) {
            "<a href=\"${e(web(v(it.first), it.third))}\" style=\"color:$colour;font-weight:600;text-decoration:none\">${round(it.second, it.second) ?: it.second}</a>"
        }
        fun picture(key: String) = v(key).startsWith("data:image/")
        fun photo(size: Int) = if (picture("photo")) "<img src=\"${v("photo")}\" width=\"$size\" height=\"$size\" alt=\"${e(v("name").ifEmpty { "Photo" })}\" style=\"vertical-align:middle;border:0\">" else ""
        val logo = if (picture("logo")) "<img src=\"${v("logo")}\" width=\"${v("logoWidth").toIntOrNull() ?: 120}\" alt=\"${e(v("company").ifEmpty { "Logo" })}\" style=\"border:0\">" else ""
        fun name(size: Int) = "<div style=\"font-size:${size}px;font-weight:700;color:$ink;line-height:1.3\">${e(v("name"))}</div>"
        val job = listOf(v("title"), v("department")).filter { it.isNotEmpty() }.joinToString(" · ") { e(it) }
        val company = e(v("company"))
        val tagline = if (v("tagline").isEmpty()) "" else "<div style=\"padding-top:8px;font-style:italic;color:$soft;font-size:12px\">${e(v("tagline"))}</div>"
        val start = "<table cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"border-collapse:collapse;font-family:Segoe UI,Arial,sans-serif;font-size:13px;line-height:1.5;color:$ink\">"
        fun after(content: String, padding: Int = 10) = if (content.isEmpty()) "" else "<div style=\"padding-top:${padding}px\">$content</div>"

        return when (v("template")) {
            "modern" -> start + "<tr>" + (if (picture("photo")) "<td valign=\"top\" style=\"padding:0 18px 0 0\">${photo(92)}</td>" else "") +
                "<td valign=\"top\">" + name(21) +
                (if (job.isEmpty()) "" else "<div style=\"color:$colour;font-size:11px;font-weight:700;letter-spacing:1.5px;text-transform:uppercase\">$job</div>") +
                (if (company.isEmpty()) "" else "<div style=\"color:$soft;font-weight:600\">$company</div>") +
                table("<tr><td width=\"42\" height=\"3\" bgcolor=\"$colour\" style=\"font-size:1px;line-height:3px\">&nbsp;</td></tr>", "margin:9px 0") +
                lines + after(networks) + after(logo, 14) + tagline + "</td></tr></table>"
            "minimal" -> {
                val row = contacts.mapIndexed { i, (label, value) ->
                    (if (i == 0) "" else if (i % 3 != 0) "&nbsp;&nbsp;&nbsp;&nbsp;" else "<br>") + "<span style=\"white-space:nowrap\">${mark(label)}&nbsp;$value</span>"
                }.joinToString("")
                start + "<tr><td>" + table("<tr>" + (if (picture("photo")) "<td valign=\"middle\" style=\"padding:0 12px 0 0\">${photo(56)}</td>" else "") +
                    "<td valign=\"middle\">" + name(16) + "<div style=\"color:$soft\">" + listOf(job, company).filter { it.isNotEmpty() }.joinToString(" · ") + "</div></td></tr>") +
                    "<div style=\"border-top:1px solid $colour;margin-top:10px;padding-top:9px;line-height:2\">$row</div>" +
                    after(networks, 9) + after(logo) + tagline + "</td></tr></table>"
            }
            else -> {
                val side = photo(104) + if (photo(104).isNotEmpty() && logo.isNotEmpty()) after(logo, 12) else logo
                start + "<tr>" + (if (side.isEmpty()) "" else "<td valign=\"top\" align=\"center\" style=\"padding:2px 20px 2px 0;border-right:2px solid $colour\">$side</td>") +
                    "<td valign=\"top\" style=\"padding:0 0 0 ${if (side.isEmpty()) 0 else 20}px\">" + name(19) +
                    (if (job.isEmpty()) "" else "<div style=\"color:$colour;font-weight:600\">$job</div>") +
                    (if (company.isEmpty()) "" else "<div style=\"color:$soft\">$company</div>") +
                    "<div style=\"border-top:1px solid #e3e7eb;margin-top:9px;padding-top:7px\">$lines</div>" +
                    after(networks) + tagline + "</td></tr></table>"
            }
        }
    }
}
