package io.github.makahar.donamail

import org.junit.Assert.assertEquals
import org.junit.Test

class SecurityTest {
    private fun level(name: String, address: String, html: String = "", files: List<String> = emptyList()) =
        Security.analyse(name, address, html = html, files = files).level

    @Test fun honestMailIsLeftAlone() {
        assertEquals("", level("Ann", "ann@example.org", "<a href=\"https://example.org/menu\">menu</a>"))
        assertEquals("", level("PayPal", "service@paypal.com"))
        assertEquals("", level("Gmail Team", "no-reply@gmail.com"))
    }

    @Test fun forgedSendersAreFlagged() {
        listOf("PayPal" to "help@secure-mail.xyz", "Kim" to "kim@paypa1.com", "Kim" to "kim@paypal-login.com",
            "boss@school.al" to "thief@evil.example", "Kim" to "kim@rnicrosoft.com")
            .forEach { assertEquals(it.toString(), "danger", level(it.first, it.second)) }
    }

    @Test fun deceptiveLinksAndProgramsAreFlagged() {
        assertEquals("danger", level("A", "a@b.example", "<a href=\"https://evil.example/x\">www.yourbank.com</a>"))
        assertEquals("caution", level("A", "a@b.example", "<a href=\"http://192.168.1.9/a\">open</a>"))
        assertEquals("danger", level("A", "a@b.example", files = listOf("invoice.pdf.exe")))
        assertEquals("caution", level("A", "a@b.example", files = listOf("login.html")))
    }

    @Test fun onlyTheReceivingServerIsBelieved() {
        fun check(header: String) = Security.authentication(header, "imap.gmail.com", "a@gmail.com")
        assertEquals("verified", check("mx.google.com; dmarc=pass"))
        assertEquals("failed", check("mx.google.com; dmarc=fail"))
        assertEquals("unknown", check("mx.evil.example; dmarc=pass"))
    }
}
