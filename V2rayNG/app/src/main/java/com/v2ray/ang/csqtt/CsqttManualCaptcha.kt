package com.v2ray.ang.csqtt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference

/**
 * Manual captcha fallback (ported from csqtt ManlCaptchaWebViewManager): shows a high-priority
 * full-screen notification that opens [CsqttCaptchaActivity] so the user can solve a slider
 * captcha the auto solver cannot. The result token is delivered back to the csqtt client via
 * CAPTCHA_RESULT on stdin by CsqttProcess.
 */
object CsqttManualCaptcha {
    private const val CAPTCHA_TIMEOUT_MS = 60_000L
    private const val NOTIFICATION_ID = 9001
    private const val CHANNEL_ID = "csqtt_captcha"

    private val captchaMutex = Mutex()
    private val pendingResult = AtomicReference<CompletableDeferred<Result<String>>?>(null)
    private val activeActivityRef = AtomicReference<WeakReference<CsqttCaptchaActivity>?>(null)

    var activeActivity: CsqttCaptchaActivity?
        get() = activeActivityRef.get()?.get()
        set(value) {
            activeActivityRef.set(value?.let(::WeakReference))
        }

    /** Invoked when the user dismisses the VK captcha; wired by CsqttProcess to stop the tunnel. */
    @Volatile
    var onCancelAndStop: (() -> Unit)? = null

    fun cancelCaptcha() {
        pendingResult.getAndSet(null)?.completeExceptionally(CancellationException("Cancelled by system"))
    }

    private fun showCaptchaNotification(context: Context, redirectUri: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "CSQTT captcha", NotificationManager.IMPORTANCE_HIGH)
        nm.createNotificationChannel(channel)

        val openIntent = Intent(context, CsqttCaptchaActivity::class.java).apply {
            putExtra("redirectUri", redirectUri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        val openPendingIntent = PendingIntent.getActivity(
            context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("CSQTT: captcha required")
            .setContentText("VK requested a security check. Tap to solve.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openPendingIntent)
            .setFullScreenIntent(openPendingIntent, true)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun clearCaptchaNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
    }

    suspend fun solveCaptchaAsync(context: Context, redirectUri: String, sessionToken: String): String {
        if (sessionToken.isBlank()) throw IllegalArgumentException("Empty captcha session token")
        return captchaMutex.withLock {
            val deferred = CompletableDeferred<Result<String>>()
            pendingResult.getAndSet(deferred)?.cancel()

            showCaptchaNotification(context, redirectUri)
            val intent = Intent(context, CsqttCaptchaActivity::class.java).apply {
                putExtra("redirectUri", redirectUri)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            }
            // Best-effort direct launch (works while the app is in the foreground); the
            // full-screen notification intent covers the background case.
            runCatching { context.startActivity(intent) }

            try {
                withTimeout(CAPTCHA_TIMEOUT_MS) {
                    deferred.await().getOrThrow()
                }
            } finally {
                pendingResult.set(null)
                clearCaptchaNotification(context)
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    try {
                        activeActivity?.finish()
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "CsqttManualCaptcha: finish activity failed", e)
                    }
                    activeActivity = null
                }
            }
        }
    }

    fun notifyResult(result: Result<String>) {
        val deferred = pendingResult.getAndSet(null) ?: return
        if (!deferred.isCompleted) deferred.complete(result)
    }
}