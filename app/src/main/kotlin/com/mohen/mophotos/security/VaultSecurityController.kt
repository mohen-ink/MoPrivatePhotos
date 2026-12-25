package com.mohen.mophotos.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class VaultSecurityController {

    companion object {
        private const val RELOCK_TIMEOUT_MS = 60_000L
        private const val SYSTEM_PICKER_MAX_EXEMPT_MS = 10 * 60_000L
    }

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private val _isInBackgroundShield = MutableStateFlow(false)
    val isInBackgroundShield: StateFlow<Boolean> = _isInBackgroundShield.asStateFlow()

    private var lockEnabled: Boolean = false
    private var initializedInitialLock = false
    private var backgroundedAtMs: Long? = null
    private var exemptExternalSystemDialog = false
    private var promptShowing = false
    private var screenOffReceiver: BroadcastReceiver? = null

    fun canUseSystemCredential(context: Context): Boolean {
        val manager = BiometricManager.from(context)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }
        return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun syncSettings(
        activity: FragmentActivity,
        biometricLockEnabled: Boolean,
        preventScreenshot: Boolean
    ) {
        val previousEnabled = lockEnabled
        lockEnabled = biometricLockEnabled

        if (!initializedInitialLock) {
            initializedInitialLock = true
            if (biometricLockEnabled && canUseSystemCredential(activity)) {
                _isLocked.value = true
                _isInBackgroundShield.value = true
            }
        } else if (!biometricLockEnabled && previousEnabled) {
            _isLocked.value = false
            _isInBackgroundShield.value = false
        }

        // 动态应用防截屏/录屏与多任务卡片保护
        if (preventScreenshot) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(!(biometricLockEnabled || preventScreenshot))
        }

        _isInitialized.value = true
    }

    /**
     * 当主动调用系统文件选择器或删除原文件确认弹窗前调用，避免选完文件返回时误触发重锁。
     */
    fun markLaunchingSystemPicker() {
        exemptExternalSystemDialog = true
    }

    fun attachScreenOffObserver(activity: FragmentActivity) {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF && lockEnabled) {
                    exemptExternalSystemDialog = false
                    _isLocked.value = true
                    _isInBackgroundShield.value = true
                }
            }
        }
        screenOffReceiver = receiver
        ContextCompat.registerReceiver(
            activity,
            receiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun detachScreenOffObserver(activity: FragmentActivity) {
        screenOffReceiver?.let {
            runCatching { activity.unregisterReceiver(it) }
        }
        screenOffReceiver = null
    }

    fun onActivityStopped() {
        if (!lockEnabled) return
        backgroundedAtMs = SystemClock.elapsedRealtime()
        if (!exemptExternalSystemDialog) {
            _isInBackgroundShield.value = true
        }
    }

    fun onActivityStarted(activity: FragmentActivity) {
        if (!lockEnabled) {
            _isInBackgroundShield.value = false
            backgroundedAtMs = null
            exemptExternalSystemDialog = false
            return
        }

        val stoppedAt = backgroundedAtMs
        backgroundedAtMs = null

        if (stoppedAt != null) {
            val elapsed = SystemClock.elapsedRealtime() - stoppedAt
            if (exemptExternalSystemDialog && elapsed < SYSTEM_PICKER_MAX_EXEMPT_MS) {
                exemptExternalSystemDialog = false
                if (!_isLocked.value) {
                    _isInBackgroundShield.value = false
                }
                return
            }
            exemptExternalSystemDialog = false
            if (elapsed >= RELOCK_TIMEOUT_MS) {
                _isLocked.value = true
            }
        }

        if (_isLocked.value) {
            _isInBackgroundShield.value = true
            requestUnlock(activity)
        } else {
            _isInBackgroundShield.value = false
        }
    }

    fun requestUnlock(
        activity: FragmentActivity,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        if (promptShowing) return
        if (!canUseSystemCredential(activity)) {
            _isLocked.value = false
            _isInBackgroundShield.value = false
            onResult?.invoke(true)
            return
        }

        promptShowing = true
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    promptShowing = false
                    _isLocked.value = false
                    _isInBackgroundShield.value = false
                    onResult?.invoke(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    promptShowing = false
                    onResult?.invoke(false)
                }

                override fun onAuthenticationFailed() {
                    // 单次指纹未匹配时系统弹窗继续保持等待重试
                }
            }
        )

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("解锁拾光影集")
            .setSubtitle("请验证身份以继续查看")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BIOMETRIC_STRONG or BIOMETRIC_WEAK or DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }

        runCatching {
            prompt.authenticate(builder.build())
        }.onFailure {
            promptShowing = false
            onResult?.invoke(false)
        }
    }
}
