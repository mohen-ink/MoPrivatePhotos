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

    private val _isCalculatorLocked = MutableStateFlow(false)
    val isCalculatorLocked: StateFlow<Boolean> = _isCalculatorLocked.asStateFlow()

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private val _isInBackgroundShield = MutableStateFlow(false)
    val isInBackgroundShield: StateFlow<Boolean> = _isInBackgroundShield.asStateFlow()

    private var lockEnabled: Boolean = false
    private var disguiseEnabled: Boolean = false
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
        preventScreenshot: Boolean,
        calculatorDisguiseEnabled: Boolean,
        hasCalculatorPin: Boolean
    ) {
        val previousBiometric = lockEnabled
        val previousDisguise = disguiseEnabled
        val effectiveDisguise = calculatorDisguiseEnabled && hasCalculatorPin

        lockEnabled = biometricLockEnabled
        disguiseEnabled = effectiveDisguise

        if (!initializedInitialLock) {
            initializedInitialLock = true
            if (effectiveDisguise) {
                _isCalculatorLocked.value = true
                _isInBackgroundShield.value = true
            }
            if (biometricLockEnabled && canUseSystemCredential(activity)) {
                _isLocked.value = true
                _isInBackgroundShield.value = true
            }
        } else {
            if (!effectiveDisguise && previousDisguise) {
                _isCalculatorLocked.value = false
                if (!_isLocked.value) {
                    _isInBackgroundShield.value = false
                }
            }
            if (!biometricLockEnabled && previousBiometric) {
                _isLocked.value = false
                if (!_isCalculatorLocked.value) {
                    _isInBackgroundShield.value = false
                }
            }
        }

        DisguiseComponentManager.syncLauncherAndShareComponents(
            context = activity,
            disguiseAsCalculator = effectiveDisguise
        )

        // 动态应用防截屏/录屏与多任务卡片保护
        if (preventScreenshot) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(
                !(biometricLockEnabled || preventScreenshot || effectiveDisguise)
            )
        }

        _isInitialized.value = true
    }

    /**
     * 在计算器伪装层输入正确数字密码并按 = 后调用。
     * 若用户同时开启了指纹/锁屏验证，则接续拉起系统生物识别验证；否则直接进入相册。
     */
    fun unlockCalculatorDecoy(activity: FragmentActivity) {
        _isCalculatorLocked.value = false
        if (_isLocked.value) {
            _isInBackgroundShield.value = true
            requestUnlock(activity)
        } else {
            _isInBackgroundShield.value = false
        }
    }

    /**
     * 当主动调用系统文件选择器、安装器或删除原文件确认弹窗前调用，避免返回时误触发重锁。
     */
    fun markLaunchingSystemPicker() {
        exemptExternalSystemDialog = true
    }

    fun attachScreenOffObserver(activity: FragmentActivity) {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    if (disguiseEnabled) {
                        exemptExternalSystemDialog = false
                        _isCalculatorLocked.value = true
                        _isInBackgroundShield.value = true
                    }
                    if (lockEnabled) {
                        exemptExternalSystemDialog = false
                        _isLocked.value = true
                        _isInBackgroundShield.value = true
                    }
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
        if (!lockEnabled && !disguiseEnabled) return
        backgroundedAtMs = SystemClock.elapsedRealtime()
        if (!exemptExternalSystemDialog) {
            _isInBackgroundShield.value = true
            if (disguiseEnabled) {
                // 开启计算器伪装时，一旦退回桌面立即切回计算器外壳，防止交接手机时暴露相册
                _isCalculatorLocked.value = true
            }
        }
    }

    fun onActivityStarted(activity: FragmentActivity) {
        if (!lockEnabled && !disguiseEnabled) {
            _isCalculatorLocked.value = false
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
                if (!_isCalculatorLocked.value && !_isLocked.value) {
                    _isInBackgroundShield.value = false
                }
                return
            }
            exemptExternalSystemDialog = false
            if (disguiseEnabled) {
                _isCalculatorLocked.value = true
            }
            if (lockEnabled && elapsed >= RELOCK_TIMEOUT_MS) {
                _isLocked.value = true
            }
        }

        // 计算器伪装层激活期间绝不主动弹出“解锁 MoPhotos”生物识别弹窗，避免暴露伪装
        if (_isCalculatorLocked.value) {
            _isInBackgroundShield.value = true
            return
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
            if (!_isCalculatorLocked.value) {
                _isInBackgroundShield.value = false
            }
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
                    if (!_isCalculatorLocked.value) {
                        _isInBackgroundShield.value = false
                    }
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
            .setTitle("解锁 MoPhotos")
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
