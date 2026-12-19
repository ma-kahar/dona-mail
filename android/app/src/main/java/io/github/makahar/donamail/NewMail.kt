package io.github.makahar.donamail

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

fun Store.screening(): Screening {
    val settings = settings()
    val known = contacts().filter { it.name.isNotBlank() && it.emails.isNotEmpty() }
        .associate { c -> c.name.lowercase() to c.emails.map { it.lowercase() }.toSet() }
    return Screening(settings.scan, settings.safe, settings.blocked, known, accounts().map { it.address }.toSet())
}

/** What the blocked list and the filter rules want done with a new message, or null. */
fun actionFor(mail: Header, settings: Settings): String? {
    if (Security.listed(mail.fromAddress, settings.blocked)) return "junk"
    val values = mapOf("from" to "${mail.fromName} <${mail.fromAddress}>", "to" to mail.to, "subject" to mail.subject)
    settings.rules.firstOrNull { it.text.isNotBlank() && values[it.field].orEmpty().contains(it.text, true) }?.let { return it.action }
    return if (settings.junkDangerous && mail.verdict.level == "danger") "junk" else null
}

/** Applies the filters to unread mail of an inbox. Returns the messages that stay. */
fun filter(box: Mailbox, rows: List<Header>, settings: Settings): List<Header> {
    if (settings.blocked.isEmpty() && settings.rules.isEmpty() && !settings.junkDangerous) return rows
    return rows.mapNotNull { mail ->
        if (mail.seen) mail else {
            val uids = listOf(mail.uid)
            var stays: Header? = mail
            runCatching {
                when (actionFor(mail, settings)) {
                    "junk" -> { box.junk(mail.folder, uids); stays = null }
                    "archive" -> { box.archive(mail.folder, uids); stays = null }
                    "trash" -> { box.delete(mail.folder, uids); stays = null }
                    "flag" -> if (!mail.flagged) { box.setFlag(mail.folder, uids, "flagged", true); stays = mail.copy(flagged = true) }
                    "read" -> { box.setFlag(mail.folder, uids, "seen", true); stays = mail.copy(seen = true) }
                }
            }
            stays
        }
    }
}

fun notify(context: Context, channel: String, label: String, id: Int, title: String, text: String) {
    if (android.os.Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(channel, label, NotificationManager.IMPORTANCE_DEFAULT))
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    manager.notify(id, NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_mail).setContentTitle(title)
        .setContentText(text).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
}

/** Looks for new mail and syncs the calendar about every 15 minutes, the shortest Android allows without a server. */
class NewMail(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val store = Store(applicationContext)
        val settings = store.settings()
        store.accounts().forEach { account ->
            runCatching {
                Mailbox(account, store.screening()).use { box ->
                    val rows = filter(box, box.list("INBOX", 20), settings)
                    val last = store.lastSeen(account.address)
                    if (last >= 0 && settings.notify && store.profile(account.address).notify)
                        rows.filter { it.uid > last && !it.seen && !it.verdict.spam }.take(5)
                            .forEach { notify(applicationContext, "mail", "New mail", it.key.hashCode(), it.fromName, it.subject) }
                    rows.maxOfOrNull { it.uid }?.let { store.setLastSeen(account.address, maxOf(it, last)) }
                }
            }      // one mailbox that cannot be reached does not stop the others
            val profile = store.profile(account.address)
            if (profile.davOn) runCatching { Dav.run(store, account, profile.davUrl, settings.davPrimary == account.address) }
        }
        Reminders.schedule(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<NewMail>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("new-mail", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** One delayed job for each event reminder of the coming two days. */
class Reminders(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        notify(applicationContext, "events", "Calendar reminders", id.hashCode(),
            inputData.getString("title").orEmpty(), inputData.getString("when").orEmpty())
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val work = WorkManager.getInstance(context)
            work.cancelAllWorkByTag("reminder")
            val now = LocalDateTime.now()
            val coming = Pim.occurrences(Store(context).events(), LocalDate.now(), LocalDate.now().plusDays(2))
            for ((at, event) in coming.distinctBy { it.second.id to it.first }) {
                val minutes = event.reminder ?: continue
                val delay = at.minusMinutes(minutes.toLong()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() - System.currentTimeMillis()
                if (delay < 0 || at < now) continue
                val data = Data.Builder().putString("title", event.title)
                    .putString("when", (if (event.allDay) "All day " else at.toLocalTime().toString().take(5) + " ") + event.location).build()
                work.enqueueUniqueWork("reminder-${event.id}-$at", ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<Reminders>().setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(data).addTag("reminder").build())
            }
        }
    }
}
