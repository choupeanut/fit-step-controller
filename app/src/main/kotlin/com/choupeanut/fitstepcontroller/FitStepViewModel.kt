package com.choupeanut.fitstepcontroller

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.choupeanut.fitstepcontroller.data.HealthConnectGateway
import com.choupeanut.fitstepcontroller.data.HealthConnectStepWriter
import com.choupeanut.fitstepcontroller.data.SharedPreferencesWalkingSessionStore
import com.choupeanut.fitstepcontroller.data.StepWriteRequest
import com.choupeanut.fitstepcontroller.domain.StepAvailability
import com.choupeanut.fitstepcontroller.domain.StepPlanner
import com.choupeanut.fitstepcontroller.domain.WalkingPlan
import com.choupeanut.fitstepcontroller.domain.WalkingPlanInput
import com.choupeanut.fitstepcontroller.domain.WalkingSessionController
import com.choupeanut.fitstepcontroller.domain.WalkingSessionState
import com.choupeanut.fitstepcontroller.service.WalkingSessionService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

data class WalkingUiState(
    val state: String = "Idle",
    val writtenSteps: Long = 0,
    val targetSteps: Long = 0,
    val percent: Int = 0,
    val isActive: Boolean = false,
    val isPaused: Boolean = false,
    val error: String? = null,
    val currentSpeedKmh: Double = 0.0,
    val remainingMillis: Long = 0L,
    val estimatedEndAtMillis: Long = -1L,
)

private const val SPEED_UPDATE_THROTTLE_MILLIS = 250L

/**
 * Validates the Mode 1 text inputs and returns the plan, or a failure whose message is
 * shown to the user. A comma decimal separator is accepted for the stride.
 */
internal fun parseWalkingPlan(
    planner: StepPlanner,
    speedKmh: Double,
    targetText: String,
    strideText: String,
): Result<WalkingPlan> = runCatching {
    val target = targetText.toLongOrNull() ?: 0L
    require(target > 0) { "請輸入大於 0 的目標步數" }
    val stride = strideText.trim().replace(',', '.').toDoubleOrNull()
    require(stride != null && stride in StepPlanner.MIN_STRIDE_METERS..StepPlanner.MAX_STRIDE_METERS) {
        "步幅需介於 ${StepPlanner.MIN_STRIDE_METERS}–${StepPlanner.MAX_STRIDE_METERS} 公尺"
    }
    planner.createWalkingPlan(WalkingPlanInput(speedKmh, target, stride)).also { plan ->
        require(plan.duration <= WalkingSessionController.MAX_SESSION_DURATION) {
            "預估時間超過 ${WalkingSessionController.MAX_SESSION_DURATION.toHours()} 小時上限，請提高速度或減少目標步數"
        }
    }
}

/**
 * Screen state and Health Connect work for [MainActivity]. Living in a ViewModel keeps
 * inputs and an in-flight Mode 2 batch alive across rotation and other config changes.
 */
class FitStepViewModel(application: Application) : AndroidViewModel(application) {
    private val healthGateway = HealthConnectGateway(application)
    private val walkingStore = SharedPreferencesWalkingSessionStore(application)
    private val planner = StepPlanner()

    var hasHealthPermission by mutableStateOf(false)
        private set
    var status by mutableStateOf(INITIAL_STATUS)
        private set

    var speed by mutableDoubleStateOf(5.0)
        private set
    var stride by mutableStateOf("0.75")
    var walkTarget by mutableStateOf("1000")
        private set
    var walkingUiState by mutableStateOf(WalkingUiState())
        private set
    private var isSpeedDragging = false
    private var speedDispatchJob: Job? = null
    private var lastSpeedDispatchAt = 0L

    var availability by mutableStateOf<StepAvailability?>(null)
        private set
    var availabilityStatus by mutableStateOf("尚未掃描")
        private set
    var availabilityScanning by mutableStateOf(false)
        private set
    var backfillSteps by mutableStateOf("1000")
        private set
    var limitToLast12Hours by mutableStateOf(true)
        private set

    var directSteps by mutableStateOf("500")
        private set
    var directStatus by mutableStateOf("尚未執行")
        private set
    var directWriting by mutableStateOf(false)
        private set

    val walkingPlan: Result<WalkingPlan>
        get() = parseWalkingPlan(planner, speed, walkTarget, stride)

    private val progressReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == WalkingSessionService.ACTION_PROGRESS) onProgress(intent)
        }
    }

    init {
        ContextCompat.registerReceiver(
            application,
            progressReceiver,
            IntentFilter(WalkingSessionService.ACTION_PROGRESS),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        loadPersistedSession()
    }

    override fun onCleared() {
        getApplication<Application>().unregisterReceiver(progressReceiver)
    }

    // region Health Connect permission

    val healthPermissions: Set<String> get() = healthGateway.permissions
    fun healthPermissionContract() = healthGateway.permissionContract()
    fun isHealthConnectAvailable() = healthGateway.status() == HealthConnectClient.SDK_AVAILABLE
    fun healthConnectInstallIntent() = healthGateway.installIntent()

    /**
     * Re-checks permissions on every resume: the user may grant or revoke them in the
     * Health Connect settings while the app is in the background.
     */
    fun onResume() {
        viewModelScope.launch {
            val available = isHealthConnectAvailable()
            val granted = available && runCatching { healthGateway.hasPermissions() }.getOrDefault(false)
            if (granted != hasHealthPermission || status == INITIAL_STATUS) {
                hasHealthPermission = granted
                status = when {
                    granted -> "Health Connect 權限已啟用"
                    available -> "需要 Health Connect 步數讀取與寫入權限"
                    else -> "此裝置需要安裝或更新 Health Connect"
                }
            }
            scanAvailability()
        }
    }

    fun onPermissionResult(granted: Set<String>) {
        hasHealthPermission = granted.containsAll(healthGateway.permissions)
        status = if (hasHealthPermission) "Health Connect 權限已啟用" else "需要 Health Connect 步數讀取與寫入權限"
        scanAvailability()
    }

    // endregion

    // region Mode 1: paced walking

    fun onWalkTargetChange(value: String) {
        walkTarget = value.filter(Char::isDigit)
    }

    fun onSpeedChange(value: Double) {
        isSpeedDragging = true
        speed = value
        if (!walkingUiState.isActive || walkingUiState.isPaused) return
        val elapsed = SystemClock.elapsedRealtime() - lastSpeedDispatchAt
        speedDispatchJob?.cancel()
        if (elapsed >= SPEED_UPDATE_THROTTLE_MILLIS) {
            dispatchSpeed(value)
        } else {
            speedDispatchJob = viewModelScope.launch {
                delay(SPEED_UPDATE_THROTTLE_MILLIS - elapsed)
                dispatchSpeed(value)
            }
        }
    }

    fun onSpeedChangeFinished(value: Double) {
        if (walkingUiState.isActive && !walkingUiState.isPaused) {
            speedDispatchJob?.cancel()
            dispatchSpeed(value)
        }
        isSpeedDragging = false
    }

    private fun dispatchSpeed(value: Double) {
        lastSpeedDispatchAt = SystemClock.elapsedRealtime()
        app().startService(WalkingSessionService.updateSpeedIntent(app(), value))
    }

    fun startWalking() {
        val plan = walkingPlan.getOrElse {
            status = it.message ?: "步行計畫無效"
            return
        }
        ContextCompat.startForegroundService(
            app(),
            WalkingSessionService.startIntent(app(), plan.speedKmh, plan.targetSteps, plan.strideMeters),
        )
        walkingUiState = WalkingUiState(
            state = "Starting",
            targetSteps = plan.targetSteps,
            isActive = true,
            currentSpeedKmh = plan.speedKmh,
            remainingMillis = plan.duration.toMillis(),
            estimatedEndAtMillis = System.currentTimeMillis() + plan.duration.toMillis(),
        )
        status = "持續步行已開始：目標 ${plan.targetSteps} 步"
    }

    fun pauseWalking() {
        app().startService(WalkingSessionService.pauseIntent(app()))
        walkingUiState = walkingUiState.copy(state = "Paused", isPaused = true)
        status = "持續步行已暫停"
    }

    fun resumeWalking() {
        app().startService(WalkingSessionService.resumeIntent(app()))
        walkingUiState = walkingUiState.copy(state = "Running", isPaused = false)
        status = "持續步行已繼續"
    }

    fun stopWalking() {
        app().startService(WalkingSessionService.stopIntent(app()))
        walkingUiState = WalkingUiState(state = "Stopped")
        status = "持續步行已停止"
    }

    private fun loadPersistedSession() {
        val persisted = walkingStore.load() ?: return
        val remainingMillis = (
            (persisted.plan.targetSteps - persisted.confirmedSteps).coerceAtLeast(0L) /
                persisted.plan.stepsPerSecond * 1_000.0
            ).toLong().coerceAtLeast(0L)
        walkingUiState = WalkingUiState(
            state = persisted.state.name,
            writtenSteps = persisted.confirmedSteps,
            targetSteps = persisted.plan.targetSteps,
            percent = (persisted.confirmedSteps * 100 / persisted.plan.targetSteps).toInt().coerceIn(0, 100),
            isActive = persisted.state == WalkingSessionState.RUNNING ||
                persisted.state == WalkingSessionState.PAUSED,
            isPaused = persisted.state == WalkingSessionState.PAUSED,
            error = persisted.error,
            currentSpeedKmh = persisted.plan.speedKmh,
            remainingMillis = remainingMillis,
            estimatedEndAtMillis = if (persisted.state == WalkingSessionState.RUNNING) {
                System.currentTimeMillis() + remainingMillis
            } else {
                -1L
            },
        )
        speed = persisted.plan.speedKmh
    }

    private fun onProgress(intent: Intent) {
        val progressState = intent.getStringExtra(WalkingSessionService.EXTRA_STATE) ?: "Running"
        val error = intent.getStringExtra(WalkingSessionService.EXTRA_ERROR)
        val currentSpeed = intent.getDoubleExtra(WalkingSessionService.EXTRA_CURRENT_SPEED_KMH, speed)
        walkingUiState = WalkingUiState(
            state = progressState,
            writtenSteps = intent.getLongExtra(WalkingSessionService.EXTRA_WRITTEN_STEPS, 0L),
            targetSteps = intent.getLongExtra(WalkingSessionService.EXTRA_TARGET_STEPS, 0L),
            percent = intent.getIntExtra(WalkingSessionService.EXTRA_PERCENT, 0),
            isActive = progressState.uppercase() in setOf("RUNNING", "PAUSED", "STARTING"),
            isPaused = intent.getBooleanExtra(WalkingSessionService.EXTRA_PAUSED, false),
            error = error,
            currentSpeedKmh = currentSpeed,
            remainingMillis = intent.getLongExtra(WalkingSessionService.EXTRA_REMAINING_MILLIS, 0L),
            estimatedEndAtMillis = intent.getLongExtra(WalkingSessionService.EXTRA_ESTIMATED_END_AT, -1L),
        )
        // A progress broadcast can arrive mid-drag; never overwrite the gesture's value.
        if (currentSpeed > 0.0 && !isSpeedDragging) speed = currentSpeed
        if (error != null) {
            status = error
        } else if (progressState.equals("COMPLETED", ignoreCase = true)) {
            status = "持續步行已完成：${walkingUiState.writtenSteps} 步"
        }
    }

    // endregion

    // region Mode 2: empty-window backfill

    fun onBackfillStepsChange(value: String) {
        backfillSteps = value.filter(Char::isDigit)
    }

    fun onLimitToLast12HoursChange(checked: Boolean) {
        limitToLast12Hours = checked
        availability = null
        availabilityStatus = "補步範圍已變更，正在重新掃描"
        scanAvailability()
    }

    fun scanAvailability() {
        if (!hasHealthPermission || availabilityScanning) return
        availabilityScanning = true
        viewModelScope.launch {
            try {
                runCatching { writer().readBackfillAvailability(limitToLast12Hours = limitToLast12Hours) }
                    .onSuccess { result ->
                        availability = result
                        availabilityStatus = if (result == null) {
                            "今日可掃描時段從本地 00:00 開始"
                        } else {
                            "已找到 ${result.availableWindows.size} 個可用空檔"
                        }
                    }
                    .onFailure { failure ->
                        availabilityStatus = failure.message ?: "無法讀取 Health Connect 步數"
                        status = availabilityStatus
                    }
            } finally {
                availabilityScanning = false
            }
        }
    }

    fun backfill() {
        val requested = backfillSteps.toLongOrNull() ?: 0L
        val current = availability
        val rejection = when {
            requested <= 0L -> "請輸入大於 0 的步數"
            current == null && limitToLast12Hours -> "尚未取得今天內最近 12 小時空檔，請先重新掃描"
            current == null -> "尚未取得今日空檔，請先重新掃描"
            requested > current.maxSteps -> "要求 $requested 步，超過目前上限 ${current.maxSteps} 步"
            else -> null
        }
        if (rejection != null) {
            availabilityStatus = rejection
            status = rejection
            return
        }
        availabilityScanning = true
        viewModelScope.launch {
            try {
                runCatching {
                    val writer = writer()
                    // Re-scan immediately before planning writes so a new record from
                    // another source cannot be overwritten.
                    val fresh = writer.readBackfillAvailability(limitToLast12Hours = limitToLast12Hours)
                        ?: error(
                            if (limitToLast12Hours) "今天內最近 12 小時尚無可掃描時段" else "今日可掃描時段從本地 00:00 開始",
                        )
                    availability = fresh
                    require(requested <= fresh.maxSteps) {
                        "要求 $requested 步，超過重新掃描後的上限 ${fresh.maxSteps} 步"
                    }
                    writer.backfillAvailableSteps(
                        rangeStart = fresh.rangeStart,
                        rangeEnd = fresh.rangeEnd,
                        requestedSteps = requested,
                        batchId = "mode2:${UUID.randomUUID()}",
                    )
                }.onSuccess { result ->
                    availability = result.finalAvailability
                    availabilityStatus = if (result.completed) {
                        "已在 ${result.allocations.size} 個空檔寫入 ${result.writtenSteps} 步"
                    } else {
                        "已寫入 ${result.writtenSteps}/${result.requestedSteps} 步；${result.failure ?: "尚未完成"}"
                    }
                    status = availabilityStatus
                }.onFailure { failure ->
                    availabilityStatus = failure.message ?: "空檔補步失敗"
                    status = availabilityStatus
                }
            } finally {
                availabilityScanning = false
            }
        }
    }

    // endregion

    // region Advanced direct entry

    fun onDirectStepsChange(value: String) {
        directSteps = value.filter(Char::isDigit)
    }

    fun directWrite() {
        val steps = directSteps.toLongOrNull() ?: 0L
        if (steps <= 0L) {
            directStatus = "請輸入大於 0 的步數"
            status = directStatus
            return
        }
        // Each press gets a new record ID, so a double tap must not start a second write.
        if (directWriting) return
        directWriting = true
        directStatus = "正在將 $steps 步寫入 Health Connect…"
        status = directStatus
        viewModelScope.launch {
            try {
                runCatching {
                    val result = writer().writeAndVerify(
                        StepWriteRequest(
                            interval = planner.directInterval(steps, Instant.now()),
                            clientRecordId = "direct:${UUID.randomUUID()}",
                        )
                    )
                    check(result.verified) { "Health Connect 紀錄驗證失敗" }
                    "已寫入 $steps 步；App 讀到 ${result.exactRecordCount} 筆紀錄，區間彙總 ${result.aggregateSteps ?: "無資料"} 步"
                }.onSuccess { message ->
                    directStatus = message
                    status = message
                }.onFailure {
                    directStatus = it.message ?: "直接寫入失敗"
                    status = directStatus
                }
            } finally {
                directWriting = false
            }
        }
    }

    // endregion

    private fun app(): Application = getApplication()

    private fun writer() = HealthConnectStepWriter(
        client = healthGateway.client(),
        appPackageName = app().packageName,
    )

    private companion object {
        const val INITIAL_STATUS = "正在檢查 Health Connect 權限…"
    }
}
