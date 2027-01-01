package io.github.zcteo.totpvault

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.SystemClock

/**
 * 身份验证：优先系统 BiometricPrompt（一次弹窗覆盖生物识别 + 锁屏密码），
 * 不支持时回退到 KeyguardManager 的锁屏凭证确认页。
 *
 * “打开应用时验证身份”的判定：
 * - 本次进程内尚未验证 -> 需要验证；
 * - 退到后台超过 GRACE_MS 再回来 -> 之前验证失效，需要重新验证；
 * - 一直在 App 内或离开不超过 GRACE_MS -> 不再验证。
 */
object AuthGate {
    const val GRACE_MS = 60_000L
    const val REQ_KEYGUARD = 9_201

    private const val AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    private var verifiedAt = 0L
    private var backgroundAt = 0L
    private var keyguardSuccess: (() -> Unit)? = null
    private var keyguardCancel: (() -> Unit)? = null

    fun isDeviceSecure(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun markVerified() {
        verifiedAt = SystemClock.elapsedRealtime()
    }

    /** 本次进程内是否已验证（退后台超过宽限后会被清除）。 */
    fun isVerified(): Boolean = verifiedAt != 0L

    /** 当前是否需要先验证身份才能查看主页（仅在“打开应用时验证身份”开启时由调用方判断）。 */
    fun requiresAuth(): Boolean {
        if (verifiedAt == 0L) return true
        val bg = backgroundAt
        if (bg != 0L && SystemClock.elapsedRealtime() - bg >= GRACE_MS) {
            // 若验证发生在进入后台之后（例如刚在系统验证弹窗中通过），仍视为已验证
            return verifiedAt < bg
        }
        return false
    }

    fun onAppBackground() {
        if (backgroundAt == 0L) backgroundAt = SystemClock.elapsedRealtime()
    }

    fun onAppForeground() {
        val bg = backgroundAt
        backgroundAt = 0L
        if (bg != 0L && verifiedAt < bg && SystemClock.elapsedRealtime() - bg >= GRACE_MS) {
            verifiedAt = 0L
        }
    }

    /** 导出专用：设备已设置安全锁屏时必须验证；未设置安全锁屏时直接放行。 */
    fun authenticateForExport(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onCancel: (String) -> Unit
    ) {
        if (!isDeviceSecure(activity)) {
            onSuccess()
            return
        }
        authenticate(activity, title, subtitle, onSuccess, onCancel)
    }

    /** 导出页会话是否有效：未设置安全锁屏时直接允许；有安全锁屏时需仍处于已验证状态。 */
    fun isExportSessionValid(context: Context): Boolean =
        !isDeviceSecure(context) || isVerified()

    @Suppress("DEPRECATION")
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onCancel: (String) -> Unit
    ) {
        if (!isDeviceSecure(activity)) {
            onCancel(activity.getString(R.string.need_device_lock))
            return
        }
        val canAuthenticate = try {
            activity.getSystemService(BiometricManager::class.java)?.canAuthenticate(AUTHENTICATORS) ?: -1
        } catch (_: Exception) {
            -1
        }
        if (canAuthenticate == BiometricManager.BIOMETRIC_SUCCESS) {
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(AUTHENTICATORS)
                .setConfirmationRequired(false)
                .build()
            prompt.authenticate(
                CancellationSignal(),
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        markVerified()
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        onCancel(
                            errString?.toString()?.takeIf { it.isNotBlank() }
                                ?: activity.getString(R.string.auth_incomplete)
                        )
                    }
                }
            )
            return
        }
        // 回退：系统锁屏凭证确认页（结果通过 Activity.onActivityResult 回传）
        val intent = activity.getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (intent == null) {
            onCancel(activity.getString(R.string.auth_cannot_start))
            return
        }
        keyguardSuccess = onSuccess
        keyguardCancel = { onCancel(activity.getString(R.string.auth_canceled)) }
        activity.startActivityForResult(intent, REQ_KEYGUARD)
    }

    /** 各 Activity 在 onActivityResult 中调用。 */
    fun onActivityResult(requestCode: Int, resultCode: Int) {
        if (requestCode != REQ_KEYGUARD) return
        val success = keyguardSuccess
        val cancel = keyguardCancel
        keyguardSuccess = null
        keyguardCancel = null
        if (resultCode == Activity.RESULT_OK) {
            markVerified()
            success?.invoke()
        } else {
            cancel?.invoke()
        }
    }
}
