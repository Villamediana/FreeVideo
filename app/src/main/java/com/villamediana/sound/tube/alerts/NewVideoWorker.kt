package com.villamediana.sound.tube.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.villamediana.sound.MainActivity
import com.villamediana.sound.R
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.tube.online.VideoItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Every couple of hours (with a network): the channels followed are looked at (their RSS, light) and
 * each video posted since the last look becomes a notification — in the app's language, a tap opens it.
 * The first look only notes the time (nothing old is announced).
 */
class NewVideoWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val tube = SoundApplication.graph.tube
        if (!tube.settings.current().newVideoAlerts) return Result.success()
        val store = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val since = store.getLong(KEY_SINCE, 0L)
        if (since == 0L) {
            store.edit().putLong(KEY_SINCE, now).apply()
            return Result.success()
        }
        val subs = tube.library.snapshot().subscriptions
        if (subs.isEmpty()) {
            store.edit().putLong(KEY_SINCE, now).apply()
            return Result.success()
        }
        val gate = Semaphore(4)
        val found = coroutineScope {
            subs.map { sub ->
                async {
                    gate.withPermit {
                        withTimeoutOrNull(15_000) {
                            runCatching { tube.source.latest(sub.channelUrl, sub.name, sub.avatarUrl) }.getOrNull()
                        }.orEmpty()
                    }
                }
            }.awaitAll().flatten()
        }
        val announced = store.getStringSet(KEY_IDS, emptySet()).orEmpty()
        val watched = runCatching { tube.library.watches(found.map { it.id }) }.getOrDefault(emptyMap())
        val fresh = found
            .asSequence()
            .filter { !it.short && !it.live && it.id !in announced && it.id !in watched }
            .filter { (it.uploadedAt ?: 0L) > since }
            .distinctBy { it.id }
            .sortedByDescending { it.uploadedAt ?: 0L }
            .take(MAX_PER_RUN)
            .toList()
        // RSS only had the original titles: the ones announced in the app's language.
        // (and a Short the feed passed off as a video is left out).
        val titled = runCatching { tube.source.localize(fresh, maxChannels = MAX_PER_RUN) }.getOrDefault(fresh).filter { !it.short }
        titled.forEach { notify(it) }
        val keep = (announced + titled.map { it.id }).toList().takeLast(200).toSet()
        store.edit().putLong(KEY_SINCE, now).putStringSet(KEY_IDS, keep).apply()
        return Result.success()
    }

    private fun notify(video: VideoItem) {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(context)
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("https://www.youtube.com/watch?v=${video.id}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(context, video.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.tube_new_video_from, video.channelName))
            .setContentText(video.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(video.title))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(video.id.hashCode(), n) }
    }

    companion object {
        private const val NAME = "freevideo-new-videos"
        private const val PREFS = "new_video_alerts"
        private const val KEY_SINCE = "since"
        private const val KEY_IDS = "announced"
        private const val CHANNEL = "new_videos"
        private const val GROUP = "new_videos"
        private const val MAX_PER_RUN = 5

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.tube_channel_new_videos), NotificationManager.IMPORTANCE_DEFAULT))
        }

        /** On (every 2 h with a network) or off. */
        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<NewVideoWorker>(2, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
