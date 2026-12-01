package com.choupeanut.fitstepcontroller.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.health.connect.client.HealthConnectClient
import com.choupeanut.fitstepcontroller.R
import com.choupeanut.fitstepcontroller.data.HealthConnectStepWriter
import com.choupeanut.fitstepcontroller.data.SharedPreferencesWalkingSessionStore
import com.choupeanut.fitstepcontroller.domain.StepPlanner
import com.choupeanut.fitstepcontroller.domain.WalkingSessionController
import com.choupeanut.fitstepcontroller.domain.WalkingSessionSnapshot
import com.choupeanut.fitstepcontroller.domain.WalkingSessionState
import com.choupeanut.fitstepcontroller.domain.WalkingPlanInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class WalkingSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val planner = StepPlanner()
    private var controller: WalkingSessionController? = null
    private var sessionLoaded = false
    /** Serializes every controller operation, including an in-flight provider write. */
    private val sessionMutex = Mutex()
    /** Preserves the order of lifecycle commands received by onStartCommand. */
    private var commandTail: Job? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    /**
     * The startId the running loop passes to stopSelf. Speed updates also advance the
     * service's latest startId, so they hand theirs to the loop; otherwise stopSelf(oldId)
     * is a no-op and a finished session keeps its foreground service alive.
     */
    @Volatile private var loopStartId = 0

    private val sessionStore by lazy { SharedPreferencesWalkingSessionStore(this) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent, startId)
            ACTION_UPDATE_SPEED -> updateSpeed(intent, startId)
            ACTION_PAUSE -> pauseSession(startId)
            ACTION_RESUME -> resumeSession(startId)
            ACTION_STOP -> stopSession(startId)
            null -> restoreSession(startId)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        releaseCpuWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
        enqueueCommand {
            try {
                failAndPublish("已達 Android 前景服務（dataSync）時間上限")
            } catch (_: CancellationException) {
                return@enqueueCommand
            } finally {
                releaseCpuWakeLock()
                stopSelf(startId)
            }
        }
    }

    private fun startSession(intent: Intent, startId: Int) {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("正在準備步行"))

        val speed = intent.getDoubleExtra(EXTRA_SPEED_KMH, 5.0)
        val target = intent.getLongExtra(EXTRA_TARGET_STEPS, 1000L)
        val stride = intent.getDoubleExtra(EXTRA_STRIDE_METERS, 0.75)

        enqueueCommand {
            try {
                stopLoopAndJoin()
                val started = sessionMutex.withLock {
                    requireController().start(WalkingPlanInput(speed, target, stride)).also {
                        sessionLoaded = true
                    }
                }
                publishProgress(started)
                launchLoop(startId)
            } catch (cancelled: CancellationException) {
                return@enqueueCommand
            } catch (failure: Throwable) {
                failAndPublish(failure.message ?: "無法開始步行")
                stopSelf(startId)
            }
        }
    }

    private fun restoreSession(startId: Int) {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("正在恢復步行"))
        enqueueCommand {
            try {
                val restored = sessionMutex.withLock {
                    requireController().restore().also { sessionLoaded = true }
                }
                if (restored == null) {
                    stopSelf(startId)
                    return@enqueueCommand
                }
                publishProgress(restored)
                if (restored.state == WalkingSessionState.RUNNING) {
                    launchLoop(startId)
                } else {
                    // Paused and terminal sessions must not keep a dataSync FGS alive.
                    stopSelf(startId)
                }
            } catch (cancelled: CancellationException) {
                return@enqueueCommand
            } catch (failure: Throwable) {
                failAndPublish(failure.message ?: "無法恢復步行")
                stopSelf(startId)
            }
        }
    }

    private fun resumeSession(startId: Int) {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("正在繼續步行"))
        enqueueCommand {
            try {
                stopLoopAndJoin()
                val resumed = sessionMutex.withLock {
                    val current = requireController().restore()
                    sessionLoaded = current != null
                    if (current?.state == WalkingSessionState.PAUSED) {
                        requireController().resume()
                    } else {
                        current
                    }
                }
                if (resumed == null) {
                    stopSelf(startId)
                    return@enqueueCommand
                }
                publishProgress(resumed)
                if (resumed.state == WalkingSessionState.RUNNING) {
                    launchLoop(startId)
                } else {
                    stopSelf(startId)
                }
            } catch (cancelled: CancellationException) {
                return@enqueueCommand
            } catch (failure: Throwable) {
                failAndPublish(failure.message ?: "無法繼續步行")
                stopSelf(startId)
            }
        }
    }

    private fun stopSession(startId: Int) {
        enqueueCommand {
            try {
                stopLoopAndJoin()
                val stopped = sessionMutex.withLock {
                    val restored = requireController().restore()
                    sessionLoaded = restored != null
                    if (restored == null) null else requireController().stop()
                }
                if (stopped != null) publishProgress(stopped)
            } catch (cancelled: CancellationException) {
                return@enqueueCommand
            } catch (failure: Throwable) {
                failAndPublish(failure.message ?: "無法停止步行")
            } finally {
                releaseCpuWakeLock()
                stopSelf(startId)
            }
        }
    }

    private fun updateSpeed(intent: Intent, startId: Int) {
        val speed = intent.getDoubleExtra(EXTRA_SPEED_KMH, Double.NaN)
        enqueueCommand {
            try {
                require(speed.isFinite()) { "Speed must be a finite number" }
                val updated = sessionMutex.withLock {
                    restoreControllerIfNeeded()
                    requireController().updateSpeed(speed)
                }
                publishProgress(updated)
            } catch (cancelled: CancellationException) {
                return@enqueueCommand
            } catch (failure: Throwable) {
                // A rejected speed (for example one that would exceed the five-hour
                // cap) must not fail the active session; leave the prior speed intact.
                publishError(
                    if (failure is IllegalArgumentException) {
                        "此速度會讓總時間超過 5 小時上限，已維持原速度"
                    } else {
                        failure.message ?: "無法調整速度"
                    }
                )
            } finally {
                val running = sessionMutex.withLock {
                    (sessionStore.load()?.state == WalkingSessionState.RUNNING).also { running ->
                        if (running) loopStartId = startId
                    }
                }
                // No running loop will stop the service for this startId, so stop it here.
                if (!running) stopSelf(startId)
            }
        }
    }

    private fun pauseSession(startId: Int) {
        // Cancel first, then join under the same mutex used by tick(). This prevents
        // an in-flight write from persisting RUNNING after PAUSED was saved.
        job?.cancel()
        enqueueCommand {
            try {
                stopLoopAndJoin()
                val paused = sessionMutex.withLock {
                    restoreControllerIfNeeded()
                    requireController().pause()
                }
                publishProgress(paused)
            } catch (cancelled: CancellationException) {
                return@enqueueCommand
            } catch (failure: Throwable) {
                failAndPublish(failure.message ?: "無法暫停步行")
            } finally {
                // A paused session is durable and can be resumed by a new foreground start.
                releaseCpuWakeLock()
                stopSelf(startId)
            }
        }
    }

    private fun launchLoop(startId: Int) {
        job?.cancel()
        loopStartId = startId
        job = scope.launch {
            while (true) {
                delay(TICK_INTERVAL_MILLIS)
                val snapshot = try {
                    sessionMutex.withLock {
                        requireController().tick().also(::publishProgress)
                    }
                } catch (cancelled: CancellationException) {
                    return@launch
                } catch (failure: Throwable) {
                    failAndPublish(failure.message ?: "步行寫入失敗")
                    releaseCpuWakeLock()
                    stopSelf(loopStartId)
                    return@launch
                }
                if (snapshot.state == WalkingSessionState.COMPLETED ||
                    snapshot.state == WalkingSessionState.FAILED ||
                    snapshot.state == WalkingSessionState.STOPPED
                ) {
                    releaseCpuWakeLock()
                    stopSelf(loopStartId)
                    return@launch
                }
            }
        }
    }

    private fun enqueueCommand(block: suspend () -> Unit) {
        val previous = commandTail
        commandTail = scope.launch {
            previous?.join()
            block()
        }
    }

    private fun createController(): WalkingSessionController {
        val writer = HealthConnectStepWriter(
            client = HealthConnectClient.getOrCreate(this),
            appPackageName = packageName,
        )
        return WalkingSessionController(
            planner = planner,
            writer = writer,
            store = sessionStore,
        )
    }

    private fun requireController(): WalkingSessionController {
        return controller ?: createController().also { controller = it }
    }

    private suspend fun failAndPublish(message: String) {
        val snapshot = sessionMutex.withLock {
            val current = sessionStore.load()
            if (current != null) {
                restoreControllerIfNeeded()
                requireController().fail(message)
            } else {
                null
            }
        }
        if (snapshot != null) publishProgress(snapshot) else notifyFailure(message)
    }

    private suspend fun stopLoopAndJoin() {
        job?.cancelAndJoin()
        job = null
    }

    private fun restoreControllerIfNeeded() {
        if (!sessionLoaded) {
            requireController().restore()
            sessionLoaded = true
        }
    }

    private fun publishProgress(snapshot: WalkingSessionSnapshot) {
        updateCpuWakeLock(snapshot.state)
        val target = snapshot.plan.targetSteps
        // Int, not Long: the UI reads it with getIntExtra, which returns 0 for a Long extra.
        val percent = (snapshot.confirmedSteps * 100 / target).toInt().coerceIn(0, 100)
        val state = snapshot.state.name
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            notification(
                "${localizedWalkingState(state)}：${snapshot.confirmedSteps}/$target 步（$percent%）· " +
                    "${"%.1f".format(snapshot.currentSpeedKmh)} km/h"
            ),
        )
        sendBroadcast(
            Intent(ACTION_PROGRESS).apply {
                setPackage(packageName)
                putExtra(EXTRA_STATE, state)
                putExtra(EXTRA_WRITTEN_STEPS, snapshot.confirmedSteps)
                putExtra(EXTRA_TARGET_STEPS, target)
                putExtra(EXTRA_PERCENT, percent)
                putExtra(EXTRA_PAUSED, snapshot.state == WalkingSessionState.PAUSED)
                putExtra(EXTRA_SESSION_ID, snapshot.sessionId)
                putExtra(EXTRA_ERROR, snapshot.error)
                putExtra(EXTRA_CURRENT_SPEED_KMH, snapshot.currentSpeedKmh)
                putExtra(EXTRA_REMAINING_MILLIS, snapshot.estimatedRemainingMillis)
                putExtra(EXTRA_ESTIMATED_END_AT, snapshot.estimatedEndAt?.toEpochMilli() ?: -1L)
            }
        )
    }

    private fun publishError(message: String) {
        val current = sessionStore.load()
        if (current == null) {
            notifyFailure(message)
            return
        }
        val remainingSteps = (
            current.plan.targetSteps - current.confirmedSteps - current.accruedSteps
        ).coerceAtLeast(0.0)
        val remainingMillis = (remainingSteps / current.plan.stepsPerSecond * 1_000.0)
            .toLong()
            .coerceAtLeast(0L)
        val estimatedEnd = if (current.state == WalkingSessionState.RUNNING) {
            java.time.Instant.now().plusMillis(remainingMillis)
        } else {
            null
        }
        val snapshot = WalkingSessionSnapshot(
            plan = current.plan,
            writtenSteps = current.confirmedSteps,
            isComplete = current.state == WalkingSessionState.COMPLETED,
            lastInterval = null,
            sessionId = current.sessionId,
            state = current.state,
            confirmedSteps = current.confirmedSteps,
            nextChunkIndex = current.nextChunkIndex,
            error = message,
            currentSpeedKmh = current.plan.speedKmh,
            accruedSteps = current.accruedSteps,
            estimatedRemainingMillis = remainingMillis,
            estimatedEndAt = estimatedEnd,
        )
        publishProgress(snapshot)
    }

    private fun updateCpuWakeLock(state: WalkingSessionState) {
        if (WalkingSessionBackgroundPolicy.requiresCpuWakeLock(state)) {
            acquireCpuWakeLock()
        } else {
            releaseCpuWakeLock()
        }
    }

    private fun acquireCpuWakeLock() {
        val powerManager = getSystemService(PowerManager::class.java)
        val lock = cpuWakeLock ?: powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "$packageName:walking-session",
        ).apply {
            setReferenceCounted(false)
        }.also { cpuWakeLock = it }
        if (!lock.isHeld) {
            // A paced plan is capped at five hours. The timeout is a final leak guard;
            // normal completion, pause, stop, failure, and service destruction release it.
            lock.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
        }
    }

    private fun releaseCpuWakeLock() {
        cpuWakeLock?.let { lock ->
            if (lock.isHeld) lock.release()
        }
    }

    /** A failure without a session is not a running service state, so it stays dismissable. */
    private fun notifyFailure(message: String) {
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            notification("失敗：$message", ongoing = false),
        )
    }

    private fun notification(text: String, ongoing: Boolean = true): Notification {
        val openApp = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_paw)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openApp)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.health_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "walking-session"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_START = "com.choupeanut.fitstepcontroller.START_WALKING"
        private const val ACTION_UPDATE_SPEED = "com.choupeanut.fitstepcontroller.UPDATE_WALKING_SPEED"
        private const val ACTION_PAUSE = "com.choupeanut.fitstepcontroller.PAUSE_WALKING"
        private const val ACTION_RESUME = "com.choupeanut.fitstepcontroller.RESUME_WALKING"
        private const val ACTION_STOP = "com.choupeanut.fitstepcontroller.STOP_WALKING"
        private const val EXTRA_SPEED_KMH = "speedKmh"
        const val EXTRA_TARGET_STEPS = "targetSteps"
        private const val EXTRA_STRIDE_METERS = "strideMeters"
        private const val TICK_INTERVAL_MILLIS = 1_000L
        private const val WAKE_LOCK_TIMEOUT_MILLIS = 5 * 60 * 60 * 1_000L + 60_000L

        const val ACTION_PROGRESS = "com.choupeanut.fitstepcontroller.WALKING_PROGRESS"
        const val EXTRA_STATE = "state"
        const val EXTRA_WRITTEN_STEPS = "writtenSteps"
        const val EXTRA_PERCENT = "percent"
        const val EXTRA_PAUSED = "paused"
        const val EXTRA_SESSION_ID = "sessionId"
        const val EXTRA_ERROR = "error"
        const val EXTRA_CURRENT_SPEED_KMH = "currentSpeedKmh"
        const val EXTRA_REMAINING_MILLIS = "remainingMillis"
        const val EXTRA_ESTIMATED_END_AT = "estimatedEndAt"

        fun startIntent(context: Context, speedKmh: Double, targetSteps: Long, strideMeters: Double): Intent {
            return Intent(context, WalkingSessionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SPEED_KMH, speedKmh)
                putExtra(EXTRA_TARGET_STEPS, targetSteps)
                putExtra(EXTRA_STRIDE_METERS, strideMeters)
            }
        }

        fun stopIntent(context: Context): Intent {
            return Intent(context, WalkingSessionService::class.java).apply {
                action = ACTION_STOP
            }
        }

        fun updateSpeedIntent(context: Context, speedKmh: Double): Intent {
            return Intent(context, WalkingSessionService::class.java).apply {
                action = ACTION_UPDATE_SPEED
                putExtra(EXTRA_SPEED_KMH, speedKmh)
            }
        }

        fun pauseIntent(context: Context): Intent {
            return Intent(context, WalkingSessionService::class.java).apply {
                action = ACTION_PAUSE
            }
        }

        fun resumeIntent(context: Context): Intent {
            return Intent(context, WalkingSessionService::class.java).apply {
                action = ACTION_RESUME
            }
        }
    }
}

/** User-facing label for a walking state name; shared by the notification and the UI. */
internal fun localizedWalkingState(state: String): String = when (state.uppercase()) {
    "STARTING" -> "準備中"
    "RUNNING" -> "執行中"
    "PAUSED" -> "已暫停"
    "STOPPED" -> "已停止"
    "COMPLETED" -> "已完成"
    "FAILED", "ERROR" -> "發生錯誤"
    "IDLE" -> "尚未開始"
    else -> state
}
