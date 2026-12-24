package com.jkbms.monitor.bms

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/**
 * Zero-dependency Firestore REST API sync client for remote monitoring from other phones.
 * Uses only non-PII battery telemetry addressed by an unguessable 16-64 char stream ID.
 */
object CloudSync {
    private const val PROJECT_ID = "modified-hologram-lf6vf"
    private const val DATABASE_ID = "ai-studio-jkbmsmonitor-856dc464-4037-4bd2-aa08-40fe1ef0bc0c"
    private const val API_KEY = "AIzaSyAV2aJKFZLxVqj543mg7AxaZ86YxeRSYHw"
    private const val WEB_WATCH_BASE = "https://ais-pre-ltxvikr2ktqb5syqbyjcd5-732358327724.asia-southeast1.run.app"

    private val STREAM_REGEX = Regex("^[a-zA-Z0-9_-]{16,64}$")
    private val PIN_REGEX = Regex("^[0-9]{6}$")
    private val ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val RNG = SecureRandom()
    const val PIN_TTL_MS = 30L * 60L * 1000L

    data class RemoteSnapshot(
        val reading: BmsReading,
        val deviceName: String,
        val cellCount: Int,
        val capacityAh: Double,
        val ovp: Double,
        val uvp: Double,
        val severity: Severity,
        val warningSummary: String,
        val etaText: String,
        val hostPlatform: String,
        val updatedAtMs: Long,
        val todayDay: DayRecord? = null,
        val sessionAhIn: Double = 0.0,
        val sessionAhOut: Double = 0.0,
        val fullCycleDrawnAh: Double? = null,
        val usage24h: Usage24h? = null,
        val actual: ActualEngineState? = null,
        val lifetime: LifetimeStats? = null,
        val deviceInfo: BmsDeviceInfo? = null,
        val identity: BatteryIdentity? = null,
        val dcirMohm: Double? = null,
        val irEvents: Int = 0,
        val irSamples: Int = 0,
        val cellIr: List<Double> = emptyList(),
        val cellDriftSec: Map<Int, Double> = emptyMap(),
        val seq: Long = 0L,
    )

    fun normalizePin(raw: String): String =
        raw.filter { it.isDigit() }

    fun isValidPin(raw: String): Boolean {
        val cleaned = raw.trim().replace(" ", "").replace("-", "")
        return PIN_REGEX.matches(cleaned)
    }

    fun formatPin(pin: String): String =
        if (pin.length == 6) "${pin.substring(0, 3)} ${pin.substring(3, 6)}" else pin

    fun generatePin(): String =
        String.format(java.util.Locale.US, "%06d", RNG.nextInt(1_000_000))

    fun normalizeStreamId(raw: String): String {
        val cleaned = raw.trim().trim('"', '\'', '<', '>', '`')
        val paramMatch = Regex("[?&](?:watch|code)=([a-zA-Z0-9_-]{16,64})").find(cleaned)
        if (paramMatch != null) return paramMatch.groupValues[1]
        val pathMatch = Regex("jkbms://w/([a-zA-Z0-9_-]{16,64})").find(cleaned)
        if (pathMatch != null) return pathMatch.groupValues[1]
        return cleaned
    }

    fun isValidStreamId(id: String): Boolean = STREAM_REGEX.matches(normalizeStreamId(id))

    fun generateStreamId(): String {
        val sb = StringBuilder("jk-")
        repeat(20) {
            sb.append(ALPHABET[RNG.nextInt(ALPHABET.length)])
        }
        return sb.toString()
    }

    fun buildWatchUrl(streamId: String): String =
        "$WEB_WATCH_BASE/?watch=${normalizeStreamId(streamId)}"

    fun buildDeepLink(streamId: String): String =
        "jkbms://watch?code=${normalizeStreamId(streamId)}"

    private fun docUrl(streamId: String): String =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/$DATABASE_ID/documents/bms_streams/${streamId.trim()}?key=$API_KEY"

    private fun pinDocUrl(pin: String): String =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/$DATABASE_ID/documents/pairing_codes/${pin.trim()}?key=$API_KEY"

    fun publishPairingPinAsync(
        pin: String,
        streamId: String,
        deviceName: String,
        onDone: (Boolean, String, Long, String) -> Unit,
    ) {
        val cleanPin = normalizePin(pin)
        val cleanId = normalizeStreamId(streamId)
        if (!PIN_REGEX.matches(cleanPin) || !isValidStreamId(cleanId)) {
            onDone(false, cleanPin, 0L, "Invalid PIN or stream ID")
            return
        }
        thread(name = "jk-pin-push") {
            var conn: HttpURLConnection? = null
            try {
                val nowMs = System.currentTimeMillis()
                val expiresAtMs = nowMs + PIN_TTL_MS
                val fields = JSONObject().apply {
                    put("pin", strField(cleanPin, 6))
                    put("streamId", strField(cleanId, 64))
                    put("deviceName", strField(deviceName.ifBlank { "JK BMS" }, 48))
                    put("expiresAtMs", intField(expiresAtMs, 0L, 9_999_999_999_999L))
                    put("updatedAtMs", intField(nowMs, 0L, 9_999_999_999_999L))
                }
                val body = JSONObject().put("fields", fields).toString()
                conn = (URL(pinDocUrl(cleanPin)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) {
                    onDone(true, cleanPin, expiresAtMs, "Ready (30m)")
                } else {
                    onDone(false, cleanPin, 0L, "HTTP $code")
                }
            } catch (e: Throwable) {
                onDone(false, cleanPin, 0L, e.message?.take(48) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    fun resolvePairingPinAsync(
        rawPin: String,
        onDone: (String?, String, String) -> Unit,
    ) {
        val cleanPin = normalizePin(rawPin)
        if (!PIN_REGEX.matches(cleanPin)) {
            onDone(null, "", "PIN must be 6 digits")
            return
        }
        thread(name = "jk-pin-pull") {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(pinDocUrl(cleanPin)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                }
                val code = conn.responseCode
                if (code == 404) {
                    onDone(null, "", "PIN not found — tap New PIN on Host")
                    return@thread
                }
                if (code !in 200..299) {
                    onDone(null, "", "HTTP $code")
                    return@thread
                }
                val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val fields = JSONObject(text).optJSONObject("fields") ?: run {
                    onDone(null, "", "Empty PIN record")
                    return@thread
                }
                val sid = readStr(fields, "streamId")
                val name = readStr(fields, "deviceName", "JK BMS")
                val expMs = readNum(fields, "expiresAtMs", 0.0).toLong()
                if (!isValidStreamId(sid)) {
                    onDone(null, "", "Invalid PIN target")
                    return@thread
                }
                if (expMs > 0L && System.currentTimeMillis() > expMs + 60_000L) {
                    onDone(null, "", "PIN expired — tap New PIN on Host")
                    return@thread
                }
                onDone(sid, name, "Connected via PIN")
            } catch (e: Throwable) {
                onDone(null, "", e.message?.take(48) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    private fun clampD(v: Double, lo: Double, hi: Double): Double =
        if (v.isFinite()) min(hi, max(lo, v)) else lo

    private fun strField(v: String, maxLen: Int): JSONObject =
        JSONObject().put("stringValue", v.take(maxLen))

    private fun dblField(v: Double, lo: Double, hi: Double): JSONObject =
        JSONObject().put("doubleValue", clampD(v, lo, hi))

    private fun intField(v: Long, lo: Long, hi: Long): JSONObject =
        JSONObject().put("integerValue", min(hi, max(lo, v)).toString())

    private fun boolField(v: Boolean): JSONObject =
        JSONObject().put("booleanValue", v)

    fun publishSnapshotAsync(
        streamId: String,
        seq: Long,
        deviceName: String,
        r: BmsReading,
        s: BmsSettings,
        warnings: List<ProtectionWarning>,
        severity: Severity,
        etaText: String,
        connState: String,
        extrasJson: String = "",
        onDone: (Boolean, String) -> Unit,
    ) {
        if (!isValidStreamId(streamId)) {
            onDone(false, "Invalid stream ID")
            return
        }
        thread(name = "jk-cloud-push") {
            var conn: HttpURLConnection? = null
            try {
                val cellArr = JSONArray()
                val safeCells = if (r.cells.isEmpty()) listOf(0.0) else r.cells.take(32)
                for (cv in safeCells) {
                    cellArr.put(dblField(cv, 0.0, 10.0))
                }
                val fields = JSONObject().apply {
                    put("streamId", strField(streamId.trim(), 64))
                    put("seq", intField(seq, 1L, 1_000_000_000_000L))
                    put("deviceName", strField(deviceName.ifBlank { "JK BMS" }, 48))
                    put("cellCount", intField(s.cellCount.toLong(), 1L, 32L))
                    put("capacityAh", dblField(s.capacityAh, 1.0, 10_000.0))
                    put("ovp", dblField(s.ovp, 1.0, 5.5))
                    put("uvp", dblField(s.uvp, 0.5, 5.0))
                    put("packV", dblField(r.packV, 0.0, 250.0))
                    put("cellSumV", dblField(r.cellSumV, 0.0, 250.0))
                    put("currentA", dblField(r.currentA, -1_000.0, 1_000.0))
                    put("powerW", dblField(r.powerW, -100_000.0, 100_000.0))
                    put("socPct", intField(r.socPct.toLong(), 0L, 100L))
                    put("remAh", dblField(r.remAh, 0.0, 10_000.0))
                    put("nomAh", dblField(r.nomAh, 0.0, 10_000.0))
                    put("temp1C", dblField(r.temp1C, -60.0, 200.0))
                    put("temp2C", dblField(r.temp2C, -60.0, 200.0))
                    put("tempMosC", dblField(r.tempMosC, -60.0, 200.0))
                    put("balanceA", dblField(r.balanceA, -50.0, 50.0))
                    put("balanceActive", boolField(r.balanceActive))
                    put("chargeOn", boolField(r.chargeOn))
                    put("dischargeOn", boolField(r.dischargeOn))
                    put("cycles", intField(r.cycles, 0L, 1_000_000L))
                    put("runtimeSec", intField(r.runtimeSec, 0L, 10_000_000_000L))
                    put("sohPct", intField(r.sohPct.toLong(), 0L, 255L))
                    put("totalCapAh", dblField(r.totalCapAh, 0.0, 100_000_000.0))
                    put("errorMask", intField(r.errorMask.toLong(), 0L, 65_535L))
                    put("spreadMv", dblField(r.spreadMv, 0.0, 10_000.0))
                    put("highV", dblField(r.highV, 0.0, 10.0))
                    put("lowV", dblField(r.lowV, 0.0, 10.0))
                    put("highIndex", intField(r.highIndex.toLong(), 0L, 31L))
                    put("lowIndex", intField(r.lowIndex.toLong(), 0L, 31L))
                    put("cells", JSONObject().put("arrayValue", JSONObject().put("values", cellArr)))
                    put(
                        "severity",
                        strField(
                            when (severity) {
                                Severity.CRITICAL -> "CRITICAL"
                                Severity.WARN -> "WARN"
                                Severity.OK -> "OK"
                            },
                            12,
                        ),
                    )
                    put("warningSummary", strField(warnings.joinToString(" · ") { it.title }, 300))
                    put("etaText", strField(etaText.ifBlank { "Standby" }, 48))
                    put("connState", strField(connState.ifBlank { "Connected" }, 32))
                    put("updatedAtMs", intField(System.currentTimeMillis(), 0L, 9_999_999_999_999L))
                    put("hostPlatform", strField("android", 12))
                    if (extrasJson.isNotBlank() && extrasJson.toByteArray(Charsets.UTF_8).size <= 3800) {
                        put("extrasJson", strField(extrasJson, 3800))
                    }
                }
                val body = JSONObject().put("fields", fields).toString()

                conn = (URL(docUrl(streamId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    doOutput = true
                    setRequestProperty("Connection", "keep-alive")
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) {
                    onDone(true, "Live #$seq")
                } else {
                    val label = when (code) {
                        403 -> "HTTP 403 (rule/seq)"
                        429 -> "HTTP 429 (quota limit)"
                        400 -> "HTTP 400 (bad payload)"
                        else -> "HTTP $code"
                    }
                    onDone(false, label)
                }
            } catch (e: Throwable) {
                onDone(false, e.message?.take(50) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    private fun roundD(v: Double, dec: Int = 2): Double {
        if (!v.isFinite()) return 0.0
        val factor = when (dec) {
            0 -> 1.0
            1 -> 10.0
            2 -> 100.0
            else -> 1000.0
        }
        return kotlin.math.round(v * factor) / factor
    }

    fun buildExtrasJson(s: BmsUiState): String {
        return try {
            val dk = s.days[JkProtocol.todayKey()] ?: DayRecord()
            val irArr = JkProtocol.getLatestCellIr(s.irDays)
            val irSamples = s.irDays.keys.sorted().takeLast(3).sumOf { s.irDays[it]?.samples?.size ?: 0 }
            val o = JSONObject().apply {
                put(
                    "dk",
                    JSONObject()
                        .put("n", dk.n)
                        .put("ai", roundD(dk.ai, 2))
                        .put("ao", roundD(dk.ao, 2))
                        .put("wi", roundD(dk.wi, 1))
                        .put("wo", roundD(dk.wo, 1))
                        .put("sp", roundD(dk.sp, 1))
                        .put("hi", roundD(dk.hi, 3))
                        .put("lo", roundD(dk.lo, 3))
                        .put("pk", roundD(dk.pk, 0))
                        .put("tm", roundD(dk.tm, 1))
                        .put("j", dk.jump)
                        .put("irM", roundD(dk.irMax, 2)),
                )
                put("sess", JSONArray().put(roundD(s.sessionAhIn, 2)).put(roundD(s.sessionAhOut, 2)))
                s.fullCycleDrawnAh?.let { put("fcd", roundD(it, 1)) }
                put(
                    "u24",
                    JSONObject()
                        .put("wo", roundD(s.usage24h.whOut24, 1))
                        .put("wi", roundD(s.usage24h.whIn24, 1))
                        .put("ao", roundD(s.usage24h.ahOut24, 2))
                        .put("ai", roundD(s.usage24h.ahIn24, 2))
                        .put("p", s.usage24h.pts)
                        .put("s", s.usage24h.source.take(12))
                        .put("h", roundD(s.usage24h.spanHours, 1)),
                )
                val a = s.actual
                put(
                    "act",
                    JSONObject()
                        .put("in", a.init)
                        .apply { a.socPct?.let { put("soc", roundD(it, 1)) } }
                        .apply { a.remAh?.let { put("rem", roundD(it, 1)) } }
                        .put("cap", roundD(a.capEstAh, 1))
                        .put("ai", roundD(a.ahIn, 2))
                        .put("ao", roundD(a.ahOut, 2))
                        .put("wi", roundD(a.whIn, 1))
                        .put("wo", roundD(a.whOut, 1))
                        .put("na", roundD(a.netAh, 2))
                        .put("nw", roundD(a.netWh, 1))
                        .put("rs", roundD(a.restSec, 0))
                        .apply { a.ocvSocPct?.let { put("ocv", roundD(it, 1)) } }
                        .apply { a.driftVsBmsPct?.let { put("dr", roundD(it, 1)) } }
                        .put("st", a.status.take(40))
                        .put("cal", a.lastCalLabel.take(40)),
                )
                val lf = s.lifetime
                put(
                    "lf",
                    JSONObject()
                        .put("c", roundD(lf.connSec, 0))
                        .put("ch", roundD(lf.chgSec, 0))
                        .put("d", roundD(lf.disSec, 0))
                        .put("i", roundD(lf.idleSec, 0))
                        .put("ai", roundD(lf.ahIn, 2))
                        .put("ao", roundD(lf.ahOut, 2))
                        .put("wi", roundD(lf.whIn, 1))
                        .put("wo", roundD(lf.whOut, 1))
                        .put("f", lf.firstMs),
                )
                s.deviceInfo?.let { d ->
                    put(
                        "dev",
                        JSONObject()
                            .put("vn", d.vendor.take(20))
                            .put("hw", d.hw.take(16))
                            .put("sw", d.sw.take(16))
                            .put("po", d.powerOnCount)
                            .put("nm", d.name.take(24))
                            .put("mf", d.manufactured.take(16))
                            .put("sn", d.serial.take(20)),
                    )
                }
                val id = s.identity
                put(
                    "id",
                    JSONObject()
                        .put("br", id.brand.take(24))
                        .put("mo", id.model.take(24))
                        .put("bt", id.batch.take(20))
                        .put("dt", id.installDate.take(16))
                        .put("rc", id.ratedCycles),
                )
                put(
                    "ir",
                    JSONObject()
                        .apply { s.dcirMohm?.let { put("d", roundD(it, 3)) } }
                        .put("e", s.irEvents)
                        .put("s", irSamples),
                )
                if (irArr != null && irArr.isNotEmpty()) {
                    val ca = JSONArray()
                    irArr.take(32).forEach { ca.put(roundD(it, 3)) }
                    put("cellIr", ca)
                }
                if (s.cellDriftSec.isNotEmpty()) {
                    val drObj = JSONObject()
                    s.cellDriftSec.entries.sortedBy { it.key }.take(32).forEach { (k, v) ->
                        if (v >= 1.0) drObj.put(k.toString(), roundD(v, 0))
                    }
                    if (drObj.length() > 0) put("dr", drObj)
                }
            }
            val raw = o.toString()
            if (raw.toByteArray(Charsets.UTF_8).size <= 3800) raw else ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readNum(fields: JSONObject, key: String, fallback: Double = 0.0): Double {
        val o = fields.optJSONObject(key) ?: return fallback
        return when {
            o.has("doubleValue") -> o.optDouble("doubleValue", fallback)
            o.has("integerValue") -> o.optString("integerValue").toDoubleOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun readStr(fields: JSONObject, key: String, fallback: String = ""): String =
        fields.optJSONObject(key)?.optString("stringValue", fallback) ?: fallback

    private fun readBool(fields: JSONObject, key: String, fallback: Boolean = false): Boolean =
        fields.optJSONObject(key)?.optBoolean("booleanValue", fallback) ?: fallback

    fun fetchSnapshotAsync(
        streamId: String,
        onDone: (RemoteSnapshot?, String) -> Unit,
    ) {
        val cleanId = normalizeStreamId(streamId)
        if (!isValidStreamId(cleanId)) {
            onDone(null, "Invalid pairing code")
            return
        }
        thread(name = "jk-cloud-pull") {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(docUrl(cleanId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Connection", "keep-alive")
                }
                val code = conn.responseCode
                if (code == 404) {
                    onDone(null, "Waiting for Host (404 · ${cleanId.take(9)}…)")
                    return@thread
                }
                if (code == 403) {
                    onDone(null, "Access blocked (HTTP 403)")
                    return@thread
                }
                if (code == 429) {
                    onDone(null, "Cloud quota limit (HTTP 429)")
                    return@thread
                }
                if (code !in 200..299) {
                    onDone(null, "HTTP $code")
                    return@thread
                }
                val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val root = JSONObject(text)
                val fields = root.optJSONObject("fields") ?: run {
                    onDone(null, "Empty snapshot")
                    return@thread
                }
                val arrObj = fields.optJSONObject("cells")
                    ?.optJSONObject("arrayValue")
                    ?.optJSONArray("values") ?: JSONArray()
                val cells = List(arrObj.length()) { idx ->
                    val item = arrObj.optJSONObject(idx)
                    when {
                        item == null -> 0.0
                        item.has("doubleValue") -> item.optDouble("doubleValue", 0.0)
                        item.has("integerValue") -> item.optString("integerValue").toDoubleOrNull() ?: 0.0
                        else -> 0.0
                    }
                }
                val updatedAtMs = readNum(fields, "updatedAtMs", 0.0).toLong()
                val reading = BmsReading(
                    timestampMs = if (updatedAtMs > 0L) updatedAtMs else System.currentTimeMillis(),
                    cells = cells,
                    cellSumV = readNum(fields, "cellSumV"),
                    packV = readNum(fields, "packV"),
                    currentA = readNum(fields, "currentA"),
                    socPct = readNum(fields, "socPct").toInt(),
                    remAh = readNum(fields, "remAh"),
                    nomAh = readNum(fields, "nomAh"),
                    temp1C = readNum(fields, "temp1C"),
                    temp2C = readNum(fields, "temp2C"),
                    tempMosC = readNum(fields, "tempMosC"),
                    balanceA = readNum(fields, "balanceA"),
                    cycles = readNum(fields, "cycles").toLong(),
                    runtimeSec = readNum(fields, "runtimeSec").toLong(),
                    chargeOn = readBool(fields, "chargeOn"),
                    dischargeOn = readBool(fields, "dischargeOn"),
                    balanceActive = readBool(fields, "balanceActive"),
                    totalCapAh = readNum(fields, "totalCapAh"),
                    sohPct = readNum(fields, "sohPct").toInt(),
                    errorMask = readNum(fields, "errorMask").toInt(),
                    wireResMohm = List(cells.size) { 0 },
                    highV = readNum(fields, "highV"),
                    lowV = readNum(fields, "lowV"),
                    highIndex = readNum(fields, "highIndex").toInt(),
                    lowIndex = readNum(fields, "lowIndex").toInt(),
                    spreadMv = readNum(fields, "spreadMv"),
                    layoutMismatch = false,
                    layoutUsed = "R",
                )
                val sev = when (readStr(fields, "severity", "OK")) {
                    "CRITICAL" -> Severity.CRITICAL
                    "WARN" -> Severity.WARN
                    else -> Severity.OK
                }
                val extrasRaw = readStr(fields, "extrasJson")
                var todayDay: DayRecord? = null
                var sessIn = 0.0
                var sessOut = 0.0
                var fcd: Double? = null
                var u24: Usage24h? = null
                var act: ActualEngineState? = null
                var lf: LifetimeStats? = null
                var dev: BmsDeviceInfo? = null
                var id: BatteryIdentity? = null
                var dcirVal: Double? = null
                var irEvt = 0
                var irSamp = 0
                var cellIrList = emptyList<Double>()
                var driftMap = emptyMap<Int, Double>()
                if (extrasRaw.isNotBlank()) {
                    try {
                        val ex = JSONObject(extrasRaw)
                        ex.optJSONObject("dk")?.let { o ->
                            todayDay = DayRecord(
                                n = o.optInt("n", 0),
                                ai = o.optDouble("ai", 0.0),
                                ao = o.optDouble("ao", 0.0),
                                wi = o.optDouble("wi", 0.0),
                                wo = o.optDouble("wo", 0.0),
                                sp = o.optDouble("sp", 0.0),
                                hi = o.optDouble("hi", 0.0),
                                lo = o.optDouble("lo", 9.0),
                                pk = o.optDouble("pk", 0.0),
                                tm = o.optDouble("tm", 0.0),
                                jump = o.optInt("j", 0),
                                irMax = o.optDouble("irM", 0.0),
                            )
                        }
                        ex.optJSONArray("sess")?.let { arr ->
                            if (arr.length() >= 2) {
                                sessIn = arr.optDouble(0, 0.0)
                                sessOut = arr.optDouble(1, 0.0)
                            }
                        }
                        if (ex.has("fcd") && !ex.isNull("fcd")) fcd = ex.optDouble("fcd")
                        ex.optJSONObject("u24")?.let { o ->
                            u24 = Usage24h(
                                whOut24 = o.optDouble("wo", 0.0),
                                whIn24 = o.optDouble("wi", 0.0),
                                ahOut24 = o.optDouble("ao", 0.0),
                                ahIn24 = o.optDouble("ai", 0.0),
                                pts = o.optInt("p", 0),
                                source = o.optString("s", "log"),
                                spanHours = o.optDouble("h", 0.0),
                            )
                        }
                        ex.optJSONObject("act")?.let { o ->
                            act = ActualEngineState(
                                init = o.optBoolean("in", false),
                                socPct = if (o.has("soc") && !o.isNull("soc")) o.optDouble("soc") else null,
                                remAh = if (o.has("rem") && !o.isNull("rem")) o.optDouble("rem") else null,
                                capEstAh = o.optDouble("cap", 300.0).coerceAtLeast(1.0),
                                ahIn = o.optDouble("ai", 0.0),
                                ahOut = o.optDouble("ao", 0.0),
                                whIn = o.optDouble("wi", 0.0),
                                whOut = o.optDouble("wo", 0.0),
                                netAh = o.optDouble("na", 0.0),
                                netWh = o.optDouble("nw", 0.0),
                                restSec = o.optDouble("rs", 0.0),
                                ocvSocPct = if (o.has("ocv") && !o.isNull("ocv")) o.optDouble("ocv") else null,
                                driftVsBmsPct = if (o.has("dr") && !o.isNull("dr")) o.optDouble("dr") else null,
                                status = o.optString("st", "Remote synced"),
                                lastCalLabel = o.optString("cal", "Remote"),
                            )
                        }
                        ex.optJSONObject("lf")?.let { o ->
                            lf = LifetimeStats(
                                connSec = o.optDouble("c", 0.0),
                                chgSec = o.optDouble("ch", 0.0),
                                disSec = o.optDouble("d", 0.0),
                                idleSec = o.optDouble("i", 0.0),
                                ahIn = o.optDouble("ai", 0.0),
                                ahOut = o.optDouble("ao", 0.0),
                                whIn = o.optDouble("wi", 0.0),
                                whOut = o.optDouble("wo", 0.0),
                                firstMs = o.optLong("f", 0L),
                            )
                        }
                        ex.optJSONObject("dev")?.let { o ->
                            dev = BmsDeviceInfo(
                                vendor = o.optString("vn", ""),
                                hw = o.optString("hw", ""),
                                sw = o.optString("sw", ""),
                                powerOnCount = o.optLong("po", 0L),
                                name = o.optString("nm", ""),
                                manufactured = o.optString("mf", ""),
                                serial = o.optString("sn", ""),
                            )
                        }
                        ex.optJSONObject("id")?.let { o ->
                            id = BatteryIdentity(
                                brand = o.optString("br", ""),
                                model = o.optString("mo", ""),
                                batch = o.optString("bt", ""),
                                installDate = o.optString("dt", ""),
                                ratedCycles = o.optInt("rc", 6000).coerceAtLeast(500),
                            )
                        }
                        ex.optJSONObject("ir")?.let { o ->
                            if (o.has("d") && !o.isNull("d")) dcirVal = o.optDouble("d")
                            irEvt = o.optInt("e", 0)
                            irSamp = o.optInt("s", 0)
                        }
                        ex.optJSONArray("cellIr")?.let { arr ->
                            cellIrList = List(arr.length()) { idx -> arr.optDouble(idx, 0.0) }
                        }
                        ex.optJSONObject("dr")?.let { o ->
                            val m = mutableMapOf<Int, Double>()
                            val keys = o.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val idx = k.toIntOrNull()
                                if (idx != null) m[idx] = o.optDouble(k, 0.0)
                            }
                            driftMap = m
                        }
                    } catch (_: Throwable) {
                    }
                }
                val remoteSeq = readNum(fields, "seq", 0.0).toLong()
                onDone(
                    RemoteSnapshot(
                        reading = reading,
                        deviceName = readStr(fields, "deviceName", "JK BMS"),
                        cellCount = readNum(fields, "cellCount", 16.0).toInt().coerceIn(1, 32),
                        capacityAh = readNum(fields, "capacityAh", 300.0).coerceAtLeast(1.0),
                        ovp = readNum(fields, "ovp", 3.45),
                        uvp = readNum(fields, "uvp", 3.19),
                        severity = sev,
                        warningSummary = readStr(fields, "warningSummary"),
                        etaText = readStr(fields, "etaText", "Standby"),
                        hostPlatform = readStr(fields, "hostPlatform", "android"),
                        updatedAtMs = updatedAtMs,
                        todayDay = todayDay,
                        sessionAhIn = sessIn,
                        sessionAhOut = sessOut,
                        fullCycleDrawnAh = fcd,
                        usage24h = u24,
                        actual = act,
                        lifetime = lf,
                        deviceInfo = dev,
                        identity = id,
                        dcirMohm = dcirVal,
                        irEvents = irEvt,
                        irSamples = irSamp,
                        cellIr = cellIrList,
                        cellDriftSec = driftMap,
                        seq = remoteSeq,
                    ),
                    "Live",
                )
            } catch (e: Throwable) {
                onDone(null, e.message?.take(60) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    fun probeStreamAsync(
        streamId: String,
        onDone: (Int, Long, String) -> Unit,
    ) {
        val cleanId = normalizeStreamId(streamId)
        if (!isValidStreamId(cleanId)) {
            onDone(0, 0L, "Invalid pairing code (16–64 chars)")
            return
        }
        thread(name = "jk-cloud-probe") {
            val t0 = System.currentTimeMillis()
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(docUrl(cleanId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                }
                val code = conn.responseCode
                val ms = max(1L, System.currentTimeMillis() - t0)
                val note = when (code) {
                    in 200..299 -> "Host doc found (${ms}ms · HTTP $code)"
                    404 -> "Cloud OK, no host data yet (${ms}ms · 404)"
                    403 -> "Blocked by rule (${ms}ms · HTTP 403)"
                    429 -> "Quota limit hit (${ms}ms · HTTP 429)"
                    else -> "HTTP $code (${ms}ms)"
                }
                onDone(code, ms, note)
            } catch (e: Throwable) {
                val ms = max(1L, System.currentTimeMillis() - t0)
                onDone(-1, ms, "No internet / DNS (${e.message?.take(40) ?: "error"})")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    private fun epeverDocUrl(streamId: String): String =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/$DATABASE_ID/documents/epever_streams/${streamId.trim()}?key=$API_KEY"

    private fun optDblField(v: Double?, lo: Double, hi: Double, sentinel: Double = -1.0): JSONObject =
        if (v == null || !v.isFinite()) dblField(sentinel, sentinel, hi) else dblField(v, lo, hi)

    private fun readOptDbl(fields: JSONObject, key: String): Double? {
        val v = readNum(fields, key, -1.0)
        return if (v < -0.5) null else v
    }

    fun publishEpeverSnapshotAsync(
        streamId: String,
        seq: Long,
        r: EpeverReading,
        onDone: (Boolean, String) -> Unit,
    ) {
        if (!isValidStreamId(streamId)) {
            onDone(false, "Invalid stream ID")
            return
        }
        thread(name = "epever-cloud-push") {
            var conn: HttpURLConnection? = null
            try {
                val fields = JSONObject().apply {
                    put("streamId", strField(streamId.trim(), 64))
                    put("seq", intField(seq, 1L, 1_000_000_000_000L))
                    put("profile", strField(r.profile.ifBlank { "EPEVER" }, 32))
                    put("chargingStage", strField(r.chargingStage.ifBlank { "Standby" }, 24))
                    put("pvVoltage", optDblField(r.pvVoltage, 0.0, 1500.0))
                    put("pvCurrent", optDblField(r.pvCurrent, 0.0, 500.0))
                    put("pvPower", optDblField(r.pvPower, 0.0, 200000.0))
                    put("pvTodayKwh", optDblField(r.pvTodayKwh, 0.0, 100000.0))
                    put("pvTotalKwh", optDblField(r.pvTotalKwh, 0.0, 10000000.0))
                    put("pvStatus", strField(r.pvStatus.ifBlank { "Standby" }, 24))
                    put("gridVoltage", optDblField(r.gridVoltage, 0.0, 600.0))
                    put("gridCurrent", optDblField(r.gridCurrent, 0.0, 500.0))
                    put("gridPower", optDblField(r.gridPower, 0.0, 200000.0))
                    put("gridTotalKwh", optDblField(r.gridTotalKwh, 0.0, 10000000.0))
                    put("gridStatus", strField(r.gridStatus.ifBlank { "Standby" }, 24))
                    put("loadVoltage", optDblField(r.loadVoltage, 0.0, 600.0))
                    put("loadCurrent", optDblField(r.loadCurrent, 0.0, 500.0))
                    put("loadPower", optDblField(r.loadPower, 0.0, 200000.0))
                    put("loadTodayKwh", optDblField(r.loadTodayKwh, 0.0, 100000.0))
                    put("loadTotalKwh", optDblField(r.loadTotalKwh, 0.0, 10000000.0))
                    put("loadStatus", strField(r.loadStatus.ifBlank { "Standby" }, 24))
                    put("batteryVoltage", optDblField(r.batteryVoltage, 0.0, 250.0))
                    put("batteryCurrent", optDblField(r.batteryCurrent, -999.0, 1000.0, sentinel = -1000.0))
                    put("batteryPower", optDblField(r.batteryPower, -99999.0, 100000.0, sentinel = -100000.0))
                    put("batterySocPct", intField((r.batterySocPct ?: -1).toLong(), -1L, 100L))
                    put("batteryTempC", optDblField(r.batteryTempC, -59.0, 200.0, sentinel = -60.0))
                    put("inverterTempC", optDblField(r.inverterTempC, -59.0, 200.0, sentinel = -60.0))
                    put("todayBatMinV", optDblField(r.todayBatMinV, 0.0, 250.0))
                    put("todayBatMaxV", optDblField(r.todayBatMaxV, 0.0, 250.0))
                    put("updatedAtMs", intField(System.currentTimeMillis(), 0L, 9_999_999_999_999L))
                    put("hostPlatform", strField("android", 12))
                }
                val body = JSONObject().put("fields", fields).toString()
                conn = (URL(epeverDocUrl(streamId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    doOutput = true
                    setRequestProperty("Connection", "keep-alive")
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                onDone(code in 200..299, if (code in 200..299) "Live" else "HTTP $code")
            } catch (e: Throwable) {
                onDone(false, e.message?.take(60) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    fun fetchEpeverSnapshotAsync(
        streamId: String,
        onDone: (EpeverReading?, Long, String) -> Unit,
    ) {
        val cleanId = normalizeStreamId(streamId)
        if (!isValidStreamId(cleanId)) {
            onDone(null, 0L, "Invalid pairing code")
            return
        }
        thread(name = "epever-cloud-pull") {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(epeverDocUrl(cleanId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Connection", "keep-alive")
                }
                val code = conn.responseCode
                if (code == 404) {
                    onDone(null, 0L, "Waiting for host inverter data…")
                    return@thread
                }
                if (code !in 200..299) {
                    onDone(null, 0L, "HTTP $code")
                    return@thread
                }
                val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val fields = JSONObject(text).optJSONObject("fields") ?: run {
                    onDone(null, 0L, "No remote inverter data yet.")
                    return@thread
                }
                val updatedAtMs = readNum(fields, "updatedAtMs", 0.0).toLong()
                val socRaw = readNum(fields, "batterySocPct", -1.0).toInt()
                val batCurRaw = readNum(fields, "batteryCurrent", -1001.0)
                val batPwrRaw = readNum(fields, "batteryPower", -100001.0)
                val reading = EpeverReading(
                    timestampMs = if (updatedAtMs > 0L) updatedAtMs else System.currentTimeMillis(),
                    pvVoltage = readOptDbl(fields, "pvVoltage"),
                    pvCurrent = readOptDbl(fields, "pvCurrent"),
                    pvPower = readOptDbl(fields, "pvPower"),
                    pvTodayKwh = readOptDbl(fields, "pvTodayKwh"),
                    pvTotalKwh = readOptDbl(fields, "pvTotalKwh"),
                    pvStatus = readStr(fields, "pvStatus", "Standby"),
                    gridVoltage = readOptDbl(fields, "gridVoltage"),
                    gridCurrent = readOptDbl(fields, "gridCurrent"),
                    gridPower = readOptDbl(fields, "gridPower"),
                    gridTotalKwh = readOptDbl(fields, "gridTotalKwh"),
                    gridStatus = readStr(fields, "gridStatus", "Standby"),
                    loadVoltage = readOptDbl(fields, "loadVoltage"),
                    loadCurrent = readOptDbl(fields, "loadCurrent"),
                    loadPower = readOptDbl(fields, "loadPower"),
                    loadTodayKwh = readOptDbl(fields, "loadTodayKwh"),
                    loadTotalKwh = readOptDbl(fields, "loadTotalKwh"),
                    loadStatus = readStr(fields, "loadStatus", "Standby"),
                    batteryVoltage = readOptDbl(fields, "batteryVoltage"),
                    batteryCurrent = if (batCurRaw < -999.0) null else batCurRaw,
                    batteryPower = if (batPwrRaw < -99999.0) null else batPwrRaw,
                    batterySocPct = if (socRaw in 0..100) socRaw else null,
                    batteryTempC = readNum(fields, "batteryTempC", -61.0).let { if (it < -59.5) null else it },
                    inverterTempC = readNum(fields, "inverterTempC", -61.0).let { if (it < -59.5) null else it },
                    todayBatMinV = readOptDbl(fields, "todayBatMinV"),
                    todayBatMaxV = readOptDbl(fields, "todayBatMaxV"),
                    chargingStage = readStr(fields, "chargingStage", "Standby"),
                    profile = readStr(fields, "profile", "EPEVER"),
                    transport = "Remote",
                )
                onDone(reading, updatedAtMs, "Remote Live")
            } catch (e: Throwable) {
                onDone(null, 0L, e.message?.take(60) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }
}
