package com.choupeanut.fitstepcontroller

import android.Manifest
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.choupeanut.fitstepcontroller.domain.StepAvailability
import com.choupeanut.fitstepcontroller.domain.WalkingPlan
import com.choupeanut.fitstepcontroller.service.localizedWalkingState
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

private val QUICK_SPEEDS_KMH = (3..10).toList()

private val FitStepColorScheme = lightColorScheme(
    primary = Color(0xFF176B67),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC4EEE7),
    onPrimaryContainer = Color(0xFF003733),
    secondary = Color(0xFFE47763),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDAD2),
    onSecondaryContainer = Color(0xFF3A0904),
    tertiary = Color(0xFF607C72),
    background = Color(0xFFFFFBF7),
    surface = Color(0xFFFFFBF7),
    surfaceVariant = Color(0xFFE2F0EC),
    onSurface = Color(0xFF17201E),
    onSurfaceVariant = Color(0xFF3F4A47),
    outline = Color(0xFF6F7976),
    outlineVariant = Color(0xFFBFC9C5),
    // Material3 1.2 cards, menus and bars read these roles; without them they fall
    // back to the baseline lavender palette, which clashes with the teal theme.
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8F4EF),
    surfaceContainer = Color(0xFFF2EEE9),
    surfaceContainerHigh = Color(0xFFECE8E3),
    surfaceContainerHighest = Color(0xFFE6E2DD),
)

private enum class AppSection(val label: String) {
    WALKING("持續步行"),
    BACKFILL("空檔補步"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The theme is always light, so keep dark system-bar icons even in system dark mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            FitStepApp(activity = this)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FitStepApp(activity: ComponentActivity, vm: FitStepViewModel = viewModel()) {
    var selectedSection by rememberSaveable { mutableStateOf(AppSection.WALKING) }
    var showAdvancedDirect by rememberSaveable { mutableStateOf(false) }

    val healthPermissionLauncher = rememberLauncherForActivityResult(vm.healthPermissionContract()) { granted ->
        vm.onPermissionResult(granted)
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }

    MaterialTheme(colorScheme = FitStepColorScheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Pets,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("步數控制器")
                            }
                        },
                    )
                },
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        AppSection.entries.forEach { section ->
                            NavigationBarItem(
                                selected = selectedSection == section,
                                onClick = { selectedSection = section },
                                icon = {
                                    Icon(
                                        imageVector = if (section == AppSection.WALKING) {
                                            Icons.AutoMirrored.Filled.DirectionsWalk
                                        } else {
                                            Icons.Default.Sync
                                        },
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(section.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                            )
                        }
                    }
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding()
                        .fillMaxSize(),
                ) {
                    HealthStatusBanner(
                        hasHealthPermission = vm.hasHealthPermission,
                        status = vm.status,
                        onHealthConnect = {
                            if (vm.isHealthConnectAvailable()) {
                                healthPermissionLauncher.launch(vm.healthPermissions)
                            } else {
                                activity.startActivity(vm.healthConnectInstallIntent())
                            }
                        },
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (selectedSection) {
                            AppSection.WALKING -> ModeWalkingCard(
                                speed = vm.speed,
                                onSpeedChange = vm::onSpeedChange,
                                onSpeedChangeFinished = vm::onSpeedChangeFinished,
                                target = vm.walkTarget,
                                onTargetChange = vm::onWalkTargetChange,
                                stride = vm.stride,
                                onStrideChange = { vm.stride = it },
                                plan = vm.walkingPlan,
                                enabled = vm.hasHealthPermission,
                                walkingUiState = vm.walkingUiState,
                                onStart = {
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    vm.startWalking()
                                },
                                onPause = vm::pauseWalking,
                                onResume = vm::resumeWalking,
                                onStop = vm::stopWalking,
                            )

                            AppSection.BACKFILL -> {
                                ModeBackfillCard(
                                    enabled = vm.hasHealthPermission,
                                    steps = vm.backfillSteps,
                                    onStepsChange = vm::onBackfillStepsChange,
                                    limitToLast12Hours = vm.limitToLast12Hours,
                                    onLimitToLast12HoursChange = vm::onLimitToLast12HoursChange,
                                    availability = vm.availability,
                                    status = vm.availabilityStatus,
                                    scanning = vm.availabilityScanning,
                                    onRefresh = vm::scanAvailability,
                                    onWrite = vm::backfill,
                                )
                                OutlinedButton(
                                    onClick = { showAdvancedDirect = !showAdvancedDirect },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = if (showAdvancedDirect) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(if (showAdvancedDirect) "收合進階寫入" else "進階：直接寫入步數")
                                }
                                if (showAdvancedDirect) {
                                    ModeDirectCard(
                                        steps = vm.directSteps,
                                        onStepsChange = vm::onDirectStepsChange,
                                        enabled = vm.hasHealthPermission && !vm.directWriting,
                                        directStatus = vm.directStatus,
                                        onWrite = vm::directWrite,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Shared container for the two mode cards so they read as one design. */
@Composable
private fun modeCardColors(): CardColors =
    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)

private val ModeCardShape = RoundedCornerShape(22.dp)

@Composable
private fun HealthStatusBanner(
    hasHealthPermission: Boolean,
    status: String,
    onHealthConnect: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        color = if (hasHealthPermission) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        },
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (hasHealthPermission) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (hasHealthPermission) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondary
                },
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (hasHealthPermission) "Health Connect 已連線" else "需要 Health Connect 權限",
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
            if (!hasHealthPermission) {
                OutlinedButton(onClick = onHealthConnect) {
                    Text("設定")
                }
            }
        }
    }
}

@Composable
private fun ModeWalkingCard(
    speed: Double,
    onSpeedChange: (Double) -> Unit,
    onSpeedChangeFinished: (Double) -> Unit,
    target: String,
    onTargetChange: (String) -> Unit,
    stride: String,
    onStrideChange: (String) -> Unit,
    plan: Result<WalkingPlan>,
    enabled: Boolean,
    walkingUiState: WalkingUiState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    var sliderValue by remember { mutableFloatStateOf(speed.toFloat()) }
    var isSliderDragging by remember { mutableStateOf(false) }

    LaunchedEffect(speed, isSliderDragging) {
        if (!isSliderDragging) sliderValue = speed.toFloat()
    }

    val preview = plan.getOrNull()
    // Inputs are locked while a session runs, so only explain an invalid plan before start.
    val planError = plan.exceptionOrNull()?.message?.takeIf { !walkingUiState.isActive }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = modeCardColors(),
        shape = ModeCardShape,
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("持續步行", style = MaterialTheme.typography.headlineSmall)
                    Text("依指定速度逐步寫入步數", style = MaterialTheme.typography.bodyMedium)
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text("目前速率", style = MaterialTheme.typography.labelSmall)
                        Text(
                            "${"%.1f".format(speed)} km/h",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            if (preview != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WalkingStat(
                        label = "目標步數",
                        value = "${preview.targetSteps}",
                        modifier = Modifier.weight(1f),
                    )
                    WalkingStat(
                        label = "預估時間",
                        value = formatDuration(preview.duration.toMillis()),
                        modifier = Modifier.weight(1f),
                    )
                    WalkingStat(
                        label = "距離",
                        value = "${preview.distanceMeters.toLong()} m",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Text("調整步速", style = MaterialTheme.typography.titleMedium)
            val speedControlsEnabled = enabled && !walkingUiState.isPaused
            val sliderRange = 3f..12f
            SpeedSlider(
                value = sliderValue,
                valueRange = sliderRange,
                enabled = speedControlsEnabled,
                onValueChange = {
                    isSliderDragging = true
                    sliderValue = it
                    onSpeedChange(it.toDouble())
                },
                onValueChangeFinished = {
                    isSliderDragging = false
                    onSpeedChangeFinished(sliderValue.toDouble())
                },
            )
            Text("快速選擇（km/h）", style = MaterialTheme.typography.labelLarge)
            QUICK_SPEEDS_KMH.chunked(4).forEach { rowSpeeds ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowSpeeds.forEach { quickSpeed ->
                        val isSelected = kotlin.math.abs(speed - quickSpeed) < 0.05
                        val onQuickSpeed = {
                            onSpeedChange(quickSpeed.toDouble())
                            onSpeedChangeFinished(quickSpeed.toDouble())
                        }
                        if (isSelected) {
                            Button(
                                onClick = onQuickSpeed,
                                enabled = speedControlsEnabled,
                                modifier = Modifier.weight(1f),
                            ) { Text("$quickSpeed") }
                        } else {
                            OutlinedButton(
                                onClick = onQuickSpeed,
                                enabled = speedControlsEnabled,
                                modifier = Modifier.weight(1f),
                            ) { Text("$quickSpeed") }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = target,
                    onValueChange = onTargetChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("目標步數") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !walkingUiState.isActive,
                    isError = planError != null && (target.toLongOrNull() ?: 0L) <= 0L,
                    singleLine = true,
                )
                OutlinedTextField(
                    value = stride,
                    onValueChange = onStrideChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("步幅（公尺）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    enabled = !walkingUiState.isActive,
                    isError = planError?.startsWith("步幅") == true,
                    singleLine = true,
                )
            }
            if (planError != null) {
                Text(planError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            if (preview != null) {
                Text(
                    "預計完成：${formatShortTime(System.currentTimeMillis() + preview.duration.toMillis())}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                preview.warnings.forEach { warning ->
                    Text(
                        localizedPlanWarning(warning),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (walkingUiState.isActive || walkingUiState.state != "Idle") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(
                            progress = { (walkingUiState.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "${localizedWalkingState(walkingUiState.state)}：${walkingUiState.writtenSteps}/${walkingUiState.targetSteps} 步（${walkingUiState.percent}%）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (walkingUiState.currentSpeedKmh > 0.0) {
                            Text(
                                "目前 ${"%.1f".format(walkingUiState.currentSpeedKmh)} km/h · 剩餘 ${formatEta(walkingUiState.remainingMillis)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            val endAt = walkingUiState.estimatedEndAtMillis
                            if (endAt > 0L && !walkingUiState.isPaused) {
                                Text(
                                    "預計結束：${formatShortTime(endAt)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onStart,
                    enabled = enabled && !walkingUiState.isActive && preview != null && planError == null,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null)
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("開始")
                }
                if (walkingUiState.isActive && !walkingUiState.isPaused) {
                    OutlinedButton(onClick = onPause, modifier = Modifier.weight(1f)) { Text("暫停") }
                }
                if (walkingUiState.isActive && walkingUiState.isPaused) {
                    OutlinedButton(onClick = onResume, modifier = Modifier.weight(1f)) { Text("繼續") }
                }
                OutlinedButton(
                    onClick = onStop,
                    enabled = walkingUiState.isActive,
                    modifier = Modifier.weight(1f),
                ) { Text("停止") }
            }
        }
    }
}

@Composable
private fun SpeedSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val density = LocalDensity.current
    val activeColor = if (enabled) MaterialTheme.colorScheme.primary else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
    val inactiveColor = if (enabled) MaterialTheme.colorScheme.primaryContainer else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }

    fun valueAtPosition(x: Float, width: Int): Float {
        val horizontalPadding = with(density) { 12.dp.toPx() }
        val trackWidth = (width / 1f - horizontalPadding * 2f).coerceAtLeast(1f)
        val fraction = ((x - horizontalPadding) / trackWidth).coerceIn(0f, 1f)
        return valueRange.start + fraction * (valueRange.endInclusive - valueRange.start)
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = "調整步速"
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, 0)
                setProgress { target ->
                    if (!enabled) return@setProgress false
                    val next = target.coerceIn(valueRange.start, valueRange.endInclusive)
                    latestOnValueChange(next)
                    latestOnValueChangeFinished()
                    true
                }
            }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val tappedValue = valueAtPosition(down.position.x, size.width)
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                        latestOnValueChange(valueAtPosition(change.position.x, size.width))
                    }
                    if (drag != null) {
                        horizontalDrag(drag.id) { change ->
                            change.consume()
                            latestOnValueChange(valueAtPosition(change.position.x, size.width))
                        }
                    } else {
                        // A release before horizontal touch-slop is a track tap.
                        latestOnValueChange(tappedValue)
                    }
                    latestOnValueChangeFinished()
                }
            },
    ) {
        val horizontalPadding = 12.dp.toPx()
        val trackStart = horizontalPadding
        val trackEnd = size.width - horizontalPadding
        val centerY = size.height / 2f
        val trackHeight = 4.dp.toPx()
        val thumbRadius = 10.dp.toPx()
        val fraction = ((value - valueRange.start) /
            (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
        val thumbX = trackStart + (trackEnd - trackStart) * fraction
        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(trackStart, centerY - trackHeight / 2f),
            size = Size(trackEnd - trackStart, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawRoundRect(
            color = activeColor,
            topLeft = Offset(trackStart, centerY - trackHeight / 2f),
            size = Size(thumbX - trackStart, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawCircle(color = activeColor, radius = thumbRadius, center = Offset(thumbX, centerY))
    }
}

@Composable
private fun WalkingStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private fun localizedPlanWarning(warning: String): String = when {
    warning.startsWith("Speed is above") -> {
        val limit = warning.substringAfter("above ").substringBefore(" km/h")
        "速度高於 $limit km/h；部分應用程式可能將其視為非步行資料。"
    }
    warning.startsWith("Step density is above") -> {
        val limit = warning.substringAfter("above ").substringBefore(" steps/sec")
        "步數密度高於 $limit 步／秒；資料可能被拒絕或忽略。"
    }
    else -> warning
}

private fun formatEta(millis: Long): String {
    val totalSeconds = (millis / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%dh %02dm".format(hours, minutes)
    } else {
        "%dm %02ds".format(minutes, seconds)
    }
}

@Composable
private fun ModeBackfillCard(
    enabled: Boolean,
    steps: String,
    onStepsChange: (String) -> Unit,
    limitToLast12Hours: Boolean,
    onLimitToLast12HoursChange: (Boolean) -> Unit,
    availability: StepAvailability?,
    status: String,
    scanning: Boolean,
    onRefresh: () -> Unit,
    onWrite: () -> Unit,
) {
    val requested = steps.toLongOrNull() ?: 0L
    val canWrite = availability?.let { window ->
        enabled && !scanning && requested in 1..window.maxSteps
    } ?: false

    Card(modifier = Modifier.fillMaxWidth(), colors = modeCardColors(), shape = ModeCardShape) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("空檔補步", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (limitToLast12Hours) {
                        "只填入今天 00:00 後、最多最近 12 小時內沒有步行紀錄的時間段"
                    } else {
                        "只填入今天 00:00 後沒有步行紀錄的時間段"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // The whole row toggles, not just the 20dp box: larger target, one a11y node.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = limitToLast12Hours,
                        enabled = enabled && !scanning,
                        role = Role.Checkbox,
                        onValueChange = onLimitToLast12HoursChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = limitToLast12Hours, onCheckedChange = null, enabled = enabled && !scanning)
                Spacer(modifier = Modifier.width(8.dp))
                Text("只從今天 00:00 後，最多往前 12 小時補送步數")
            }
            if (availability == null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("尚未取得可用空檔", style = MaterialTheme.typography.titleMedium)
                        Text(status, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = onRefresh, enabled = enabled && !scanning) {
                            Icon(Icons.Default.Sync, contentDescription = null)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                if (scanning) {
                                    "掃描中…"
                                } else if (limitToLast12Hours) {
                                    "掃描今天內最近 12 小時空檔"
                                } else {
                                    "掃描今日空檔"
                                },
                            )
                        }
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("目前最多可補步數", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "${availability.maxSteps} 步",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text("以最快 10 km/h 計算，僅供上限參考", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WalkingStat(
                        label = "可用時間",
                        value = formatDuration(availability.totalAvailableDuration.toMillis()),
                        modifier = Modifier.weight(1f),
                    )
                    WalkingStat(
                        label = "空檔數量",
                        value = "${availability.availableWindows.size} 段",
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "範圍：今天 ${formatLocalTime(availability.rangeStart, HOUR_MINUTE)} – ${formatLocalTime(availability.rangeEnd, HOUR_MINUTE)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "最近掃描：${formatLocalTime(availability.scannedAt, HOUR_MINUTE_SECOND)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(status, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = steps,
                        onValueChange = onStepsChange,
                        modifier = Modifier.weight(1f),
                        label = { Text("要補入的步數") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        enabled = enabled && !scanning,
                        isError = requested !in 1..availability.maxSteps,
                        singleLine = true,
                        supportingText = {
                            Text("上限 ${availability.maxSteps} 步")
                        },
                    )
                    OutlinedButton(onClick = onRefresh, enabled = enabled && !scanning) {
                        Text(if (scanning) "掃描中…" else "重新掃描")
                    }
                }
                Button(
                    onClick = onWrite,
                    enabled = canWrite,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null)
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("依時間順序填入空檔")
                }
            }
        }
    }
}

private fun formatDuration(millis: Long): String {
    val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) "%dh %02dm".format(hours, minutes) else "%dm".format(minutes)
}

private val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val HOUR_MINUTE_SECOND: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private fun formatLocalTime(instant: Instant, formatter: DateTimeFormatter): String =
    instant.atZone(ZoneId.systemDefault()).format(formatter)

private fun formatShortTime(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))

@Composable
private fun ModeDirectCard(
    steps: String,
    onStepsChange: (String) -> Unit,
    enabled: Boolean,
    directStatus: String,
    onWrite: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("直接寫入步數", style = MaterialTheme.typography.titleMedium)
            Text(
                "僅供測試用：建立一筆短時間 Health Connect 步數紀錄。",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = steps,
                onValueChange = onStepsChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("步數") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = enabled,
                singleLine = true,
            )
            Button(onClick = onWrite, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.CheckCircle, contentDescription = null)
                Spacer(modifier = Modifier.width(3.dp))
                Text("立即寫入")
            }
            Text(directStatus, style = MaterialTheme.typography.bodySmall)
            Text(
                "Google Fit 是否顯示，取決於裝置上 Google Fit 與 Health Connect 的同步設定。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
