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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Looks for new mail about every 15 minutes, the shortest interval Android allows without a server. */
class NewMail(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val store = Store(applicationContext)
        store.accounts().forEach { account ->
            runCatching {
                Mailbox(account).use { box ->
                    val rows = box.list("INBOX", 20)
                    val last = store.lastSeen(account.address)
                    if (last >= 0) rows.filter { it.uid > last && !it.seen && !it.verdict.spam }.take(5).forEach { announce(it) }
                    rows.maxOfOrNull { it.uid }?.let { store.setLastSeen(account.address, maxOf(it, last)) }
                }
            }      // one mailbox that cannot be reached does not stop the others
        }
        return Result.success()
    }

    private fun announce(mail: Header) {
        val context = applicationContext
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("mail", "New mail", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify((mail.account + mail.uid).hashCode(), NotificationCompat.Builder(context, "mail")
            .setSmallIcon(R.drawable.ic_mail).setContentTitle(mail.fromName).setContentText(mail.subject)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<NewMail>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("new-mail", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
