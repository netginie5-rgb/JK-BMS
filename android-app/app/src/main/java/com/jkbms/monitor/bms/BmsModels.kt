package com.jkbms.monitor.bms

enum class Severity { OK, WARN, CRITICAL }

data class ChemPreset(
    val key: String,
    val label: String,
    val cellCount: Int,
    val ovp: Double,
    val uvp: Double,
)

val CHEM_PRESETS = listOf(
    ChemPreset("lfp16", "16S LiFePO4 (51.2V)", 16, 3.45, 3.19),
    ChemPreset("lfp8", "8S LiFePO4 (25.6V)", 8, 3.45, 3.19),
    ChemPreset("lfp4", "4S LiFePO4 (12.8V)", 4, 3.45, 3.19),
    ChemPreset("nmc14", "14S NMC (51.8V)", 14, 4.20, 3.10),
    ChemPreset("nmc20", "20S NMC (72.0V)", 20, 4.20, 3.10),
)

data class BmsSettings(
    val cellCount: Int = 16,
    val capacityAh: Double = 300.0,
    val ovp: Double = 3.45,
    val ovpr: Double = 3.36,
    val rcv: Double = 3.42,
    val soc100: Double = 3.40,
    val uvp: Double = 3.19,
    val uvpr: Double = 3.22,
    val soc0: Double = 3.21,
    val pwroff: Double = 3.15,
    val rfv: Double = 3.38,
    val rcvH: Double = 4.0,
    val balDelta: Double = 0.009,
    val topBal: Double = 3.30,
    val balMaxA: Double = 1.0,
    val maxChargeA: Double = 50.0,
    val maxDischargeA: Double = 80.0,
    val chgOtp: Double = 50.0,
    val chgOtpr: Double = 45.0,
    val chgUtp: Double = -10.0,
    val chgUtpr: Double = 0.0,
    val dsgOtp: Double = 50.0,
    val dsgOtpr: Double = 45.0,
    val cmosOtp: Double = 55.0,
    val scpUs: Int = 50,
    val scprS: Int = 500,
    val canProto: String = "002 - PYLON-low-voltage-V1.5",
    val layout: String = "auto", // auto | 32 | 24
    val flipCurrent: Boolean = false,
    val irStepA: Double = 20.0,
    val driftWarnMv: Double = 9.0,
    val driftCritMv: Double = 25.0,
    val lowSocPct: Int = 15,
    val highTempC: Double = 45.0,
)

data class NotifySettings(
    val mode: String = "none", // tg | both | wa | none
    val phone: String = "",
    val callMeBotKey: String = "",
    val tgToken: String = "",
    val tgChatId: String = "",
    val proxyPreset: String = "smart_pk", // smart_pk | custom_cf | corsproxy | allorigins | direct
    val tgProxyUrl: String = "",
    val intervalMin: Int = 30,
    val systemNotify: Boolean = true,
    val soundAlert: Boolean = true,
)

data class BatteryIdentity(
    val brand: String = "",
    val model: String = "",
    val batch: String = "",
    val installDate: String = "",
    val ratedCycles: Int = 6000,
)

data class BmsDeviceInfo(
    val vendor: String = "",
    val hw: String = "",
    val sw: String = "",
    val powerOnCount: Long = 0L,
    val name: String = "",
    val manufactured: String = "",
    val serial: String = "",
)

data class BmsLiveSettings(
    val receivedAtMs: Long = 0L,
    val layoutUsed: String = "32",
    val cellCount: Int? = null,
    val capacityAh: Double? = null,
    val smartSleepV: Double? = null,
    val uvpV: Double? = null,
    val uvprV: Double? = null,
    val ovpV: Double? = null,
    val ovprV: Double? = null,
    val balTriggerV: Double? = null,
    val soc100V: Double? = null,
    val soc0V: Double? = null,
    val rcvV: Double? = null,
    val rfvV: Double? = null,
    val powerOffV: Double? = null,
    val maxChargeA: Double? = null,
    val chgOcpDelayS: Int? = null,
    val chgOcprS: Int? = null,
    val maxDischargeA: Double? = null,
    val dsgOcpDelayS: Int? = null,
    val dsgOcprS: Int? = null,
    val scpRecoverS: Int? = null,
    val maxBalanceA: Double? = null,
    val chgOtpC: Double? = null,
    val chgOtprC: Double? = null,
    val dsgOtpC: Double? = null,
    val dsgOtprC: Double? = null,
    val chgUtpC: Double? = null,
    val chgUtprC: Double? = null,
    val mosOtpC: Double? = null,
    val mosOtprC: Double? = null,
    val startBalV: Double? = null,
    val chargeSwitch: Boolean? = null,
    val dischargeSwitch: Boolean? = null,
    val balanceSwitch: Boolean? = null,
    val scpDelayUs: Int? = null,
    val rawPairs: List<Pair<String, String>> = emptyList(),
)

data class BmsReading(
    val timestampMs: Long,
    val cells: List<Double>,
    val cellSumV: Double,
    val packV: Double,
    val currentA: Double,
    val socPct: Int,
    val remAh: Double,
    val nomAh: Double,
    val temp1C: Double,
    val temp2C: Double,
    val tempMosC: Double,
    val balanceA: Double,
    val cycles: Long,
    val runtimeSec: Long,
    val chargeOn: Boolean,
    val dischargeOn: Boolean,
    val balanceActive: Boolean,
    val totalCapAh: Double,
    val sohPct: Int,
    val errorMask: Int,
    val wireResMohm: List<Int>,
    val highV: Double,
    val lowV: Double,
    val highIndex: Int,
    val lowIndex: Int,
    val spreadMv: Double,
    val layoutMismatch: Boolean,
    val layoutUsed: String,
    // Extended firmware telemetry (JK02_32S / JK02_24S)
    val errorMask32: Long = 0L,
    val balAction: Int = 0, // 0=Off, 1=Charging, 2=Discharging
    val prechargeOn: Boolean = false,
    val userAlarmMask: Int = 0,
    val docpReleaseSec: Int = 0,
    val dscpReleaseSec: Int = 0,
    val cocpReleaseSec: Int = 0,
    val cscpReleaseSec: Int = 0,
    val wireResWarnMask: Long = 0L,
    val enabledCellsMask: Long = 0L,
    val rawFrameSize: Int = 300,
) {
    val powerW: Double get() = packV * currentA
    val avgCellV: Double get() = if (cells.isEmpty()) 0.0 else cellSumV / cells.size
    val maxTempC: Double get() = maxOf(temp1C, temp2C, tempMosC)
    val stateLabel: String
        get() = when {
            currentA > 0.5 -> "Charging"
            currentA < -0.5 -> "Discharging"
            else -> "Idle"
        }
    val balActionLabel: String
        get() = when (balAction) {
            1 -> "Charging"
            2 -> "Discharging"
            else -> if (balanceActive) "Active" else "Off"
        }
    val enabledCellsCount: Int
        get() = if (enabledCellsMask > 0L) java.lang.Long.bitCount(enabledCellsMask) else cells.size
    val wireWarnCells: List<Int>
        get() = if (wireResWarnMask == 0L) emptyList()
        else cells.indices.filter { (wireResWarnMask and (1L shl it)) != 0L }
}

data class CellStatus(
    val index: Int,
    val voltage: Double,
    val devMv: Double,
    val neighborMv: Double?,
    val cellIrMohm: Double?,
    val irRatio: Double,
    val severity: Severity,
    val label: String,
    val reasons: List<String>,
    val balRole: String,
    val rank: Int,
    val hiPct: Int,
    val loPct: Int,
)

data class DayRecord(
    val n: Int = 0,
    val ai: Double = 0.0,
    val ao: Double = 0.0,
    val wi: Double = 0.0,
    val wo: Double = 0.0,
    val sp: Double = 0.0,
    val hi: Double = 0.0,
    val lo: Double = 9.0,
    val pk: Double = 0.0,
    val tm: Double = 0.0,
    val jump: Int = 0,
    val irMax: Double = 0.0,
)

data class IrDayRecord(
    val n: Int = 0,
    val samples: List<List<Double>> = emptyList(),
)

data class CapacityTestRecord(
    val timestampMs: Long,
    val ah: Double,
    val avgTempC: Double,
    val avgCurrentA: Double,
)

data class TcapSample(
    val timestampMs: Long,
    val tcapAh: Double,
    val packV: Double,
)

data class LifetimeStats(
    val connSec: Double = 0.0,
    val chgSec: Double = 0.0,
    val disSec: Double = 0.0,
    val idleSec: Double = 0.0,
    val ahIn: Double = 0.0,
    val ahOut: Double = 0.0,
    val whIn: Double = 0.0,
    val whOut: Double = 0.0,
    val firstMs: Long = 0L,
)

data class ActualEngineState(
    val init: Boolean = false,
    val socPct: Double? = null,
    val remAh: Double? = null,
    val capEstAh: Double = 300.0,
    val ahIn: Double = 0.0,
    val ahOut: Double = 0.0,
    val whIn: Double = 0.0,
    val whOut: Double = 0.0,
    val netAh: Double = 0.0,
    val netWh: Double = 0.0,
    val lastMs: Long = 0L,
    val lastI: Double = 0.0,
    val lastV: Double = 0.0,
    val samples: Int = 0,
    val restSec: Double = 0.0,
    val ocvSocPct: Double? = null,
    val driftVsBmsPct: Double? = null,
    val status: String = "Waiting for BMS telemetry",
    val lastCalLabel: String = "Not anchored yet",
    val peukert: Double = 1.02,
    val coulombEff: Double = 0.99,
)

data class ProtectionWarning(
    val id: String,
    val code: String,
    val severity: Severity,
    val title: String,
    val detail: String,
)

data class AlertRecord(
    val id: String,
    val timestampMs: Long,
    val severity: Severity,
    val title: String,
    val detail: String,
    val acknowledged: Boolean = false,
)

data class Usage24h(
    val whOut24: Double = 0.0,
    val whIn24: Double = 0.0,
    val ahOut24: Double = 0.0,
    val ahIn24: Double = 0.0,
    val pts: Int = 0,
    val source: String = "log", // bms_tcap | log
    val spanHours: Double = 0.0,
)

data class LogSample(
    val epochSec: Long,
    val packV: Double,
    val currentA: Double,
    val socPct: Int,
    val remAh: Double,
    val temp1C: Double,
    val cells: List<Double>,
)

data class ScannedBms(
    val name: String,
    val address: String,
    val rssi: Int,
)

data class SavedRemoteDevice(
    val streamId: String,
    val label: String,
    val lastUsedMs: Long,
)

/**
 * Exact clock-hour battery usage record (e.g. 07:00 -> 08:00).
 * Captures discharge-only battery % drawn, load stats, on-battery vs idle duration,
 * and cell position snapshot during that hour.
 */
data class HourlyRecord(
    val hourStartMs: Long,
    val hourEndMs: Long,
    val completed: Boolean = false,
    val firstSampleMs: Long = 0L,
    val lastSampleMs: Long = 0L,
    val ahUsed: Double = 0.0,
    val whUsed: Double = 0.0,
    val usedPct: Double = 0.0, // strictly % drawn from battery during discharge (ahUsed / capacityAh * 100)
    val onBatterySec: Double = 0.0, // strictly runs only when load draws from battery (currentA < -0.15)
    val idleOrOffSec: Double = 0.0, // observed seconds inside this hour with 0 load or charging
    val peakLoadW: Double = 0.0,
    val minLoadW: Double = 0.0,
    val peakLoadA: Double = 0.0,
    val activeDisSamples: Int = 0,
    val loadWSum: Double = 0.0,
    val loadASum: Double = 0.0,
    val startPackV: Double = 0.0,
    val endPackV: Double = 0.0,
    val minPackV: Double = 0.0,
    val startSocPct: Int = 0,
    val endSocPct: Int = 0,
    val maxSpreadMv: Double = 0.0,
    val spreadHighCellIdx: Int = -1,
    val spreadLowCellIdx: Int = -1,
    val spreadHighV: Double = 0.0,
    val spreadLowV: Double = 0.0,
    val mostDriftedCellIdx: Int = -1,
    val maxDriftMv: Double = 0.0, // signed mV deviation from pack average
    val endCells: List<Double> = emptyList(),
    val endHighCellIdx: Int = -1,
    val endLowCellIdx: Int = -1,
    val endSpreadMv: Double = 0.0,
    val sampleCount: Int = 0,
) {
    val kwhUsed: Double get() = whUsed / 1000.0
    val avgLoadW: Double
        get() = when {
            onBatterySec >= 1.0 && whUsed > 0.0 -> whUsed / (onBatterySec / 3600.0)
            activeDisSamples > 0 -> loadWSum / activeDisSamples
            else -> 0.0
        }
    val avgLoadA: Double
        get() = when {
            onBatterySec >= 1.0 && ahUsed > 0.0 -> ahUsed / (onBatterySec / 3600.0)
            activeDisSamples > 0 -> loadASum / activeDisSamples
            else -> 0.0
        }
    val wallObservedSec: Double get() = onBatterySec + idleOrOffSec
}

/**
 * Legacy 1-minute sample retained for seamless one-time migration into clock-hour HourlyRecord history.
 */
data class HourlySample(
    val timestampMs: Long,
    val socPct: Int,
    val packV: Double,
    val currentA: Double,
    val powerW: Double,
    val spreadMv: Double,
    val highIndex: Int,
    val lowIndex: Int,
    val driftedCellIdx: Int,
    val driftedMv: Double, // signed mV from avg cell voltage
    val tempMaxC: Double,
    val onBatterySec: Double = 0.0,
    val ahUsed: Double = 0.0,
    val whUsed: Double = 0.0,
    val ahCharged: Double = 0.0,
    val whCharged: Double = 0.0,
    val peakLoadW: Double = 0.0,
)

data class BmsUiState(
    val connState: String = "Disconnected",
    val deviceName: String = "",
    val deviceAddress: String = "",
    val isScanning: Boolean = false,
    val scannedDevices: List<ScannedBms> = emptyList(),
    val reading: BmsReading? = null,
    val isSavedSnapshot: Boolean = false,
    val deviceInfo: BmsDeviceInfo? = null,
    val liveSettings: BmsLiveSettings? = null,
    val warnings: List<ProtectionWarning> = emptyList(),
    val severity: Severity = Severity.OK,
    val cells: List<CellStatus> = emptyList(),
    val cellDriftSec: Map<Int, Double> = emptyMap(),
    val alertHistory: List<AlertRecord> = emptyList(),
    val days: Map<String, DayRecord> = emptyMap(),
    val irDays: Map<String, IrDayRecord> = emptyMap(),
    val capTests: List<CapacityTestRecord> = emptyList(),
    val logSamples: List<LogSample> = emptyList(),
    val lifetime: LifetimeStats = LifetimeStats(),
    val actual: ActualEngineState = ActualEngineState(),
    val usage24h: Usage24h = Usage24h(),
    val activeHourRecord: HourlyRecord? = null,
    val completedHourRecords: List<HourlyRecord> = emptyList(),
    val hourlySamples: List<HourlySample> = emptyList(),
    val isLoadActiveNow: Boolean = false,
    val etaText: String = "Standby",
    val dcirMohm: Double? = null,
    val irEvents: Int = 0,
    val fullCycleDrawnAh: Double? = null,
    val sessionAhIn: Double = 0.0,
    val sessionAhOut: Double = 0.0,
    val powerHistory: List<Double> = emptyList(),
    val rawHex: String = "No 300-byte BMS frame received yet",
    val rawHexFrame01: String = "",
    val rawHexFrame03: String = "",
    val frame01Count: Long = 0L,
    val frame02Count: Long = 0L,
    val frame03Count: Long = 0L,
    val lastRxMs: Long = 0L,
    val lastRxAgeSec: Long = -1L,
    val framesOk: Long = 0L,
    val framesBad: Long = 0L,
    val negotiatedMtu: Int = 23,
    val reconnectAttempt: Int = 0,
    val remoteMode: String = "off", // off | host | viewer
    val remoteHostId: String = "",
    val remoteWatchId: String = "",
    val remotePin: String = "",
    val remotePinExpiresAtMs: Long = 0L,
    val remotePinStatus: String = "",
    val savedRemoteDevices: List<SavedRemoteDevice> = emptyList(),
    val remoteStatus: String = "Off",
    val remoteLastSyncMs: Long = 0L,
    val remoteHostPlatform: String = "",
    val remoteWarningSummary: String = "",
    val remoteIrSamples: Int = 0,
    val remoteCellIr: List<Double> = emptyList(),
    val remoteIntervalSec: Int = 2,
    val remoteSeq: Long = 0L,
    val remoteDiag: String = "",
    val remoteHourlyNotifEnabled: Boolean = true,
    val remoteLastHourlyNotifMs: Long = 0L,
    val settings: BmsSettings = BmsSettings(),
    val notify: NotifySettings = NotifySettings(),
    val identity: BatteryIdentity = BatteryIdentity(),
    val nextReportLabel: String = "Alerts off",
    val reportStatus: String = "Idle",
    val diagLines: List<String> = listOf("Proxy diagnostic log ready."),
    val statusNote: String = "Tap Scan BMS to pair your JK BMS (read-only).",
)

const val CF_WORKER_CODE = """export default {
  async fetch(request) {
    if (request.method === "OPTIONS") {
      return new Response(null, {
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type"
        }
      });
    }
    const url = new URL(request.url);
    url.hostname = "api.telegram.org";
    const resp = await fetch(url.toString(), {
      method: request.method,
      headers: { "Content-Type": "application/json" },
      body: request.method === "POST" ? await request.text() : undefined
    });
    return new Response(await resp.text(), {
      status: resp.status,
      headers: {
        "Content-Type": "application/json",
        "Access-Control-Allow-Origin": "*"
      }
    });
  }
};"""
