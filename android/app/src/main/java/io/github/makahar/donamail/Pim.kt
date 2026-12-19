package io.github.makahar.donamail

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** start and end are local "2026-12-19T09:00" (all day: the two dates at 00:00, end inclusive). */
data class Event(
    val id: String = UUID.randomUUID().toString(), val title: String = "", val location: String = "", val notes: String = "",
    val start: String = "", val end: String = "", val allDay: Boolean = false, val repeat: String = "none", val interval: Int = 1,
    val until: String = "", val reminder: Int? = 15, val account: String = "", val uid: String = "",
)

data class Contact(
    val id: String = UUID.randomUUID().toString(), val name: String = "", val emails: List<String> = emptyList(),
    val phone: String = "", val company: String = "", val address: String = "", val notes: String = "", val birthday: String = "",
    val uid: String = "",
)

/** Calendar and contact files (iCalendar, vCard, CSV). */
object Pim {
    private val day = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val moment = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val local = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    fun time(text: String): LocalDateTime = LocalDateTime.parse(if (text.length == 10) text + "T00:00" else text.take(16))
    fun text(time: LocalDateTime): String = time.format(local)

    fun escape(value: String) = value.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n")
    fun unescape(value: String) = Regex("\\\\(.)").replace(value) { if (it.groupValues[1].lowercase() == "n") "\n" else it.groupValues[1] }

    private fun fold(line: String): String = line.chunked(70).joinToString("\r\n ")

    /** Joined lines as (NAME, parameters, value). */
    fun unfold(text: String): List<Triple<String, String, String>> =
        text.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").lines().mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon < 0) null else {
                val head = line.substring(0, colon)
                Triple(head.substringBefore(';').substringAfterLast('.').uppercase(), head.substringAfter(';', ""), line.substring(colon + 1))
            }
        }

    private fun stamp(params: String, value: String): Pair<LocalDateTime, Boolean> {
        if (value.length == 8) return LocalDate.parse(value, day).atStartOfDay() to true
        val parsed = LocalDateTime.parse(value.take(15), moment)
        if (value.endsWith("Z")) return parsed.atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() to false
        val zone = Regex("TZID=\"?([^;\":]+)").find(params)?.groupValues?.get(1)
        val id = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        return (if (id == null) parsed else parsed.atZone(id).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()) to false
    }

    fun readIcs(text: String): List<Event> {
        val events = mutableListOf<Event>()
        var fields: MutableMap<String, Pair<String, String>>? = null
        var inAlarm = false
        var alarm: Int? = null
        for ((name, params, value) in unfold(text)) {
            when {
                name == "BEGIN" && value == "VEVENT" -> { fields = mutableMapOf(); alarm = null }
                name == "BEGIN" && value == "VALARM" -> inAlarm = true
                name == "END" && value == "VALARM" -> inAlarm = false
                inAlarm -> if (name == "TRIGGER") Regex("-P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?)?").find(value)?.let { m ->
                    alarm = (m.groupValues[1].toIntOrNull() ?: 0) * 1440 + (m.groupValues[2].toIntOrNull() ?: 0) * 60 + (m.groupValues[3].toIntOrNull() ?: 0)
                }
                name == "END" && value == "VEVENT" -> fields?.let { f ->
                    runCatching {
                        val (start, allDay) = stamp(f.getValue("DTSTART").first, f.getValue("DTSTART").second)
                        var end = f["DTEND"]?.let { stamp(it.first, it.second).first } ?: if (allDay) start.plusDays(1) else start.plusHours(1)
                        if (allDay) end = maxOf(start, end.minusDays(1))
                        val rule = f["RRULE"]?.second.orEmpty().split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
                        val frequency = rule["FREQ"].orEmpty().lowercase()
                        events += Event(
                            title = unescape(f["SUMMARY"]?.second.orEmpty()).ifBlank { "(no title)" },
                            location = unescape(f["LOCATION"]?.second.orEmpty()), notes = unescape(f["DESCRIPTION"]?.second.orEmpty()),
                            start = text(start), end = text(maxOf(start, end)), allDay = allDay,
                            repeat = if (frequency in listOf("daily", "weekly", "monthly", "yearly")) frequency else "none",
                            interval = rule["INTERVAL"]?.toIntOrNull() ?: 1,
                            until = rule["UNTIL"]?.take(8)?.let { runCatching { LocalDate.parse(it, day).toString() }.getOrNull() }.orEmpty(),
                            reminder = alarm, uid = f["UID"]?.second.orEmpty(),
                        )
                    }
                    fields = null
                }
                else -> fields?.put(name, params to value)
            }
        }
        return events
    }

    fun writeIcs(events: List<Event>): String {
        val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Dona Mail//EN")
        val utc = { time: LocalDateTime -> time.atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).format(moment) + "Z" }
        for (e in events) {
            val start = time(e.start)
            val end = time(e.end)
            lines += listOf("BEGIN:VEVENT", "UID:" + e.uid.ifEmpty { "${e.id}@donamail" }, "DTSTAMP:" + utc(LocalDateTime.now()))
            lines += if (e.allDay) listOf("DTSTART;VALUE=DATE:${start.format(day)}", "DTEND;VALUE=DATE:${end.plusDays(1).format(day)}")
                else listOf("DTSTART:${utc(start)}", "DTEND:${utc(end)}")
            lines += "SUMMARY:${escape(e.title)}"
            if (e.location.isNotEmpty()) lines += "LOCATION:${escape(e.location)}"
            if (e.notes.isNotEmpty()) lines += "DESCRIPTION:${escape(e.notes)}"
            if (e.repeat != "none") lines += "RRULE:FREQ=${e.repeat.uppercase()};INTERVAL=${e.interval}" +
                if (e.until.isEmpty()) "" else ";UNTIL=${e.until.replace("-", "")}" + if (e.allDay) "" else "T235959Z"
            e.reminder?.let { lines += listOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:${escape(e.title)}", "TRIGGER:-PT${it}M", "END:VALARM") }
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        return lines.joinToString("\r\n", postfix = "\r\n") { fold(it) }
    }

    fun readVcards(text: String): List<Contact> {
        val people = mutableListOf<Contact>()
        var card: Contact? = null
        for ((name, _, value) in unfold(text)) {
            val c = card
            when {
                name == "BEGIN" && value.uppercase() == "VCARD" -> card = Contact()
                c == null -> {}
                name == "END" && value.uppercase() == "VCARD" -> {
                    people += c.copy(name = c.name.ifBlank { c.emails.firstOrNull().orEmpty() }); card = null
                }
                name == "FN" -> card = c.copy(name = unescape(value))
                name == "N" && c.name.isEmpty() -> value.split(';').let { p ->
                    card = c.copy(name = listOfNotNull(p.getOrNull(1), p.getOrNull(0)).filter { it.isNotEmpty() }.joinToString(" ") { unescape(it) })
                }
                name == "EMAIL" -> card = c.copy(emails = c.emails + unescape(value))
                name == "TEL" && c.phone.isEmpty() -> card = c.copy(phone = unescape(value).removePrefix("tel:"))
                name == "ORG" -> card = c.copy(company = unescape(value.substringBefore(';')))
                name == "ADR" -> card = c.copy(address = value.split(';').filter { it.isNotEmpty() }.joinToString(", ") { unescape(it) })
                name == "NOTE" -> card = c.copy(notes = unescape(value))
                name == "BDAY" -> card = c.copy(birthday = value.take(10))
                name == "UID" -> card = c.copy(uid = value)
            }
        }
        return people
    }

    fun writeVcards(people: List<Contact>): String = people.flatMap { p ->
        buildList {
            add("BEGIN:VCARD"); add("VERSION:3.0"); add("UID:" + p.uid.ifEmpty { "${p.id}@donamail" })
            add("FN:${escape(p.name)}"); add("N:${escape(p.name)};;;;")
            p.emails.forEach { add("EMAIL:${escape(it)}") }
            listOf("TEL" to p.phone, "ORG" to p.company, "NOTE" to p.notes, "BDAY" to p.birthday)
                .filter { it.second.isNotEmpty() }.forEach { add("${it.first}:${escape(it.second)}") }
            if (p.address.isNotEmpty()) add("ADR:;;${escape(p.address)};;;;")
            add("END:VCARD")
        }
    }.joinToString("\r\n", postfix = "\r\n") { fold(it) }

    /** Contacts exported by Outlook, Google and others: columns are found by their headings. */
    fun readCsv(text: String): List<Contact> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row.add(cell.toString()); cell.clear() }
                !quoted && c == '\n' -> { row.add(cell.toString().trimEnd('\r')); cell.clear(); rows.add(row); row = mutableListOf() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString().trimEnd('\r')); rows.add(row) }
        val head = rows.firstOrNull()?.map { it.trim().trimStart('\uFEFF').lowercase() } ?: return emptyList()
        return rows.drop(1).mapNotNull { values ->
            fun get(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOf(n).takeIf { it >= 0 }?.let { values.getOrNull(it)?.trim() }?.ifEmpty { null } }.orEmpty()
            val emails = head.indices.filter { "mail" in head[it] && "type" !in head[it] }.mapNotNull { values.getOrNull(it)?.trim() }.filter { '@' in it }
            val name = get("name", "full name", "display name").ifEmpty { listOf(get("first name", "given name"), get("last name", "family name")).joinToString(" ").trim() }
            if (name.isEmpty() && emails.isEmpty()) null
            else Contact(name = name.ifEmpty { emails.first() }, emails = emails, phone = get("phone", "mobile phone", "phone 1 - value", "business phone"),
                company = get("company", "organization", "organization name"), notes = get("notes"))
        }
    }

    /** The times an event happens between two days, repeats included. */
    fun occurrences(events: List<Event>, first: LocalDate, last: LocalDate): List<Pair<LocalDateTime, Event>> {
        val found = mutableListOf<Pair<LocalDateTime, Event>>()
        for (event in events) {
            val start = runCatching { time(event.start) }.getOrNull() ?: continue
            val length = java.time.Duration.between(start, time(event.end))
            val until = event.until.takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }
            val step = event.interval.coerceIn(1, 400).toLong()
            var n = 0L
            while (n < 5000) {
                val at = when (event.repeat) {
                    "daily" -> start.plusDays(n * step)
                    "weekly" -> start.plusWeeks(n * step)
                    "monthly" -> start.plusMonths(n * step)
                    "yearly" -> start.plusYears(n * step)
                    else -> start
                }
                if (at.toLocalDate() > last || until != null && at.toLocalDate() > until) break
                // an event over several days shows on each of them
                var shown = at.toLocalDate()
                val ends = at.plus(length).toLocalDate()
                while (shown <= ends && shown <= last) {
                    if (shown >= first) found += shown.atTime(at.toLocalTime()) to event
                    shown = shown.plusDays(1)
                }
                if (event.repeat == "none") break
                n++
            }
        }
        return found.sortedWith(compareBy({ it.first.toLocalDate() }, { !it.second.allDay }, { it.first }))
    }
}
