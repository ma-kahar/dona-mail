package io.github.makahar.donamail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FeatureTest {
    @Test fun serverSettingsAreFoundFromTheAddress() {
        assertEquals("imap.purelymail.com", Discover.known("a@donamail.com")?.imap?.host)
        assertEquals("starttls", Discover.known("a@outlook.com")?.smtp?.security)
        assertNull(Discover.known("a@somewhere.example"))
        assertEquals("imap.hostinger.com", Discover.byExchanger("mx1.hostinger.com.")?.first?.host)
        assertNull(Discover.byExchanger("mx.nothostinger.com.evil.example"))
    }

    @Test fun publishedSettingsAreReadAndUnencryptedServersRefused() {
        fun xml(security: String) = """<clientConfig><emailProvider id="x">
            <incomingServer type="imap"><hostname>mail.%EMAILDOMAIN%</hostname><port>993</port><socketType>$security</socketType><username>%EMAILLOCALPART%</username></incomingServer>
            <outgoingServer type="smtp"><hostname>mail.example.org</hostname><port>465</port><socketType>SSL</socketType></outgoingServer>
            </emailProvider></clientConfig>"""
        val found = Discover.parseConfig(xml("SSL"), "sam@example.org")!!
        assertEquals(Server("mail.example.org", 993, "ssl"), found.imap)
        assertEquals("sam", found.username)
        assertNull(Discover.parseConfig(xml("plain"), "sam@example.org"))
    }

    @Test fun blockedTrustedAndKnownSenders() {
        assertTrue(Security.listed("a@spam.example", listOf("@spam.example")))
        assertFalse(Security.listed("a@notspam.example", listOf("@spam.example")))
        val blocked = Security.analyse("X", "x@spam.example", "", "hi", "", "", blocked = listOf("@spam.example"))
        assertTrue(blocked.spam)
        val stranger = Security.analyse("Sam Lee", "sam@elsewhere.example", "", "hi", "", "", known = mapOf("sam lee" to setOf("sam@work.example")))
        assertEquals("caution", stranger.level)
    }

    @Test fun calendarAndContactFiles() {
        val event = Event(title = "Stand-up; daily", location = "Room 1", start = "2026-12-21T09:00", end = "2026-12-21T09:15",
            repeat = "weekly", reminder = 15)
        val back = Pim.readIcs(Pim.writeIcs(listOf(event))).single()
        assertEquals(event.title, back.title)
        assertEquals(event.start, back.start)
        assertEquals("weekly", back.repeat)
        assertEquals(15, back.reminder)
        val days = Pim.occurrences(listOf(event), LocalDate.of(2026, 12, 21), LocalDate.of(2027, 1, 4)).map { it.first.toLocalDate().dayOfMonth }
        assertEquals(listOf(21, 28, 4), days)

        val person = Contact(name = "Ana Berisha", emails = listOf("ana@example.org"), phone = "+355 1", company = "Acme, Ltd")
        val read = Pim.readVcards(Pim.writeVcards(listOf(person))).single()
        assertEquals(person.company, read.company)
        assertEquals(person.emails, read.emails)
        assertEquals("ana@example.org", Pim.readCsv("Name,E-mail Address\n\"Berisha, Ana\",ana@example.org\n").single().emails.single())
    }

    @Test fun syncKeepsWhatItDoesNotKnow() {
        val server = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:1\r\nFN:Old\r\nPHOTO:abc\r\nX-CUSTOM:keep\r\nEND:VCARD\r\n"
        val merged = Dav.merge(false, server, Pim.writeVcards(listOf(Contact(name = "New", uid = "1"))))
        assertTrue(merged.contains("FN:New"))
        assertFalse(merged.contains("FN:Old"))
        assertTrue(merged.contains("PHOTO:abc"))
        assertTrue(merged.contains("X-CUSTOM:keep"))
    }

    @Test fun signaturesEscapeWhatIsTyped() {
        Signature.templates.forEach { (template, _) ->
            val html = Signature.html(mapOf("template" to template, "name" to "<script>x</script>", "website" to "example.org",
                "linkedin" to "sam", "photo" to "javascript:alert(1)"))
            assertFalse(html.contains("<script>"))
            assertFalse(html.contains("javascript:"))
            assertTrue(html.contains("https://linkedin.com/in/sam"))
        }
    }
}
