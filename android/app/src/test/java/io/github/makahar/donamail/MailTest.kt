package io.github.makahar.donamail

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetupTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Sends, reads, deletes and junks against a real IMAP and SMTP server running on this computer. */
class MailTest {
    private val server = GreenMail(ServerSetupTest.SMTP_IMAP)
    private lateinit var alex: Account

    @Before fun start() {
        server.start()
        val user = server.setUser("alex@example.test", "secret")
        alex = Account("alex@example.test", "Alex", "secret",
            Server("127.0.0.1", ServerSetupTest.IMAP.port, "none"), Server("127.0.0.1", ServerSetupTest.SMTP.port, "none"))
        listOf("Sent", "Trash", "Junk").forEach { server.managers.imapHostManager.createMailbox(user, it) }
    }

    @After fun stop() = server.stop()

    @Test fun sendReadAndKeepACopy() {
        val data = byteArrayOf(1, 2, 3, 4)
        Mailbox(alex).use { box ->
            box.send(Draft(to = "alex@example.test", subject = "Héllo", text = "Body text",
                files = listOf(OutFile("plan.pdf", "application/pdf", data))))
            val row = box.list("INBOX").single()
            assertEquals("Héllo", row.subject)
            assertEquals("Alex", row.fromName)
            val body = box.open("INBOX", row.uid)
            assertEquals("Body text", body.text.trim())
            assertEquals("plan.pdf", body.attachments.single().name)
            assertArrayEquals(data, box.attachment("INBOX", row.uid, 0))
            assertTrue(box.list("INBOX").single().seen)
            assertEquals(1, box.list("Sent").size)
        }
    }

    @Test fun deletedAndJunkMailMoves() {
        Mailbox(alex).use { box ->
            box.send(Draft(to = "alex@example.test", subject = "one", text = "x"))
            box.send(Draft(to = "alex@example.test", subject = "two", text = "x"))
            val rows = box.list("INBOX")
            box.delete("INBOX", rows.first { it.subject == "one" }.uid)
            box.junk("INBOX", rows.first { it.subject == "two" }.uid)
            assertEquals(emptyList<Header>(), box.list("INBOX"))
            assertEquals("one", box.list("Trash").single().subject)
            assertEquals("two", box.list("Junk").single().subject)
        }
    }

    @Test fun aLineBreakCannotBeSlippedIntoAnAddress() {
        Mailbox(alex).use { box ->
            assertTrue(runCatching { box.send(Draft(to = "a@example.test\r\nBcc: b@example.test", text = "x")) }.isFailure)
        }
    }
}
