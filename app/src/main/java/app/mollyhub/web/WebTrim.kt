package app.mollyhub.web

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Pure helpers that decide which captured responses matter and shrink them for an LLM to read. */
object WebTrim {
    private val NOISE_HOSTS = listOf(
        "google-analytics.com", "analytics.google.com", "googletagmanager.com", "doubleclick.net", "googleadservices.com",
        "googlesyndication.com", "connect.facebook.net", "facebook.com/tr", "graph.facebook.com", "sentry.io", "sentry-cdn",
        "hotjar.com", "hotjar.io", "clarity.ms", "segment.io", "segment.com", "mixpanel.com", "amplitude.com", "datadoghq",
        "browser-intake", "newrelic.com", "nr-data.net", "analytics.tiktok.com", "bugsnag.com", "intercom.io", "cloudflareinsights.com",
        "firebaselogging", "app-measurement.com", "fonts.googleapis.com", "recaptcha", "hcaptcha.com", "onesignal.com",
        "clevertap", "branch.io", "appsflyer.com", "adjust.com", "yandex", "baidu.com/hm", "cnzz.com", "growingio",
        "sensorsdata", "umeng", "logrocket", "fullstory.com", "posthog.com", "launchdarkly.com", "optimizely.com",
    )
    private val NOISE_PATH = Regex("""/(collect|g/collect|track|beacon|pixel|log|logs|telemetry|metrics|rum)(/|\?|$)""", RegexOption.IGNORE_CASE)
    private val IMAGE_URL = Regex("""^(https?:)?//\S+\.(jpe?g|png|webp|gif|svg|avif|bmp|ico|heic)(\?\S*)?$""", RegexOption.IGNORE_CASE)
    private val BLOB = Regex("""^[A-Za-z0-9+/=_\-]{300,}$""")
    private val URL_IN_TEXT = Regex("""https?://[^\s<>"'，。、）)]+""")

    fun isNoiseUrl(url: String): Boolean {
        val u = url.lowercase()
        return NOISE_HOSTS.any { it in u } || NOISE_PATH.containsMatchIn(u.substringBefore('#'))
    }

    /** Plain web page (not an app link like intent:// or tbopen://, nor an error page). */
    fun isWebUrl(url: String): Boolean = url.startsWith("https://", true) || url.startsWith("http://", true)

    /** First http(s) link in shared text or a pasted line. */
    fun findUrl(text: String): String? = URL_IN_TEXT.find(text)?.value?.trimEnd('.', ',', '!', '?')

    /** Strips anti-JSON-hijacking prefixes like `)]}'` and `while(1);`. */
    fun jsonPayload(body: String): String? {
        var s = body.trimStart('﻿', ' ', '\n', '\r', '\t')
        for (p in listOf(")]}'", "while(1);", "for(;;);")) if (s.startsWith(p)) s = s.removePrefix(p).trimStart()
        if (s.isEmpty() || (s[0] != '{' && s[0] != '[')) return null
        return runCatching { JSONTokener(s).nextValue(); s }.getOrNull()
    }

    /** Parses JSON, then returns it compact; with [trim], drops empties, image URLs, base64 blobs and cuts very long strings. */
    fun shrinkJson(body: String, trim: Boolean, keepImages: Boolean = false): String? {
        val p = jsonPayload(body) ?: return null
        val v = runCatching { JSONTokener(p).nextValue() }.getOrNull() ?: return null
        if (!trim) return v.toString()
        return (clean(v, keepImages) ?: JSONObject()).toString()
    }

    private fun clean(v: Any?, keepImages: Boolean): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> {
            val out = JSONObject()
            for (k in v.keys()) clean(v.opt(k), keepImages)?.let { out.put(k, it) }
            if (out.length() == 0) null else out
        }
        is JSONArray -> {
            val out = JSONArray()
            for (i in 0 until v.length()) clean(v.opt(i), keepImages)?.let { out.put(it) }
            if (out.length() == 0) null else out
        }
        is String -> {
            val s = v.trim()
            when {
                s.isEmpty() -> null
                s.startsWith("data:") -> null
                !keepImages && IMAGE_URL.matches(s) -> null
                BLOB.matches(s) -> null
                s.length > 3000 -> s.take(3000) + "…(+${s.length - 3000})"
                else -> s
            }
        }
        else -> v
    }

    /** Rough HTML → text for HTML fragments a page fetched (the rendered page text comes from the DOM instead). */
    fun htmlToText(h: String): String = h
        .replace(Regex("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|div|li|tr|h[1-6]|section|article)>"), "\n")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .lines().joinToString("\n") { it.replace(Regex("[ \t]+"), " ") }

    /** Collapses blank runs in page text. */
    fun tidyText(t: String): String = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
        .fold(mutableListOf<String>()) { acc, l -> if (acc.lastOrNull() != l) acc.add(l); acc }.joinToString("\n")
}
