package com.v2ray.ang.csqtt

import android.content.Context
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Orchestrates captcha solving for the csqtt client (mirrors csqtt handleCaptchaSolve).
 * The client emits CAPTCHA_SOLVE|<mode>|<redirect_uri>|<session_token>; this returns the
 * success token or throws, and CsqttProcess writes CAPTCHA_RESULT|<token-or-error> to stdin.
 *
 * mode "auto": a single headless auto attempt (the Rust chain already tried its own solvers).
 * mode "manual": the manual WebView directly.
 * other ("selected"): up to two auto attempts, falling back to the manual WebView on timeout
 * or slider detection.
 */
object CsqttCaptchaSolver {

    suspend fun solve(context: Context, mode: String, redirectUri: String, sessionToken: String): String {
        return when (mode.lowercase()) {
            "auto" -> CsqttAutoCaptcha.solveCaptchaAsync(redirectUri, sessionToken)
            "manual" -> CsqttManualCaptcha.solveCaptchaAsync(context, redirectUri, sessionToken)
            else -> solveAutoWithFallback(context, redirectUri, sessionToken)
        }
    }

    private suspend fun solveAutoWithFallback(context: Context, redirectUri: String, sessionToken: String): String {
        for (attempt in 1..2) {
            try {
                return CsqttAutoCaptcha.solveCaptchaAsync(redirectUri, sessionToken)
            } catch (_: TimeoutCancellationException) {
                if (attempt == 2) {
                    return CsqttManualCaptcha.solveCaptchaAsync(context, redirectUri, sessionToken)
                }
            } catch (e: IllegalStateException) {
                if (e.message == CsqttAutoCaptcha.ERROR_SLIDER_DETECTED) {
                    return CsqttManualCaptcha.solveCaptchaAsync(context, redirectUri, sessionToken)
                }
                throw e
            }
        }
        return CsqttManualCaptcha.solveCaptchaAsync(context, redirectUri, sessionToken)
    }
}