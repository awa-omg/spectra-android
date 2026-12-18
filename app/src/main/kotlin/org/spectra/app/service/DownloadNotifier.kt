package org.spectra.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.spectra.app.MainActivity
import org.spectra.app.R
import org.spectra.app.core.Download
import org.spectra.app.core.Node
import org.spectra.app.core.SpectraErrors

class DownloadNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val announced = HashSet<String>()
    private var primed = false

    init {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.download_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    suspend fun sync() {
        val items = Node.downloads().items
        if (!primed) {
            items.filter { it.state == "done" || it.state == "failed" }.forEach { announced.add(key(it)) }
            primed = true
        }
        items.forEach { item ->
            when (item.state) {
                "queued", "running" -> progress(item)
                "done" -> finished(
                    item,
                    context.getString(R.string.download_done_title, label(item)),
                    context.getString(R.string.download_done_text),
                )
                "failed" -> finished(
                    item,
                    context.getString(R.string.download_failed_title, label(item)),
                    if (item.error.isBlank()) context.getString(R.string.download_failed_text) else SpectraErrors.localize(item.error),
                )
            }
        }
    }

    private fun progress(item: Download) {
        val queued = item.state == "queued"
        val title = if (queued) {
            context.getString(R.string.download_queued_title, label(item))
        } else {
            context.getString(R.string.download_running_title, label(item))
        }
        val text = if (queued) {
            context.getString(R.string.download_queued_text)
        } else {
            context.getString(R.string.download_running_text, peer(item), "${percent(item)}%")
        }
        val builder = base(title, text).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
        if (!queued && item.total > 0) {
            builder.setProgress(100, percent(item), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        manager.notify(progressId(item), builder.build())
    }

    private fun finished(item: Download, title: String, text: String) {
        manager.cancel(progressId(item))
        if (!announced.add(key(item))) return
        manager.notify(finishedId(item), base(title, text).setAutoCancel(true).build())
    }

    private fun base(title: String, text: String): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
    }

    private fun label(item: Download): String = item.title.ifBlank { item.hash.take(8) }

    private fun peer(item: Download): String {
        val name = item.peer.ifBlank { "" }
        return if (name.length == 64) name.take(10) + "…" else name.ifBlank { "—" }
    }

    private fun percent(item: Download): Int =
        if (item.total > 0) ((item.done * 100) / item.total).toInt().coerceIn(0, 100) else 0

    private fun key(item: Download): String = item.state + ":" + item.hash

    private fun progressId(item: Download): Int = ("dl:" + item.hash).hashCode()

    private fun finishedId(item: Download): Int = ("end:" + item.hash).hashCode()

    private companion object {
        const val CHANNEL_ID = "downloads"
    }
}
