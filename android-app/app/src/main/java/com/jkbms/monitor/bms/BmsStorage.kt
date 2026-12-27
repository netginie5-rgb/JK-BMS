package com.jkbms.monitor.bms

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BmsStorage(context: Context) {
    private val prefs = context.getSharedPreferences("jk_bms_pro_native", Context.MODE_PRIVATE)

    fun saveLastDevice(address: String, name: String) {
        prefs.edit().putString("last_addr", address).putString("last_name", name).apply()
    }

    fun loadLastDevice(): Pair<String, String>? {
        val addr = prefs.getString("last_addr", null) ?: return null
        return addr to (prefs.getString("last_name", "JK BMS") ?: "JK BMS")
    }

    data class RemoteConfig(
        val mode: String = "off",
        val hostId: String = "",
        val hostSeq: Long = 0L,
        val watchId: String = "",
        val intervalSec: Int = 2,
        val hourlyNotifEnabled: Boolean = true,
        val lastHourlyNotifMs: Long = 0L,
    )

    fun saveRemoteConfig(cfg: RemoteConfig) {
        val allowed = listOf(2, 5, 10, 15, 30, 60, 120, 300)
        val safeInterval = if (cfg.intervalSec in allowed) cfg.intervalSec else 2
        prefs.edit()
            .putString("remote_mode", cfg.mode)
            .putString("remote_host_id", cfg.hostId)
            .putLong("remote_host_seq", cfg.hostSeq)
            .putString("remote_watch_id", cfg.watchId)
            .putInt("remote_interval_sec", safeInterval)
            .putBoolean("remote_hourly_notif_enabled", cfg.hourlyNotifEnabled)
            .putLong("remote_last_hourly_notif_ms", cfg.lastHourlyNotifMs)
            .apply()
    }

    fun loadRemoteConfig(): RemoteConfig {
        val allowed = listOf(2, 5, 10, 15, 30, 60, 120, 300)
        val rawIv = prefs.getInt("remote_interval_sec", 2)
        val safeIv = if (rawIv in allowed) rawIv else 2
        return RemoteConfig(
            mode = prefs.getString("remote_mode", "off") ?: "off",
            hostId = prefs.getString("remote_host_id", "") ?: "",
            hostSeq = prefs.getLong("remote_host_seq", 0L),
            watchId = prefs.getString("remote_watch_id", "") ?: "",
            intervalSec = safeIv,
            hourlyNotifEnabled = prefs.getBoolean("remote_hourly_notif_enabled", true),
            lastHourlyNotifMs = prefs.getLong("remote_last_hourly_notif_ms", 0L),
        )
    }

    fun saveRemotePin(pin: String, expiresAtMs: Long) {
        prefs.edit()
            .putString("remote_host_pin", pin)
            .putLong("remote_host_pin_expires_ms", expiresAtMs)
            .apply()
    }

    fun loadRemotePin(): Pair<String, Long> {
        val pin = prefs.getString("remote_host_pin", "") ?: ""
        val exp = prefs.getLong("remote_host_pin_expires_ms", 0L)
        return pin to exp
    }

    fun saveSavedRemoteDevices(devices: List<SavedRemoteDevice>) {
        val arr = JSONArray()
        devices.take(10).forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.streamId)
                    .put("label", d.label.take(48))
                    .put("ts", d.lastUsedMs),
            )
        }
        prefs.edit().putString("saved_remote_devices", arr.toString()).apply()
    }

    fun loadSavedRemoteDevices(): List<SavedRemoteDevice> {
        val raw = prefs.getString("saved_remote_devices", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    if (id.length in 16..64) {
                        add(
                            SavedRemoteDevice(
                                streamId = id,
                                label = o.optString("label", "JK BMS").ifBlank { "JK BMS" },
                                lastUsedMs = o.optLong("ts", 0L),
                            ),
                        )
                    }
                }
            }.sortedByDescending { it.lastUsedMs }.take(10)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveSettings(s: BmsSettings) {
        val o = JSONObject().apply {
            put("cellCount", s.cellCount); put("capacityAh", s.capacityAh)
            put("ovp", s.ovp); put("ovpr", s.ovpr); put("rcv", s.rcv); put("soc100", s.soc100)
            put("uvp", s.uvp); put("uvpr", s.uvpr); put("soc0", s.soc0); put("pwroff", s.pwroff)
            put("rfv", s.rfv); put("rcvH", s.rcvH); put("balDelta", s.balDelta)
            put("topBal", s.topBal); put("balMaxA", s.balMaxA)
            put("maxChargeA", s.maxChargeA); put("maxDischargeA", s.maxDischargeA)
            put("chgOtp", s.chgOtp); put("chgOtpr", s.chgOtpr); put("chgUtp", s.chgUtp); put("chgUtpr", s.chgUtpr)
            put("dsgOtp", s.dsgOtp); put("dsgOtpr", s.dsgOtpr); put("cmosOtp", s.cmosOtp)
            put("scpUs", s.scpUs); put("scprS", s.scprS); put("canProto", s.canProto)
            put("layout", s.layout); put("flipCurrent", s.flipCurrent); put("irStepA", s.irStepA)
            put("driftWarnMv", s.driftWarnMv); put("driftCritMv", s.driftCritMv)
            put("lowSocPct", s.lowSocPct); put("highTempC", s.highTempC)
        }
        prefs.edit().putString("settings", o.toString()).apply()
    }

    fun loadSettings(): BmsSettings {
        val raw = prefs.getString("settings", null) ?: return BmsSettings()
        return try {
            val o = JSONObject(raw)
            val d = BmsSettings()
            BmsSettings(
                cellCount = o.optInt("cellCount", d.cellCount).coerceIn(1, 32),
                capacityAh = o.optDouble("capacityAh", d.capacityAh),
                ovp = o.optDouble("ovp", d.ovp),
                ovpr = o.optDouble("ovpr", d.ovpr),
                rcv = o.optDouble("rcv", d.rcv),
                soc100 = o.optDouble("soc100", d.soc100),
                uvp = o.optDouble("uvp", d.uvp),
                uvpr = o.optDouble("uvpr", d.uvpr),
                soc0 = o.optDouble("soc0", d.soc0),
                pwroff = o.optDouble("pwroff", d.pwroff),
                rfv = o.optDouble("rfv", d.rfv),
                rcvH = o.optDouble("rcvH", d.rcvH),
                balDelta = o.optDouble("balDelta", d.balDelta),
                topBal = o.optDouble("topBal", d.topBal),
                balMaxA = o.optDouble("balMaxA", d.balMaxA),
                maxChargeA = o.optDouble("maxChargeA", d.maxChargeA),
                maxDischargeA = o.optDouble("maxDischargeA", d.maxDischargeA),
                chgOtp = o.optDouble("chgOtp", d.chgOtp),
                chgOtpr = o.optDouble("chgOtpr", d.chgOtpr),
                chgUtp = o.optDouble("chgUtp", d.chgUtp),
                chgUtpr = o.optDouble("chgUtpr", d.chgUtpr),
                dsgOtp = o.optDouble("dsgOtp", d.dsgOtp),
                dsgOtpr = o.optDouble("dsgOtpr", d.dsgOtpr),
                cmosOtp = o.optDouble("cmosOtp", d.cmosOtp),
                scpUs = o.optInt("scpUs", d.scpUs),
                scprS = o.optInt("scprS", d.scprS),
                canProto = o.optString("canProto", d.canProto),
                layout = o.optString("layout", d.layout),
                flipCurrent = o.optBoolean("flipCurrent", d.flipCurrent),
                irStepA = o.optDouble("irStepA", d.irStepA),
                driftWarnMv = o.optDouble("driftWarnMv", d.driftWarnMv),
                driftCritMv = o.optDouble("driftCritMv", d.driftCritMv),
                lowSocPct = o.optInt("lowSocPct", d.lowSocPct).coerceIn(1, 50),
                highTempC = o.optDouble("highTempC", d.highTempC),
            )
        } catch (_: Throwable) { BmsSettings() }
    }

    fun saveNotify(n: NotifySettings) {
        val o = JSONObject().apply {
            put("mode", n.mode); put("phone", n.phone); put("callMeBotKey", n.callMeBotKey)
            put("tgToken", n.tgToken); put("tgChatId", n.tgChatId)
            put("proxyPreset", n.proxyPreset); put("tgProxyUrl", n.tgProxyUrl)
            put("intervalMin", n.intervalMin); put("systemNotify", n.systemNotify)
            put("soundAlert", n.soundAlert)
        }
        prefs.edit().putString("notify", o.toString()).apply()
    }

    fun loadNotify(): NotifySettings {
        val raw = prefs.getString("notify", null) ?: return NotifySettings()
        return try {
            val o = JSONObject(raw)
            val d = NotifySettings()
            NotifySettings(
                mode = o.optString("mode", d.mode),
                phone = o.optString("phone", d.phone),
                callMeBotKey = o.optString("callMeBotKey", d.callMeBotKey),
                tgToken = o.optString("tgToken", d.tgToken),
                tgChatId = o.optString("tgChatId", d.tgChatId),
                proxyPreset = o.optString("proxyPreset", d.proxyPreset),
                tgProxyUrl = o.optString("tgProxyUrl", d.tgProxyUrl),
                intervalMin = o.optInt("intervalMin", d.intervalMin).coerceAtLeast(1),
                systemNotify = o.optBoolean("systemNotify", d.systemNotify),
                soundAlert = o.optBoolean("soundAlert", d.soundAlert),
            )
        } catch (_: Throwable) { NotifySettings() }
    }

    fun saveIdentity(id: BatteryIdentity) {
        val o = JSONObject().apply {
            put("brand", id.brand); put("model", id.model); put("batch", id.batch)
            put("installDate", id.installDate); put("ratedCycles", id.ratedCycles)
        }
        prefs.edit().putString("identity", o.toString()).apply()
    }

    fun loadIdentity(): BatteryIdentity {
        val raw = prefs.getString("identity", null) ?: return BatteryIdentity()
        return try {
            val o = JSONObject(raw)
            BatteryIdentity(
                brand = o.optString("brand", ""),
                model = o.optString("model", ""),
                batch = o.optString("batch", ""),
                installDate = o.optString("installDate", ""),
                ratedCycles = o.optInt("ratedCycles", 6000).coerceAtLeast(500),
            )
        } catch (_: Throwable) { BatteryIdentity() }
    }

    fun saveDeviceInfo(info: BmsDeviceInfo) {
        val o = JSONObject().apply {
            put("vendor", info.vendor); put("hw", info.hw); put("sw", info.sw)
            put("pwron", info.powerOnCount); put("name", info.name)
            put("made", info.manufactured); put("serial", info.serial)
        }
        prefs.edit().putString("device_info", o.toString()).apply()
    }

    fun loadDeviceInfo(): BmsDeviceInfo? {
        val raw = prefs.getString("device_info", null) ?: return null
        return try {
            val o = JSONObject(raw)
            BmsDeviceInfo(
                vendor = o.optString("vendor"), hw = o.optString("hw"), sw = o.optString("sw"),
                powerOnCount = o.optLong("pwron"), name = o.optString("name"),
                manufactured = o.optString("made"), serial = o.optString("serial"),
            )
        } catch (_: Throwable) { null }
    }

    fun saveLiveSettings(ls: BmsLiveSettings) {
        val pairsArr = JSONArray()
        ls.rawPairs.forEach { (k, v) ->
            pairsArr.put(JSONArray().put(k).put(v))
        }
        val o = JSONObject().apply {
            put("ts", ls.receivedAtMs)
            put("layout", ls.layoutUsed)
            put("pairs", pairsArr)
        }
        prefs.edit().putString("live_settings_01", o.toString()).apply()
    }

    fun loadLiveSettings(): BmsLiveSettings? {
        val raw = prefs.getString("live_settings_01", null) ?: return null
        return try {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("pairs") ?: JSONArray()
            val pairs = buildList {
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONArray(i) ?: continue
                    if (p.length() >= 2) add(p.optString(0) to p.optString(1))
                }
            }
            BmsLiveSettings(
                receivedAtMs = o.optLong("ts", 0L),
                layoutUsed = o.optString("layout", "32"),
                rawPairs = pairs,
            )
        } catch (_: Throwable) { null }
    }

    fun saveLifetime(l: LifetimeStats) {
        val o = JSONObject().apply {
            put("conn", l.connSec); put("chg", l.chgSec); put("dis", l.disSec); put("idle", l.idleSec)
            put("ahIn", l.ahIn); put("ahOut", l.ahOut); put("whIn", l.whIn); put("whOut", l.whOut)
            put("first", l.firstMs)
        }
        prefs.edit().putString("lifetime", o.toString()).apply()
    }

    fun loadLifetime(): LifetimeStats {
        val raw = prefs.getString("lifetime", null) ?: return LifetimeStats()
        return try {
            val o = JSONObject(raw)
            LifetimeStats(
                connSec = o.optDouble("conn", 0.0), chgSec = o.optDouble("chg", 0.0),
                disSec = o.optDouble("dis", 0.0), idleSec = o.optDouble("idle", 0.0),
                ahIn = o.optDouble("ahIn", 0.0), ahOut = o.optDouble("ahOut", 0.0),
                whIn = o.optDouble("whIn", 0.0), whOut = o.optDouble("whOut", 0.0),
                firstMs = o.optLong("first", 0L),
            )
        } catch (_: Throwable) { LifetimeStats() }
    }

    fun saveActual(a: ActualEngineState) {
        val o = JSONObject().apply {
            put("init", a.init); put("socPct", a.socPct ?: JSONObject.NULL)
            put("remAh", a.remAh ?: JSONObject.NULL); put("capEstAh", a.capEstAh)
            put("ahIn", a.ahIn); put("ahOut", a.ahOut); put("whIn", a.whIn); put("whOut", a.whOut)
            put("netAh", a.netAh); put("netWh", a.netWh); put("lastMs", a.lastMs)
            put("lastI", a.lastI); put("lastV", a.lastV); put("samples", a.samples)
            put("restSec", a.restSec); put("ocvSocPct", a.ocvSocPct ?: JSONObject.NULL)
            put("driftVsBmsPct", a.driftVsBmsPct ?: JSONObject.NULL)
            put("status", a.status); put("lastCalLabel", a.lastCalLabel)
        }
        prefs.edit().putString("actual", o.toString()).apply()
    }

    fun loadActual(defaultCap: Double): ActualEngineState {
        val raw = prefs.getString("actual", null) ?: return ActualEngineState(capEstAh = defaultCap)
        return try {
            val o = JSONObject(raw)
            ActualEngineState(
                init = o.optBoolean("init", false),
                socPct = if (o.isNull("socPct")) null else o.optDouble("socPct"),
                remAh = if (o.isNull("remAh")) null else o.optDouble("remAh"),
                capEstAh = o.optDouble("capEstAh", defaultCap),
                ahIn = o.optDouble("ahIn", 0.0), ahOut = o.optDouble("ahOut", 0.0),
                whIn = o.optDouble("whIn", 0.0), whOut = o.optDouble("whOut", 0.0),
                netAh = o.optDouble("netAh", 0.0), netWh = o.optDouble("netWh", 0.0),
                lastMs = o.optLong("lastMs", 0L), lastI = o.optDouble("lastI", 0.0),
                lastV = o.optDouble("lastV", 0.0), samples = o.optInt("samples", 0),
                restSec = o.optDouble("restSec", 0.0),
                ocvSocPct = if (o.isNull("ocvSocPct")) null else o.optDouble("ocvSocPct"),
                driftVsBmsPct = if (o.isNull("driftVsBmsPct")) null else o.optDouble("driftVsBmsPct"),
                status = o.optString("status", "Waiting for BMS telemetry"),
                lastCalLabel = o.optString("lastCalLabel", "Not anchored yet"),
            )
        } catch (_: Throwable) { ActualEngineState(capEstAh = defaultCap) }
    }

    fun saveDays(days: Map<String, DayRecord>) {
        val root = JSONObject()
        days.forEach { (k, d) ->
            root.put(k, JSONObject().apply {
                put("n", d.n); put("ai", d.ai); put("ao", d.ao); put("wi", d.wi); put("wo", d.wo)
                put("sp", d.sp); put("hi", d.hi); put("lo", d.lo); put("pk", d.pk)
                put("tm", d.tm); put("jump", d.jump); put("irMax", d.irMax)
            })
        }
        prefs.edit().putString("days", root.toString()).apply()
    }

    fun saveCellDriftSec(map: Map<Int, Double>) {
        val o = JSONObject()
        map.forEach { (idx, sec) ->
            if (sec > 0.0) o.put(idx.toString(), sec)
        }
        prefs.edit().putString("cell_drift_sec", o.toString()).apply()
    }

    fun loadCellDriftSec(): Map<Int, Double> {
        val raw = prefs.getString("cell_drift_sec", null) ?: return emptyMap()
        return try {
            val o = JSONObject(raw)
            val map = mutableMapOf<Int, Double>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val idx = k.toIntOrNull() ?: continue
                val sec = o.optDouble(k, 0.0)
                if (sec > 0.0 && sec.isFinite()) map[idx] = sec
            }
            map
        } catch (_: Throwable) { emptyMap() }
    }

    fun loadDays(): Map<String, DayRecord> {
        val raw = prefs.getString("days", null) ?: return emptyMap()
        return try {
            val root = JSONObject(raw)
            val map = mutableMapOf<String, DayRecord>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = root.getJSONObject(k)
                map[k] = DayRecord(
                    n = o.optInt("n"), ai = o.optDouble("ai"), ao = o.optDouble("ao"),
                    wi = o.optDouble("wi"), wo = o.optDouble("wo"), sp = o.optDouble("sp"),
                    hi = o.optDouble("hi"), lo = o.optDouble("lo", 9.0), pk = o.optDouble("pk"),
                    tm = o.optDouble("tm"), jump = o.optInt("jump"), irMax = o.optDouble("irMax"),
                )
            }
            map
        } catch (_: Throwable) { emptyMap() }
    }

    fun saveIrDays(ir: Map<String, IrDayRecord>) {
        val root = JSONObject()
        ir.forEach { (k, rec) ->
            val arr = JSONArray()
            rec.samples.forEach { s ->
                val inner = JSONArray()
                s.forEach { inner.put(it) }
                arr.put(inner)
            }
            root.put(k, JSONObject().put("n", rec.n).put("s", arr))
        }
        prefs.edit().putString("ir_days", root.toString()).apply()
    }

    fun loadIrDays(): Map<String, IrDayRecord> {
        val raw = prefs.getString("ir_days", null) ?: return emptyMap()
        return try {
            val root = JSONObject(raw)
            val map = mutableMapOf<String, IrDayRecord>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = root.getJSONObject(k)
                val arr = o.optJSONArray("s") ?: JSONArray()
                val samples = List(arr.length()) { i ->
                    val inner = arr.getJSONArray(i)
                    List(inner.length()) { j -> inner.getDouble(j) }
                }
                map[k] = IrDayRecord(o.optInt("n"), samples)
            }
            map
        } catch (_: Throwable) { emptyMap() }
    }

    fun saveCapTests(list: List<CapacityTestRecord>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("t", it.timestampMs).put("ah", it.ah).put("T", it.avgTempC).put("I", it.avgCurrentA))
        }
        prefs.edit().putString("cap_tests", arr.toString()).apply()
    }

    fun loadCapTests(): List<CapacityTestRecord> {
        val raw = prefs.getString("cap_tests", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                CapacityTestRecord(o.optLong("t"), o.optDouble("ah"), o.optDouble("T"), o.optDouble("I"))
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun saveTcapHist(list: List<TcapSample>) {
        val arr = JSONArray()
        list.takeLast(600).forEach {
            arr.put(JSONObject().put("t", it.timestampMs).put("c", it.tcapAh).put("v", it.packV))
        }
        prefs.edit().putString("tcap_hist", arr.toString()).apply()
    }

    fun loadTcapHist(): List<TcapSample> {
        val raw = prefs.getString("tcap_hist", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                TcapSample(o.optLong("t"), o.optDouble("c"), o.optDouble("v"))
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun saveAlerts(list: List<AlertRecord>) {
        val arr = JSONArray()
        list.take(100).forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id).put("t", it.timestampMs)
                    .put("sev", it.severity.name).put("title", it.title)
                    .put("detail", it.detail).put("ack", it.acknowledged),
            )
        }
        prefs.edit().putString("alerts", arr.toString()).apply()
    }

    fun loadAlerts(): List<AlertRecord> {
        val raw = prefs.getString("alerts", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val sev = try { Severity.valueOf(o.optString("sev", "OK")) } catch (_: Throwable) { Severity.OK }
                AlertRecord(
                    id = o.optString("id", "$i"),
                    timestampMs = o.optLong("t"),
                    severity = sev,
                    title = o.optString("title"),
                    detail = o.optString("detail"),
                    acknowledged = o.optBoolean("ack", false),
                )
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun saveLogSamples(list: List<LogSample>) {
        val arr = JSONArray()
        list.takeLast(1500).forEach { s ->
            val row = JSONArray().apply {
                put(s.epochSec); put(s.packV); put(s.currentA); put(s.socPct); put(s.remAh); put(s.temp1C)
                s.cells.forEach { put(it) }
            }
            arr.put(row)
        }
        prefs.edit().putString("log_samples", arr.toString()).apply()
    }

    fun loadLogSamples(): List<LogSample> {
        val raw = prefs.getString("log_samples", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val r = arr.getJSONArray(i)
                val cells = if (r.length() > 6) List(r.length() - 6) { j -> r.getDouble(6 + j) } else emptyList()
                LogSample(
                    epochSec = r.getLong(0), packV = r.getDouble(1), currentA = r.getDouble(2),
                    socPct = r.getInt(3), remAh = r.getDouble(4), temp1C = r.getDouble(5), cells = cells,
                )
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun saveSnapshot(r: BmsReading, pwrHist: List<Double>, rawHex: String) {
        val cellsArr = JSONArray().apply { r.cells.forEach { put(it) } }
        val wireArr = JSONArray().apply { r.wireResMohm.forEach { put(it) } }
        val pwrArr = JSONArray().apply { pwrHist.takeLast(90).forEach { put(it) } }
        val o = JSONObject().apply {
            put("t", r.timestampMs); put("cells", cellsArr); put("sum", r.cellSumV); put("pv", r.packV)
            put("cur", r.currentA); put("soc", r.socPct); put("rem", r.remAh); put("nom", r.nomAh)
            put("t1", r.temp1C); put("t2", r.temp2C); put("tmos", r.tempMosC); put("bal", r.balanceA)
            put("cyc", r.cycles); put("run", r.runtimeSec); put("chg", r.chargeOn); put("dis", r.dischargeOn)
            put("balAct", r.balanceActive); put("tcap", r.totalCapAh); put("soh", r.sohPct)
            put("err", r.errorMask); put("wire", wireArr); put("hi", r.highV); put("lo", r.lowV)
            put("hiI", r.highIndex); put("loI", r.lowIndex); put("sp", r.spreadMv)
            put("bad", r.layoutMismatch); put("layout", r.layoutUsed)
            put("err32", r.errorMask32); put("balActMode", r.balAction)
            put("prechg", r.prechargeOn); put("uAlarm", r.userAlarmMask)
            put("docpRel", r.docpReleaseSec); put("dscpRel", r.dscpReleaseSec)
            put("cocpRel", r.cocpReleaseSec); put("cscpRel", r.cscpReleaseSec)
            put("wireWarn", r.wireResWarnMask); put("enMask", r.enabledCellsMask)
            put("rawSz", r.rawFrameSize)
            put("pwrHist", pwrArr); put("rawHex", rawHex)
        }
        prefs.edit().putString("last_snapshot", o.toString()).apply()
    }

    fun loadSnapshot(): Triple<BmsReading, List<Double>, String>? {
        val raw = prefs.getString("last_snapshot", null) ?: return null
        return try {
            val o = JSONObject(raw)
            val cArr = o.getJSONArray("cells")
            val cells = List(cArr.length()) { cArr.getDouble(it) }
            val wArr = o.optJSONArray("wire") ?: JSONArray()
            val wire = List(wArr.length()) { wArr.getInt(it) }
            val pArr = o.optJSONArray("pwrHist") ?: JSONArray()
            val pwr = List(pArr.length()) { pArr.getDouble(it) }
            val r = BmsReading(
                timestampMs = o.optLong("t"), cells = cells, cellSumV = o.optDouble("sum"),
                packV = o.optDouble("pv"), currentA = o.optDouble("cur"), socPct = o.optInt("soc"),
                remAh = o.optDouble("rem"), nomAh = o.optDouble("nom"), temp1C = o.optDouble("t1"),
                temp2C = o.optDouble("t2"), tempMosC = o.optDouble("tmos"), balanceA = o.optDouble("bal"),
                cycles = o.optLong("cyc"), runtimeSec = o.optLong("run"),
                chargeOn = o.optBoolean("chg"), dischargeOn = o.optBoolean("dis"),
                balanceActive = o.optBoolean("balAct"), totalCapAh = o.optDouble("tcap"),
                sohPct = o.optInt("soh"), errorMask = o.optInt("err"), wireResMohm = wire,
                highV = o.optDouble("hi"), lowV = o.optDouble("lo"), highIndex = o.optInt("hiI"),
                lowIndex = o.optInt("loI"), spreadMv = o.optDouble("sp"),
                layoutMismatch = o.optBoolean("bad"), layoutUsed = o.optString("layout", "32"),
                errorMask32 = o.optLong("err32", 0L),
                balAction = o.optInt("balActMode", 0),
                prechargeOn = o.optBoolean("prechg", false),
                userAlarmMask = o.optInt("uAlarm", 0),
                docpReleaseSec = o.optInt("docpRel", 0),
                dscpReleaseSec = o.optInt("dscpRel", 0),
                cocpReleaseSec = o.optInt("cocpRel", 0),
                cscpReleaseSec = o.optInt("cscpRel", 0),
                wireResWarnMask = o.optLong("wireWarn", 0L),
                enabledCellsMask = o.optLong("enMask", 0L),
                rawFrameSize = o.optInt("rawSz", 300),
            )
            Triple(r, pwr, o.optString("rawHex", ""))
        } catch (_: Throwable) { null }
    }

    fun exportCsv(samples: List<LogSample>, cellCount: Int): String {
        val df = SimpleDateFormat("yyyy-MM-dd,HH:mm:ss", Locale.US)
        val isoDf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val n = cellCount.coerceAtLeast(1)
        val cellHeaders = (1..n).joinToString(",") { "Cell_${String.format(Locale.US, "%02d", it)}_V" }
        val header = "Date,Time,ISO_Timestamp,Unix_s,Pack_V,Current_A,Power_W,Mode,BMS_SOC_Pct,BMS_Rem_Ah,Temp_C,Cell_Min_V,Cell_Max_V,Cell_Avg_V,Spread_mV,High_Cell,Low_Cell,$cellHeaders"
        // UTF-8 BOM so Microsoft Excel detects UTF-8 and splits columns cleanly
        val sb = StringBuilder("\uFEFF").append(header).append("\r\n")
        samples.forEach { s ->
            val d = Date(s.epochSec * 1000L)
            val pwr = s.packV * s.currentA
            val mode = when {
                s.currentA > 0.3 -> "Charge"
                s.currentA < -0.3 -> "Discharge"
                else -> "Idle"
            }
            val valid = s.cells.filter { it > 0.0 }
            val minV = valid.minOrNull() ?: 0.0
            val maxV = valid.maxOrNull() ?: 0.0
            val avgV = if (valid.isNotEmpty()) valid.average() else 0.0
            val spreadMv = (maxV - minV) * 1000.0
            val hiIdx = if (valid.isNotEmpty()) s.cells.indexOf(maxV) + 1 else 0
            val loIdx = if (valid.isNotEmpty()) s.cells.indexOf(minV) + 1 else 0
            sb.append(df.format(d))
                .append(',').append(isoDf.format(d))
                .append(',').append(s.epochSec)
                .append(',').append(JkProtocol.fmt(s.packV, 2))
                .append(',').append(JkProtocol.fmt(s.currentA, 2))
                .append(',').append(JkProtocol.fmt(pwr, 1))
                .append(',').append(mode)
                .append(',').append(s.socPct)
                .append(',').append(JkProtocol.fmt(s.remAh, 1))
                .append(',').append(JkProtocol.fmt(s.temp1C, 1))
                .append(',').append(JkProtocol.fmt(minV, 3))
                .append(',').append(JkProtocol.fmt(maxV, 3))
                .append(',').append(JkProtocol.fmt(avgV, 3))
                .append(',').append(JkProtocol.fmt(spreadMv, 1))
                .append(',').append(if (hiIdx > 0) "C$hiIdx" else "")
                .append(',').append(if (loIdx > 0) "C$loIdx" else "")
            for (idx in 0 until n) {
                val cv = s.cells.getOrNull(idx)
                sb.append(',').append(if (cv != null) JkProtocol.fmt(cv, 3) else "")
            }
            sb.append("\r\n")
        }
        return sb.toString()
    }

    fun saveHourlySamples(samples: List<HourlySample>) {
        val arr = JSONArray()
        samples.takeLast(1500).forEach { s ->
            arr.put(
                JSONArray().apply {
                    put(s.timestampMs)
                    put(s.socPct)
                    put(s.packV)
                    put(s.currentA)
                    put(s.powerW)
                    put(s.spreadMv)
                    put(s.highIndex)
                    put(s.lowIndex)
                    put(s.driftedCellIdx)
                    put(s.driftedMv)
                    put(s.tempMaxC)
                    put(s.onBatterySec)
                    put(s.ahUsed)
                    put(s.whUsed)
                    put(s.ahCharged)
                    put(s.whCharged)
                    put(s.peakLoadW)
                },
            )
        }
        prefs.edit().putString("hourly_samples_24h", arr.toString()).apply()
    }

    fun loadHourlySamples(): List<HourlySample> {
        val raw = prefs.getString("hourly_samples_24h", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONArray(i) ?: continue
                    if (r.length() < 11) continue
                    add(
                        HourlySample(
                            timestampMs = r.optLong(0),
                            socPct = r.optInt(1),
                            packV = r.optDouble(2),
                            currentA = r.optDouble(3),
                            powerW = r.optDouble(4),
                            spreadMv = r.optDouble(5),
                            highIndex = r.optInt(6, -1),
                            lowIndex = r.optInt(7, -1),
                            driftedCellIdx = r.optInt(8, -1),
                            driftedMv = r.optDouble(9),
                            tempMaxC = r.optDouble(10),
                            onBatterySec = r.optDouble(11, 0.0),
                            ahUsed = r.optDouble(12, 0.0),
                            whUsed = r.optDouble(13, 0.0),
                            ahCharged = r.optDouble(14, 0.0),
                            whCharged = r.optDouble(15, 0.0),
                            peakLoadW = r.optDouble(16, 0.0),
                        ),
                    )
                }
            }.takeLast(1500)
        } catch (_: Throwable) { emptyList() }
    }

    private fun hourlyRecordToJson(rec: HourlyRecord): JSONObject {
        val cellsArr = JSONArray().apply { rec.endCells.forEach { put(it) } }
        return JSONObject().apply {
            put("hs", rec.hourStartMs)
            put("he", rec.hourEndMs)
            put("done", rec.completed)
            put("fs", rec.firstSampleMs)
            put("ls", rec.lastSampleMs)
            put("ah", rec.ahUsed)
            put("wh", rec.whUsed)
            put("pct", rec.usedPct)
            put("onS", rec.onBatterySec)
            put("offS", rec.idleOrOffSec)
            put("pkW", rec.peakLoadW)
            put("mnW", rec.minLoadW)
            put("pkA", rec.peakLoadA)
            put("ads", rec.activeDisSamples)
            put("wSum", rec.loadWSum)
            put("aSum", rec.loadASum)
            put("sPV", rec.startPackV)
            put("ePV", rec.endPackV)
            put("mPV", rec.minPackV)
            put("sSoc", rec.startSocPct)
            put("eSoc", rec.endSocPct)
            put("mSp", rec.maxSpreadMv)
            put("sHi", rec.spreadHighCellIdx)
            put("sLo", rec.spreadLowCellIdx)
            put("sHiV", rec.spreadHighV)
            put("sLoV", rec.spreadLowV)
            put("dIdx", rec.mostDriftedCellIdx)
            put("dMv", rec.maxDriftMv)
            put("eHi", rec.endHighCellIdx)
            put("eLo", rec.endLowCellIdx)
            put("eSp", rec.endSpreadMv)
            put("n", rec.sampleCount)
            put("eCells", cellsArr)
        }
    }

    private fun jsonToHourlyRecord(o: JSONObject): HourlyRecord? {
        val hs = o.optLong("hs", 0L)
        val he = o.optLong("he", 0L)
        if (hs <= 0L || he <= hs) return null
        val cArr = o.optJSONArray("eCells")
        val endCells = if (cArr != null) List(cArr.length()) { i -> cArr.optDouble(i, 0.0) } else emptyList()
        return HourlyRecord(
            hourStartMs = hs,
            hourEndMs = he,
            completed = o.optBoolean("done", false),
            firstSampleMs = o.optLong("fs", 0L),
            lastSampleMs = o.optLong("ls", 0L),
            ahUsed = o.optDouble("ah", 0.0),
            whUsed = o.optDouble("wh", 0.0),
            usedPct = o.optDouble("pct", 0.0),
            onBatterySec = o.optDouble("onS", 0.0),
            idleOrOffSec = o.optDouble("offS", 0.0),
            peakLoadW = o.optDouble("pkW", 0.0),
            minLoadW = o.optDouble("mnW", 0.0),
            peakLoadA = o.optDouble("pkA", 0.0),
            activeDisSamples = o.optInt("ads", 0),
            loadWSum = o.optDouble("wSum", 0.0),
            loadASum = o.optDouble("aSum", 0.0),
            startPackV = o.optDouble("sPV", 0.0),
            endPackV = o.optDouble("ePV", 0.0),
            minPackV = o.optDouble("mPV", 0.0),
            startSocPct = o.optInt("sSoc", 0),
            endSocPct = o.optInt("eSoc", 0),
            maxSpreadMv = o.optDouble("mSp", 0.0),
            spreadHighCellIdx = o.optInt("sHi", -1),
            spreadLowCellIdx = o.optInt("sLo", -1),
            spreadHighV = o.optDouble("sHiV", 0.0),
            spreadLowV = o.optDouble("sLoV", 0.0),
            mostDriftedCellIdx = o.optInt("dIdx", -1),
            maxDriftMv = o.optDouble("dMv", 0.0),
            endCells = endCells,
            endHighCellIdx = o.optInt("eHi", -1),
            endLowCellIdx = o.optInt("eLo", -1),
            endSpreadMv = o.optDouble("eSp", 0.0),
            sampleCount = o.optInt("n", 0),
        )
    }

    fun saveActiveHourRecord(rec: HourlyRecord?) {
        if (rec == null) {
            prefs.edit().remove("active_hour_record").apply()
        } else {
            prefs.edit().putString("active_hour_record", hourlyRecordToJson(rec).toString()).apply()
        }
    }

    fun loadActiveHourRecord(): HourlyRecord? {
        val raw = prefs.getString("active_hour_record", null) ?: return null
        return try {
            jsonToHourlyRecord(JSONObject(raw))
        } catch (_: Throwable) { null }
    }

    fun saveCompletedHourRecords(list: List<HourlyRecord>) {
        val arr = JSONArray()
        list.take(168).forEach { arr.put(hourlyRecordToJson(it)) }
        prefs.edit().putString("completed_hour_records", arr.toString()).apply()
    }

    fun loadCompletedHourRecords(): List<HourlyRecord> {
        val raw = prefs.getString("completed_hour_records", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    jsonToHourlyRecord(o)?.let { add(it) }
                }
            }.sortedByDescending { it.hourStartMs }.take(168)
        } catch (_: Throwable) { emptyList() }
    }

    fun exportHourlyRecordsCsv(active: HourlyRecord?, completed: List<HourlyRecord>): String {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val header = "Status,Hour_Start,Hour_End,Battery_Used_Pct,Battery_Used_kWh,Battery_Used_Wh,Battery_Used_Ah,Avg_Load_W,Peak_Load_W,Min_Load_W,Avg_Load_A,Peak_Load_A,On_Battery_Min,Idle_Or_Off_Min,Start_Pack_V,End_Pack_V,Min_Pack_V,Max_Spread_mV,Spread_High_Cell,Spread_Low_Cell,Most_Drifted_Cell,Max_Drift_mV,End_Low_V,End_High_V"
        val sb = StringBuilder("\uFEFF").append(header).append("\r\n")
        val rows = buildList {
            if (active != null && active.sampleCount > 0) add(active)
            addAll(completed)
        }
        rows.forEach { r ->
            val validEnd = r.endCells.filter { it > 0.0 }
            val endLowV = validEnd.minOrNull() ?: r.spreadLowV
            val endHighV = validEnd.maxOrNull() ?: r.spreadHighV
            val status = if (r.completed) "SAVED" else "LIVE"
            val hiCell = if (r.spreadHighCellIdx >= 0) "C${r.spreadHighCellIdx + 1}" else ""
            val loCell = if (r.spreadLowCellIdx >= 0) "C${r.spreadLowCellIdx + 1}" else ""
            val drCell = if (r.mostDriftedCellIdx >= 0) "C${r.mostDriftedCellIdx + 1}" else ""
            sb.append(status)
                .append(',').append(df.format(Date(r.hourStartMs)))
                .append(',').append(df.format(Date(r.hourEndMs)))
                .append(',').append(JkProtocol.fmt(r.usedPct, 2))
                .append(',').append(JkProtocol.fmt(r.kwhUsed, 3))
                .append(',').append(JkProtocol.fmt(r.whUsed, 1))
                .append(',').append(JkProtocol.fmt(r.ahUsed, 2))
                .append(',').append(JkProtocol.fmt(r.avgLoadW, 0))
                .append(',').append(JkProtocol.fmt(r.peakLoadW, 0))
                .append(',').append(JkProtocol.fmt(r.minLoadW, 0))
                .append(',').append(JkProtocol.fmt(r.avgLoadA, 2))
                .append(',').append(JkProtocol.fmt(r.peakLoadA, 2))
                .append(',').append(JkProtocol.fmt(r.onBatterySec / 60.0, 1))
                .append(',').append(JkProtocol.fmt(r.idleOrOffSec / 60.0, 1))
                .append(',').append(JkProtocol.fmt(r.startPackV, 2))
                .append(',').append(JkProtocol.fmt(r.endPackV, 2))
                .append(',').append(JkProtocol.fmt(r.minPackV, 2))
                .append(',').append(JkProtocol.fmt(r.maxSpreadMv, 1))
                .append(',').append(hiCell)
                .append(',').append(loCell)
                .append(',').append(drCell)
                .append(',').append(JkProtocol.fmt(r.maxDriftMv, 1))
                .append(',').append(if (endLowV > 0.0) JkProtocol.fmt(endLowV, 3) else "")
                .append(',').append(if (endHighV > 0.0) JkProtocol.fmt(endHighV, 3) else "")
                .append("\r\n")
        }
        return sb.toString()
    }

    fun exportBackupJson(state: BmsUiState): String {
        val root = JSONObject()
        root.put("exportedAt", System.currentTimeMillis())
        root.put("samples", state.logSamples.size)
        root.put("daysCount", state.days.size)
        root.put("completedHoursCount", state.completedHourRecords.size)
        val daysObj = JSONObject()
        state.days.forEach { (k, d) ->
            daysObj.put(k, JSONObject().put("ai", d.ai).put("ao", d.ao).put("wi", d.wi).put("wo", d.wo)
                .put("sp", d.sp).put("pk", d.pk).put("tm", d.tm).put("irMax", d.irMax))
        }
        root.put("days", daysObj)
        val capArr = JSONArray()
        state.capTests.forEach {
            capArr.put(JSONObject().put("t", it.timestampMs).put("ah", it.ah).put("T", it.avgTempC).put("I", it.avgCurrentA))
        }
        root.put("capacityTests", capArr)
        root.put("identity", JSONObject().put("brand", state.identity.brand).put("model", state.identity.model)
            .put("batch", state.identity.batch).put("date", state.identity.installDate).put("cycles", state.identity.ratedCycles))
        return root.toString(2)
    }
}
