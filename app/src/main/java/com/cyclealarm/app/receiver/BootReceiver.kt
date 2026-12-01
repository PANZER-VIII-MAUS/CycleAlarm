package com.cyclealarm.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.cyclealarm.app.core.AlarmResyncHelper
import com.cyclealarm.app.core.BootResyncPolicy
import com.cyclealarm.app.core.ResyncAuditPolicy
import com.cyclealarm.app.core.ResyncCheckpoint
import com.cyclealarm.app.core.GuardServicePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 开机 / 改时间 / 时区变化 / 应用升级后重建闹钟排期并拉起守护服务。 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action

        // NEXT_ALARM_CLOCK_CHANGED 只做对账：整轮重排会再次改变系统闹钟并再次触发该广播，
        // 形成死循环（0.2.3 实测：同一秒内触发数十次）。
        if (BootResyncPolicy.shouldAuditOnly(action)) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (ResyncAuditPolicy.shouldSkipFullResync(
                            ResyncCheckpoint.lastCheckAt(context),
                            System.currentTimeMillis()
                        )
                    ) {
                        Log.d(TAG, "skip audit: resynced too recently")
                    } else {
                        AlarmResyncHelper.auditNextAlarm(context)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "audit next alarm failed", e)
                } finally {
                    pendingResult.finish()
                }
            }
            return
        }

        if (!BootResyncPolicy.shouldResync(action)) return

        // 任何来源的整轮重排都做防抖，避免广播回环
        if (ResyncAuditPolicy.shouldSkipFullResync(
                ResyncCheckpoint.lastCheckAt(context),
                System.currentTimeMillis()
            )
        ) {
            Log.d(TAG, "skip full resync: too soon after last one ($action)")
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // 开机/应用升级才做漏响审计；改时间/时区会让「检查窗口」失真，只重排不审计
                val shouldAudit = action == Intent.ACTION_BOOT_COMPLETED ||
                    action == Intent.ACTION_MY_PACKAGE_REPLACED
                runCatching { AlarmResyncHelper.resyncAll(context, auditMissed = shouldAudit) }
                    .onFailure {
                        Log.e(TAG, "scheduled resync failed for $action", it)
                    }
                // 改时间/时区后审计窗口失真：把检查点锚到当下，
                // 否则时钟前跳（哪怕不到 24 小时）会在下次审计里造出幻影漏响（第三轮 M4）
                if (action == Intent.ACTION_TIME_CHANGED ||
                    action == Intent.ACTION_TIMEZONE_CHANGED
                ) {
                    com.cyclealarm.app.core.ResyncCheckpoint.markChecked(
                        context, System.currentTimeMillis()
                    )
                }
                // 用户关掉「常驻保活」后重启不该再拉起常驻服务（四轮复审 N5）
                if (GuardServicePolicy.isAvailable && GuardServicePolicy.isEnabled(context)) {
                    if (!com.cyclealarm.app.service.GuardServiceStarter.start(context)) {
                        Log.e(TAG, "guard service start failed for ${intent.action}")
                    }
                } else {
                    Log.d(TAG, "guard service disabled by user, skip start")
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
