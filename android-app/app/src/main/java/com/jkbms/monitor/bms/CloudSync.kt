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
    private val ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val RNG = SecureRandom()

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
    )

    fun isValidStreamId(id: String): Boolean = STREAM_REGEX.matches(id.trim())

    fun generateStreamId(): String {
        val sb = StringBuilder("jk-")
        repeat(20) {
            sb.append(ALPHABET[RNG.nextInt(ALPHABET.length)])
        }
        return sb.toString()
    }

    fun buildWatchUrl(streamId: String): String =
        "$WEB_WATCH_BASE/?watch=${streamId.trim()}"

    private fun docUrl(streamId: String): String =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/$DATABASE_ID/documents/bms_streams/${streamId.trim()}?key=$API_KEY"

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
                }
                val body = JSONObject().put("fields", fields).toString()

                conn = (URL(docUrl(streamId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    connectTimeout = 7_000
                    readTimeout = 7_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) {
                    onDone(true, "Live")
                } else {
                    val errText = conn.errorStream?.let { BufferedReader(InputStreamReader(it)).readText() }.orEmpty()
                    onDone(false, "HTTP $code ${errText.take(60)}")
                }
            } catch (e: Throwable) {
                onDone(false, e.message?.take(60) ?: "Network error")
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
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
        if (!isValidStreamId(streamId)) {
            onDone(null, "Invalid pairing code")
            return
        }
        thread(name = "jk-cloud-pull") {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(docUrl(streamId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7_000
                    readTimeout = 7_000
                }
                val code = conn.responseCode
                if (code == 404) {
                    onDone(null, "Waiting for Host phone…")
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
                    connectTimeout = 7_000
                    readTimeout = 7_000
                    doOutput = true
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
        if (!isValidStreamId(streamId)) {
            onDone(null, 0L, "Invalid pairing code")
            return
        }
        thread(name = "epever-cloud-pull") {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(epeverDocUrl(streamId)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7_000
                    readTimeout = 7_000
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
