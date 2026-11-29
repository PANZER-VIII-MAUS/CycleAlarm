package com.cyclealarm.app.ui.ring

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.enableEdgeToEdge
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.cyclealarm.app.R
import com.cyclealarm.app.core.AlarmScheduler
import com.cyclealarm.app.core.DisplayPrefs
import com.cyclealarm.app.core.RingLaunchValidator
import com.cyclealarm.app.core.RingPrefs
import com.cyclealarm.app.core.RingPreviewPolicy
import com.cyclealarm.app.service.RingService
import com.cyclealarm.app.ui.theme.CycleAlarmTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 全屏响铃界面：锁屏唤醒显示，支持停止与稍后提醒。
 *
 * 状态约束（0.2.2）：
 * - 返回键等同「停止」，不允许退出后铃声继续响；
 * - 屏幕常亮，避免用户看不清按钮；
 * - 支持 onNewIntent：连续两个闹钟时刷新为当前这条，而不是沿用第一条的数据；
 * - 服务停止（超时 / 通知停止 / 试听结束）时自动退出；
 * - 试听（preview）模式不显示「稍后」、不写任何数据库。
 */
class RingActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.cyclealarm.app.core.AppLanguage.wrap(newBase))
    }


    private data class RingUiState(
        val alarmId: Int,
        val kind: String,
        val dayIndex: Int,
        val hour: Int,
        val minute: Int,
        val label: String,
        val originalHour: Int?,
        val originalMinute: Int?,
        val preview: Boolean
    )

    private var ringState by mutableStateOf<RingUiState?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // targetSdk 36 强制边到边：显式声明，保证安全区计算与系统一致
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // 返回键 = 停止（含二次确认的替代：直接停止并关闭服务，符合闹钟的使用直觉）
        onBackPressedDispatcher.addCallback(this) { finishRing() }

        followServiceState()
        applyIntent(intent)
        if (ringState == null) return

        // 竞态兜底：服务可能在 Activity 订阅前就已停止（例如响铃被通知栏迅速停止）。
        // 给服务 1.2 秒把 isRinging 置 true 的机会，否则直接退出，避免卡在响铃页。
        lifecycleScope.launch {
            delay(1_200)
            if (!RingService.isRinging.value) finish()
        }

        setContent {
            CycleAlarmTheme {
                RingContent()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 通知入口可能不带预览标记：沿用当前 Activity 的预览状态，避免试听被升级成真实响铃
        if (!intent.hasExtra(AlarmScheduler.EXTRA_PREVIEW) &&
            this.intent?.getBooleanExtra(AlarmScheduler.EXTRA_PREVIEW, false) == true
        ) {
            intent.putExtra(AlarmScheduler.EXTRA_PREVIEW, true)
        }
        setIntent(intent)
        applyIntent(intent)
    }

    /**
     * 服务停止后界面跟随退出（同进程 StateFlow，无跨进程开销）。
     *
     * 0.6.16：不再用 `repeatOnLifecycle(RESUMED)` 包裹——页面被 Home/锁屏压到后台时
     * 收集会被暂停，服务在后台停止后再回来就停在「已停止的黑屏页」。这里改为
     * lifecycleScope 常驻收集：服务一停就 finish（后台 finish 是安全的，用户回到 App
     * 会落在主界面）。
     */
    private fun followServiceState() {
        lifecycleScope.launch {
            var seenRinging = RingService.isRinging.value
            if (!seenRinging) {
                // 竞态兜底：服务可能还没把 isRinging 置 true，给它 400ms
                kotlinx.coroutines.delay(400)
                seenRinging = RingService.isRinging.value
                if (!seenRinging) {
                    android.util.Log.d("RingActivity", "finish on create/resume: service already stopped")
                    finish()
                    return@launch
                }
            }
            RingService.isRinging.collect { ringing ->
                if (ringing) {
                    seenRinging = true
                } else if (seenRinging) {
                    android.util.Log.d("RingActivity", "finish: service stopped (page backgrounded or visible)")
                    finish()
                }
            }
        }
    }

    /** 解析并校验 Intent；参数不完整时直接结束，绝不回落到写死的 08:00 假页面。 */
    private fun applyIntent(rawIntent: Intent?) {
        // 拿不到 Intent（或被外部拉起）时直接结束，绝不回落到写死的默认时间
        val source = rawIntent ?: run {
            finish()
            return
        }
        val alarmId = source.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, 0)
        val kind = if (source?.hasExtra(AlarmScheduler.EXTRA_ALARM_KIND) == true) {
            source.getStringExtra(AlarmScheduler.EXTRA_ALARM_KIND)
        } else {
            null
        }
        val dayIndex = if (source?.hasExtra(AlarmScheduler.EXTRA_DAY_INDEX) == true) {
            source.getIntExtra(AlarmScheduler.EXTRA_DAY_INDEX, 0)
        } else {
            null
        }
        val hour = if (source?.hasExtra(AlarmScheduler.EXTRA_HOUR) == true) {
            source.getIntExtra(AlarmScheduler.EXTRA_HOUR, 0)
        } else {
            null
        }
        val minute = if (source?.hasExtra(AlarmScheduler.EXTRA_MINUTE) == true) {
            source.getIntExtra(AlarmScheduler.EXTRA_MINUTE, 0)
        } else {
            null
        }
        val previewMode = source.getBooleanExtra(AlarmScheduler.EXTRA_PREVIEW, false)
        // 试听发生在「保存前」，此时还没有真实 id：预览模式不要求 alarmId>0，
        // 但仍要求时间字段合法（0.6.12 审查 §6）
        if (previewMode) {
            if (kind.isNullOrBlank() || hour !in 0..23 || minute !in 0..59) {
                finish(); return
            }
        } else if (!RingLaunchValidator.isValid(alarmId, kind, dayIndex, hour, minute)) {
            finish()
            return
        }

        val checkedKind = requireNotNull(kind)
        val checkedDayIndex = requireNotNull(dayIndex)
        val checkedHour = requireNotNull(hour)
        val checkedMinute = requireNotNull(minute)
        val label = source.getStringExtra(AlarmScheduler.EXTRA_LABEL) ?: ""
        val preview = source.getBooleanExtra(AlarmScheduler.EXTRA_PREVIEW, false)
        val originalHour = if (source.hasExtra(AlarmScheduler.EXTRA_ORIGINAL_HOUR)) {
            source.getIntExtra(AlarmScheduler.EXTRA_ORIGINAL_HOUR, checkedHour)
        } else {
            null
        }
        val originalMinute = if (source.hasExtra(AlarmScheduler.EXTRA_ORIGINAL_MINUTE)) {
            source.getIntExtra(AlarmScheduler.EXTRA_ORIGINAL_MINUTE, checkedMinute)
        } else {
            null
        }

        ringState = RingUiState(
            alarmId = alarmId,
            kind = checkedKind,
            dayIndex = checkedDayIndex,
            hour = checkedHour,
            minute = checkedMinute,
            label = label,
            originalHour = originalHour,
            originalMinute = originalMinute,
            preview = preview
        )
    }

    /** 防重复点击「稍后」：双击时只允许第一次进入。 */
    private val snoozeInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    @Composable
    private fun RingContent() {
        val state = ringState ?: return
        val snoozeMinutes = RingPrefs.snoozeMinutes(this)
        RingScreen(
            kind = state.kind,
            dayIndex = state.dayIndex,
            hour = state.hour,
            minute = state.minute,
            label = state.label,
            originalHour = state.originalHour,
            originalMinute = state.originalMinute,
            snoozeMinutes = snoozeMinutes,
            showSnooze = RingPreviewPolicy.allowSnooze(state.preview),
            onStop = {
                if (RingPreviewPolicy.allowDatabaseWrites(state.preview)) {
                    AlarmScheduler.clearSnoozeForAlarm(this, state.kind, state.alarmId)
                }
                finishRing()
            },
            onSnooze = {
                if (RingPreviewPolicy.allowSnooze(state.preview) &&
                    snoozeInFlight.compareAndSet(false, true)
                ) {
                    lifecycleScope.launch {
                        val scheduled = AlarmScheduler.snoozeAt(
                            context = this@RingActivity,
                            kind = state.kind,
                            alarmId = state.alarmId,
                            dayIndex = state.dayIndex,
                            hour = state.hour,
                            minute = state.minute,
                            label = state.label,
                            minutes = snoozeMinutes,
                            originalHour = state.originalHour ?: state.hour,
                            originalMinute = state.originalMinute ?: state.minute
                        )
                        if (scheduled) {
                            // 多条闹钟同时响时，「稍后」必须把其它会话也安排上，
                            // 否则它们会被 onDestroy 统一确认却没得到任何处理（第九轮 H1）
                            runCatching {
                                RingService.drainOtherSessions(state.kind, state.alarmId).forEach { other ->
                                    AlarmScheduler.snoozeAt(
                                        context = this@RingActivity,
                                        kind = other.kind,
                                        alarmId = other.alarmId,
                                        dayIndex = other.dayIndex,
                                        hour = other.hour,
                                        minute = other.minute,
                                        label = other.label,
                                        minutes = snoozeMinutes,
                                        originalHour = other.originalHour ?: other.hour,
                                        originalMinute = other.originalMinute ?: other.minute
                                    )
                                }
                            }.onFailure { android.util.Log.e("RingActivity", "snooze others failed", it) }
                            finishRing()
                        } else {
                            snoozeInFlight.set(false)
                        }
                    }
                }
            }
        )
    }

    override fun onResume() {
        super.onResume()
        // 服务侧靠这个标记判断界面是否真的显示出来（BAL 被拦时 startActivity 不抛异常）
        com.cyclealarm.app.core.RingUiPresence.onActivityResumed()
    }

    override fun onPause() {
        com.cyclealarm.app.core.RingUiPresence.onActivityPaused()
        super.onPause()
    }

    private fun finishRing() {
        stopService(Intent(this, RingService::class.java))
        finish()
    }
}

@Composable
private fun RingScreen(
    kind: String,
    dayIndex: Int,
    hour: Int,
    minute: Int,
    label: String,
    originalHour: Int?,
    originalMinute: Int?,
    snoozeMinutes: Int,
    showSnooze: Boolean,
    onStop: () -> Unit,
    onSnooze: () -> Unit
) {
    val context = LocalContext.current
    val detail = if (originalHour != null && originalMinute != null) {
        val source = if (kind == AlarmScheduler.KIND_DATE) {
            label.ifBlank { stringResource(R.string.ring_kind_date) }
        } else {
            stringResource(R.string.ring_day_format, dayIndex + 1)
        }
        stringResource(
            R.string.ring_original_time,
            DisplayPrefs.formatTime(context, originalHour, originalMinute),
            source
        )
    } else {
        label.ifBlank { stringResource(R.string.ring_day_format, dayIndex + 1) }
    }
    // targetSdk 36 强制边到边：不加安全区的话底部「停止/稍后」会被导航栏挡住
    val largeFont = LocalDensity.current.fontScale > 1.25f
    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
        // Box + contentAlignment 才能真的垂直居中：Column 里同时用 verticalScroll 会让
        // Arrangement.Center 失效（内容贴顶）——六轮复审 §5
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 大字号时减小左右留白，给「07:30」更多横向空间
                .padding(horizontal = if (largeFont) 16.dp else 32.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.ring_title), color = Color.White, style = MaterialTheme.typography.titleLarge)
            Text(
                DisplayPrefs.formatTime(context, hour, minute),
                color = Color.White,
                // 六轮复审 §3.1：不要再手动降级——降级会让「130% 字号」比 100% 还小。
                // 统一用 displayMedium，字号随 fontScale 单调放大；大字号时靠减 padding + 滚动兜底。
                style = MaterialTheme.typography.displayMedium
            )
            Text(
                detail,
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.titleMedium
            )
            val activeCount by RingService.activeCount.collectAsStateWithLifecycle()
            if (activeCount > 1) {
                Text(
                    stringResource(R.string.ring_multi_sessions, activeCount),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(Modifier.height(48.dp))
            // 大字号下按钮横排会溢出屏幕：改成竖排 + 撑满宽度
            if (largeFont) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (showSnooze) {
                        Button(
                            onClick = onSnooze,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(28.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2A2F36),
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp)
                        ) {
                            Text(stringResource(R.string.ring_snooze_minutes, snoozeMinutes))
                        }
                    }
                    Button(
                        onClick = onStop,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(28.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFC84239),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp)
                    ) {
                        Text(stringResource(R.string.ring_stop))
                    }
                }
            } else {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (showSnooze) {
                    Button(
                        onClick = onSnooze,
                        shape = RoundedCornerShape(28.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2F36),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)
                    ) {
                        Text(stringResource(R.string.ring_snooze_minutes, snoozeMinutes))
                    }
                }
                Button(
                    onClick = onStop,
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFC84239),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)
                ) {
                    Text(stringResource(R.string.ring_stop))
                }
            }
            }
        }
        }
    }
}
