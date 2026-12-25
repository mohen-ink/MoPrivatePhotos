package com.mohen.mophotos.security

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

object DisguiseComponentManager {

    private const val DEFAULT_LAUNCHER_ALIAS = "com.mohen.mophotos.LauncherDefaultAlias"
    private const val CALCULATOR_LAUNCHER_ALIAS = "com.mohen.mophotos.LauncherCalculatorAlias"
    private const val SHARE_RECEIVER_ALIAS = "com.mohen.mophotos.ShareReceiverAlias"

    /**
     * 同步桌面图标/名称与系统分享直存入口状态。
     * 先启用新桌面入口再禁用旧入口，确保任意时刻桌面均存在可用入口；若当前状态已匹配则跳过系统调用。
     */
    fun syncLauncherAndShareComponents(context: Context, disguiseAsCalculator: Boolean) {
        val pm = context.packageManager
        val defaultComp = ComponentName(context, DEFAULT_LAUNCHER_ALIAS)
        val calcComp = ComponentName(context, CALCULATOR_LAUNCHER_ALIAS)
        val shareComp = ComponentName(context, SHARE_RECEIVER_ALIAS)

        if (disguiseAsCalculator) {
            setComponentStateIfChanged(
                pm = pm,
                component = calcComp,
                manifestDefaultEnabled = false,
                targetEnabled = true
            )
            setComponentStateIfChanged(
                pm = pm,
                component = defaultComp,
                manifestDefaultEnabled = true,
                targetEnabled = false
            )
            setComponentStateIfChanged(
                pm = pm,
                component = shareComp,
                manifestDefaultEnabled = true,
                targetEnabled = false
            )
        } else {
            setComponentStateIfChanged(
                pm = pm,
                component = defaultComp,
                manifestDefaultEnabled = true,
                targetEnabled = true
            )
            setComponentStateIfChanged(
                pm = pm,
                component = shareComp,
                manifestDefaultEnabled = true,
                targetEnabled = true
            )
            setComponentStateIfChanged(
                pm = pm,
                component = calcComp,
                manifestDefaultEnabled = false,
                targetEnabled = false
            )
        }
    }

    private fun setComponentStateIfChanged(
        pm: PackageManager,
        component: ComponentName,
        manifestDefaultEnabled: Boolean,
        targetEnabled: Boolean
    ) {
        val current = pm.getComponentEnabledSetting(component)
        val currentlyEnabled = when (current) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> manifestDefaultEnabled
        }
        if (currentlyEnabled == targetEnabled) return

        val newState = if (targetEnabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            pm.setComponentEnabledSetting(
                component,
                newState,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}
