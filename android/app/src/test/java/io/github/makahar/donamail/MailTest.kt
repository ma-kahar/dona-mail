package io.github.makahar.donamail

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetupTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Sends, reads, moves and flags against a real IMAP and SMTP server running on this computer. */
class MailTest {
    private val server = GreenMail(ServerSetupTest.SMTP_IMAP)
    private lateinit var alex: Account

    @Before fun start() {
        server.start()
        val user = server.setUser("alex@example.test", "secret")
        alex = Account("alex@example.test", "Alex", "secret",
            Server("127.0.0.1", ServerSetupTest.IMAP.port, "none"), Server("127.0.0.1", ServerSetupTest.SMTP.port, "none"))
        listOf("Sent", "Trash", "Junk", "Archive").forEach { server.managers.imapHostManager.createMailbox(user, it) }
    }

    @After fun stop() = server.stop()

    private fun mail(subject: String, html: String = "<div>x</div>") = Draft(to = "alex@example.test", subject = subject, html = html)

    @Test fun sendReadAndKeepACopy() {
        val data = byteArrayOf(1, 2, 3, 4)
        Mailbox(alex).use { box ->
            box.send(mail("Héllo", "<div><b>Body</b> text</div>").copy(files = listOf(OutFile("plan.pdf", "application/pdf", data))))
            val row = box.list("INBOX").single()
            assertEquals("Héllo", row.subject)
            assertEquals("Alex", row.fromName)
            assertTrue(row.hasFiles)
            assertEquals("Body text", box.previews("INBOX", listOf(row.uid))[row.uid])
            val body = box.open("INBOX", row.uid)
            assertEquals("Body text", body.text.trim())
            assertTrue(body.html.contains("<b>Body</b>"))
            assertEquals("plan.pdf", body.attachments.single().name)
            assertArrayEquals(data, box.attachment("INBOX", row.uid, 0))
            assertTrue(box.list("INBOX").single().seen)
            assertEquals(1, box.list("Sent").size)
        }
    }

    @Test fun oneConnectionIsKeptAndRemadeWhenItDrops() {
        Pool.use(alex, "test", Screening()) { it.send(mail("kept")) }
        val first = Pool.use(alex, "test", Screening()) { it }
        assertTrue(Pool.use(alex, "test", Screening()) { it === first })
        first.close()                                             // what a sleeping phone does
        val row = Pool.use(alex, "test", Screening()) { it.list("INBOX").single() }
        assertEquals("kept", row.subject)
        Pool.use(alex, "test", Screening()) { box ->
            assertTrue(box.sizes("INBOX", listOf(row.uid)).getValue(row.uid) > 0)
            box.open("INBOX", row.uid, mark = false)
            assertTrue(!box.list("INBOX").single().seen)         // fetched ahead, still unread
        }
        Pool.clear()
    }

    @Test fun picturesInTheTextTravelAsAttachedPictures() {
        Mailbox(alex).use { box ->
            box.send(mail("picture", "<div>logo <img src=\"data:image/png;base64,iVBORw0KGgo=\"></div>"))
            val body = box.open("INBOX", box.list("INBOX").single().uid)
            assertTrue(body.html.contains("data:image/png;base64,"))      // shown again from the attached part
            assertTrue(body.attachments.isEmpty())
        }
    }

    @Test fun messagesMoveAndAreFlagged() {
        Mailbox(alex).use { box ->
            listOf("one", "two", "three").forEach { box.send(mail(it)) }
            val rows = box.list("INBOX").associateBy { it.subject }
            box.delete("INBOX", rows.getValue("one").uid)
            box.junk("INBOX", rows.getValue("two").uid)
            box.setFlag("INBOX", listOf(rows.getValue("three").uid), "flagged", true)
            assertTrue(box.list("INBOX").single().flagged)
            assertEquals("one", box.list("Trash").single().subject)
            assertEquals("two", box.list("Junk").single().subject)
            box.archive("INBOX", listOf(rows.getValue("three").uid))
            assertEquals(emptyList<Header>(), box.list("INBOX"))
            assertEquals("three", box.list("Archive").single().subject)
        }
    }

    @Test fun theServerSearchesAndFiltersActOnNewMail() {
        Mailbox(alex).use { box ->
            listOf("invoice March", "lunch").forEach { box.send(mail(it)) }
            assertEquals("invoice March", box.list("INBOX", query = "invoice").single().subject)
            val left = filter(box, box.list("INBOX"), Settings(rules = listOf(Rule("subject", "invoice", "archive"))))
            assertEquals("lunch", left.single().subject)
            assertEquals("invoice March", box.list("Archive").single().subject)
        }
    }

    @Test fun aLineBreakCannotBeSlippedIntoAnAddress() {
        Mailbox(alex).use { box ->
            assertTrue(runCatching { box.send(Draft(to = "a@example.test\r\nBcc: b@example.test", html = "x")) }.isFailure)
        }
    }
}
