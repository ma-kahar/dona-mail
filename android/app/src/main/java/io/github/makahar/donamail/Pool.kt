package io.github.makahar.donamail

import jakarta.mail.FolderClosedException
import jakarta.mail.StoreClosedException
import java.util.concurrent.ConcurrentHashMap

/**
 * Signed-in connections kept for the next tap: signing in again each time took seconds.
 * Each lane has its own connection, so opening a message never waits behind a list update.
 */
object Pool {
    private const val IDLE_LIMIT = 4 * 60_000L      // older than this may be dead without saying so

    private class Slot {
        var box: Mailbox? = null
        var account: Account? = null
        var used = 0L
    }

    private val slots = ConcurrentHashMap<String, Slot>()

    /** [retry] repeats the work on a new connection if the kept one was dropped: only for work safe to repeat. */
    fun <T> use(account: Account, lane: String, screening: Screening, retry: Boolean = true, work: (Mailbox) -> T): T {
        val slot = slots.getOrPut("${account.address}/$lane") { Slot() }
        synchronized(slot) {
            val old = slot.box
            if (old != null && (slot.account != account || System.currentTimeMillis() - slot.used > IDLE_LIMIT ||
                    !retry && !old.alive())) drop(slot)
            while (true) {
                val fresh = slot.box == null
                val box = slot.box ?: Mailbox(account, screening).also { slot.box = it; slot.account = account }
                box.screening = screening
                try {
                    return work(box).also { slot.used = System.currentTimeMillis() }
                } catch (error: Exception) {
                    // a closed store says only "not connected", so the connection itself is asked as well
                    if (!lost(error) && box.alive()) throw error
                    drop(slot)
                    if (fresh || !retry) throw error
                }
            }
        }
    }

    private fun lost(error: Throwable) = generateSequence(error) { it.cause }
        .any { it is FolderClosedException || it is StoreClosedException || it is java.io.IOException }

    /** Closed on the side: saying goodbye on a dead connection can take half a minute. */
    private fun drop(slot: Slot) {
        val box = slot.box ?: return
        slot.box = null
        Thread { runCatching { box.close() } }.start()
    }

    /** After the network changed, or an account was removed. */
    fun clear(address: String? = null) {
        slots.keys.filter { address == null || it.startsWith("$address/") }.forEach { key ->
            val slot = slots.remove(key) ?: return@forEach
            Thread { synchronized(slot) { drop(slot) } }.start()
        }
    }
}
