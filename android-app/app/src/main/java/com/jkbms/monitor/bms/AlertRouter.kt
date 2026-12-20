package com.jkbms.monitor.bms

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Native background HTTP router for Telegram (with PK Smart Proxy Router / Cloudflare Worker /
 * public relay / direct) and WhatsApp CallMeBot failover.
 */
object AlertRouter {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var lastWorkingRoute: String? = null

    fun resetRouteMemory() {
        lastWorkingRoute = null
    }

    fun sendExternalAsync(
        notify: NotifySettings,
        text: String,
        onDiag: (String) -> Unit,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        executor.execute {
            try {
                when (notify.mode) {
                    "tg" -> {
                        sendTelegram(notify, text, onDiag)
                        onDone(true, "Sent via Telegram")
                    }
                    "wa" -> {
                        sendWhatsApp(notify, text)
                        onDiag("Dispatched via WhatsApp (CallMeBot)")
                        onDone(true, "Sent via WhatsApp")
                    }
                    "both" -> {
                        try {
                            sendTelegram(notify, text, onDiag)
                            onDone(true, "Sent via Telegram")
                        } catch (e: Throwable) {
                            if (notify.phone.isNotBlank() && notify.callMeBotKey.isNotBlank()) {
                                onDiag("Failing over to WhatsApp (CallMeBot)…")
                                sendWhatsApp(notify, text)
                                onDone(true, "Sent via WhatsApp failover")
                            } else {
                                throw e
                            }
                        }
                    }
                    else -> {
                        onDone(false, "External alerts disabled")
                    }
                }
            } catch (e: Throwable) {
                val msg = e.message ?: "Route failed"
                onDone(false, msg)
            }
        }
    }

    private fun sendTelegram(notify: NotifySettings, text: String, onDiag: (String) -> Unit) {
        val tk = notify.tgToken.trim()
        val ci = notify.tgChatId.trim()
        if (tk.isEmpty() || ci.isEmpty()) {
            onDiag("Missing Telegram Bot Token or Chat ID.")
            throw IllegalStateException("Missing Telegram credentials")
        }
        val q = { s: String -> URLEncoder.encode(s, "UTF-8") }
        val tgGet = "https://api.telegram.org/bot$tk/sendMessage?chat_id=${q(ci)}&text=${q(text)}"
        val cfBase = notify.tgProxyUrl.trim().trimEnd('/')
        val preset = notify.proxyPreset

        data class Route(val id: String, val label: String, val run: () -> String)
        val routes = mutableListOf<Route>()

        if (cfBase.isNotEmpty() && (preset == "smart_pk" || preset == "custom_cf")) {
            routes += Route("cf_post", "Custom CF Worker (POST)") {
                val body = JSONObject().put("chat_id", ci).put("text", text).toString()
                val (code, resp) = httpPost("$cfBase/bot$tk/sendMessage", body, 7000)
                val obj = parseJson(resp)
                if (code !in 200..299 || !obj.optBoolean("ok", false)) {
                    throw IllegalStateException("HTTP $code: ${obj.optString("description", "Worker error")}")
                }
                "msg_id ${obj.optJSONObject("result")?.optLong("message_id") ?: 0}"
            }
        }
        if (preset == "corsproxy") {
            routes += Route("corsproxy_get", "Edge Relay (corsproxy.io)") {
                val (code, resp) = httpGet("https://corsproxy.io/?url=${q(tgGet)}", 7000)
                val obj = parseJson(resp)
                if (code !in 200..299 || !obj.optBoolean("ok", false)) {
                    throw IllegalStateException("HTTP $code: ${obj.optString("description", "Relay failed")}")
                }
                "msg_id ${obj.optJSONObject("result")?.optLong("message_id") ?: 0}"
            }
        }
        if (preset == "allorigins") {
            routes += Route("allorigins_get", "Edge Relay (allorigins)") {
                val (code, resp) = httpGet("https://api.allorigins.win/get?url=${q(tgGet)}", 7000)
                val wrap = parseJson(resp)
                val obj = parseJson(wrap.optString("contents", "{}"))
                if (code !in 200..299 || !obj.optBoolean("ok", false)) {
                    throw IllegalStateException("HTTP $code: ${obj.optString("description", "Relay failed")}")
                }
                "msg_id ${obj.optJSONObject("result")?.optLong("message_id") ?: 0}"
            }
        }
        if (preset == "smart_pk" || preset == "direct") {
            routes += Route("direct_post", "Direct Telegram API") {
                val body = JSONObject().put("chat_id", ci).put("text", text).toString()
                val (code, resp) = httpPost("https://api.telegram.org/bot$tk/sendMessage", body, 5000)
                val obj = parseJson(resp)
                if (code !in 200..299 || !obj.optBoolean("ok", false)) {
                    throw IllegalStateException("HTTP $code: ${obj.optString("description", "Direct blocked")}")
                }
                "msg_id ${obj.optJSONObject("result")?.optLong("message_id") ?: 0}"
            }
        }

        if (routes.isEmpty()) {
            onDiag("Enter a Cloudflare Worker URL or switch to Auto routing.")
            throw IllegalStateException("No proxy route configured")
        }

        lastWorkingRoute?.let { fav ->
            val idx = routes.indexOfFirst { it.id == fav }
            if (idx > 0) {
                val r = routes.removeAt(idx)
                routes.add(0, r)
            }
        }

        var lastErr: Throwable? = null
        for (rt in routes) {
            try {
                val info = rt.run()
                lastWorkingRoute = rt.id
                onDiag("Sent via ${rt.label} -> $info")
                return
            } catch (e: Throwable) {
                lastErr = e
                onDiag("${rt.label} failed (${e.message ?: "timeout/blocked"})")
            }
        }
        onDiag("All Telegram routes failed. Use a Cloudflare Worker URL or WhatsApp failover.")
        throw lastErr ?: IllegalStateException("All proxy routes failed")
    }

    private fun sendWhatsApp(notify: NotifySettings, text: String) {
        val phone = notify.phone.trim()
        val key = notify.callMeBotKey.trim()
        if (phone.isEmpty() || key.isEmpty()) throw IllegalStateException("Missing WhatsApp phone or API key")
        val q = { s: String -> URLEncoder.encode(s, "UTF-8") }
        val url = "https://api.callmebot.com/whatsapp.php?phone=${q(phone)}&text=${q(text)}&apikey=${q(key)}"
        val (code, _) = httpGet(url, 8000)
        if (code !in 200..299) throw IllegalStateException("WhatsApp HTTP $code")
    }

    private fun httpPost(urlStr: String, jsonBody: String, timeoutMs: Int): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGet(urlStr: String, timeoutMs: Int): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun parseJson(s: String): JSONObject = try { JSONObject(s) } catch (_: Throwable) { JSONObject() }
}
