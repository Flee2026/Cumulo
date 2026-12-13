package cumulo.app.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import cumulo.app.AppGraph
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Bounded alarm playback; notification channels remain the user's sound/vibration controls. */
class ReminderAlarmService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Request>()
    private var active: Request? = null
    private var player: MediaPlayer? = null
    private var vibrationEndsAt = 0L
    private var lastStartId = 0
    private val finish = Runnable { finishCurrent() }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val request = intent?.getStringExtra(EXTRA_TOKEN)?.let { pending.remove(it) }
        if (request == null || request.cancelled) {
            request?.answer(false)
            if (active == null && queue.isEmpty()) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        try {
            if (!channelAllowed(this, request.notification.channelId)) {
                request.answer(false)
                if (active == null) stopSelfResult(startId)
                return START_NOT_STICKY
            }
            if (active == null) {
                startForeground(request.notificationId, request.notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                getSystemService(NotificationManager::class.java)
                    .notify(request.notificationId, request.notification)
            }
            queue.addLast(request)
            request.answer(true)
            if (active == null) playNext()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Alarm foreground publication rejected", error)
            request.answer(false)
            if (active == null) stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    private fun playNext() {
        val request = queue.removeFirstOrNull()
        if (request == null) {
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelfResult(lastStartId)
            return
        }
        active = request
        if (request.cancelled || !channelAllowed(this, request.notification.channelId)) {
            finishCurrent()
            return
        }
        startForeground(request.notificationId, request.notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        val nm = getSystemService(NotificationManager::class.java)
        val channel = nm.getNotificationChannel(request.notification.channelId)
        if (!alarmsAllowed(nm) || channel == null) {
            finishCurrent()
            return
        }
        val actualPattern = alarmPattern(channel.vibrationPattern)
        if (channel.shouldVibrate()) {
            runCatching {
                getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
                    VibrationEffect.createWaveform(actualPattern, -1),
                    VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build(),
                )
                vibrationEndsAt = SystemClock.uptimeMillis() + actualPattern.sum().coerceAtMost(3_000)
            }.onFailure { Log.e(TAG, "Alarm vibration failed", it) }
        }
        val audio = getSystemService(AudioManager::class.java)
        val sound = if (channel.sound == null) null else if (channel.hasUserSetSound()) channel.sound
            else NotificationChannelRegistrar.reminderSound(this)
        if (sound == null || audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            handler.postDelayed(finish, (vibrationEndsAt - SystemClock.uptimeMillis()).coerceAtLeast(0))
            return
        }
        val media = MediaPlayer()
        player = media
        try {
            media.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            media.isLooping = false
            media.setDataSource(this, sound)
            media.setOnPreparedListener {
                if (active !== request || request.cancelled || !alarmsAllowed(nm) ||
                    !channelAllowed(this, request.notification.channelId)) {
                    finishCurrent()
                } else {
                    media.start()
                    // Start this watchdog after prepare; normal completion preserves the full tail.
                    handler.removeCallbacks(finish)
                    handler.postDelayed(finish, media.duration.toLong().coerceIn(1, 3_000) + 1_000)
                }
            }
            media.setOnCompletionListener {
                handler.removeCallbacks(finish)
                handler.postDelayed(finish, (vibrationEndsAt - SystemClock.uptimeMillis()).coerceAtLeast(0))
            }
            media.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "Alarm audio failed: $what/$extra")
                handler.removeCallbacks(finish)
                handler.post(finish)
                true
            }
            handler.postDelayed(finish, 5_000)
            media.prepareAsync()
        } catch (error: Exception) {
            Log.e(TAG, "Alarm audio could not start", error)
            handler.removeCallbacks(finish)
            handler.postDelayed(finish, (vibrationEndsAt - SystemClock.uptimeMillis()).coerceAtLeast(0))
        }
    }

    private fun finishCurrent() {
        handler.removeCallbacks(finish)
        player?.release()
        player = null
        getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        vibrationEndsAt = 0
        active = null
        stopForeground(STOP_FOREGROUND_DETACH)
        playNext()
    }

    private fun stopRequest(notificationId: Int?) {
        queue.removeAll { notificationId == null || it.notificationId == notificationId }
        if (active != null && (notificationId == null || active?.notificationId == notificationId)) {
            finishCurrent()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        queue.clear()
        active = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private class Request(val notificationId: Int, val notification: Notification) {
        val latch = CountDownLatch(1)
        @Volatile var accepted = false
        @Volatile var cancelled = false
        fun answer(value: Boolean) { accepted = value; latch.countDown() }
    }

    companion object {
        private const val TAG = "CumuloAlarm"
        private const val EXTRA_TOKEN = "cumulo.alarm.request"
        private val ALARM_PATTERN = longArrayOf(0, 800, 200, 800)
        private val LEGACY_PATTERN = longArrayOf(0, 120, 80, 120)
        private val SHORT_PATTERN = longArrayOf(0, 400, 150, 400)
        private val pending = ConcurrentHashMap<String, Request>()
        @Volatile private var instance: ReminderAlarmService? = null

        /** Called from the delivery worker, never from the main thread. */
        fun publish(context: Context, notificationId: Int, notification: Notification): Boolean {
            if (!channelAllowed(context, notification.channelId)) return false
            val settings = AppGraph.container(context).queries.settings
            if (!settings.notificationsEnabled()) return false
            val nm = context.getSystemService(NotificationManager::class.java)
            val channel = nm.getNotificationChannel(notification.channelId) ?: return false
            if (settings.muted() || !alarmsAllowed(nm) ||
                (channel.sound == null && !channel.shouldVibrate())) {
                nm.notify(notificationId, notification)
                return true
            }
            if (Looper.myLooper() == Looper.getMainLooper()) return false
            val token = UUID.randomUUID().toString()
            val request = Request(notificationId, notification)
            pending[token] = request
            return try {
                context.startForegroundService(Intent(context, ReminderAlarmService::class.java)
                    .putExtra(EXTRA_TOKEN, token))
                if (request.latch.await(4, TimeUnit.SECONDS)) request.accepted else {
                    request.cancelled = true
                    pending.remove(token)
                    stop(context, notificationId)
                    Log.e(TAG, "Alarm foreground publication timed out")
                    false
                }
            } catch (error: Exception) {
                pending.remove(token)
                request.cancelled = true
                Log.e(TAG, "Alarm service start rejected", error)
                false
            }
        }

        /** Stops current and queued playback without cancelling the user's notification. */
        fun stop(context: Context, notificationId: Int? = null) {
            pending.values.filter { notificationId == null || it.notificationId == notificationId }
                .forEach { it.cancelled = true; it.answer(false) }
            val service = instance ?: return
            service.handler.post { service.stopRequest(notificationId) }
        }

        private fun channelAllowed(context: Context, channelId: String): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            val nm = context.getSystemService(NotificationManager::class.java)
            val channel = nm.getNotificationChannel(channelId) ?: return false
            if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
            return channel.group?.let { nm.getNotificationChannelGroup(it)?.isBlocked } != true
        }

        private fun alarmsAllowed(nm: NotificationManager): Boolean = runCatching {
            val filter = nm.currentInterruptionFilter
            val categories = if (filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                nm.consolidatedNotificationPolicy.priorityCategories else 0
            alarmPolicyAllows(filter, categories)
        }.getOrDefault(false)

        internal fun alarmPolicyAllows(filter: Int, priorityCategories: Int): Boolean = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_ALARMS -> true
            NotificationManager.INTERRUPTION_FILTER_PRIORITY ->
                priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS != 0
            else -> false
        }

        internal fun alarmPattern(channelPattern: LongArray?): LongArray =
            if (channelPattern == null || channelPattern.contentEquals(LEGACY_PATTERN) ||
                channelPattern.contentEquals(SHORT_PATTERN)) ALARM_PATTERN.copyOf()
            else channelPattern.copyOf()
    }
}
