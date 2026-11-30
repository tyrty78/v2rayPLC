package com.v2ray.ang.csqtt

import java.net.URI

/**
 * Restricts captcha WebView navigation to the VK/OK domains that serve the not-robot
 * challenge (mirrors csqtt CaptchaUriPolicy). https only, default port, exact domain or
 * subdomain. Pure Kotlin so the policy is JVM-testable.
 */
object CsqttCaptchaUriPolicy {
    private val allowedDomains = setOf("vk.com", "vk.ru", "ok.ru", "okcdn.ru")

    fun isAllowed(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        return allowedDomains.any { host == it || host.endsWith(".$it") }
    }
}