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

val USAGE_STEPS = listOf(
    5, 10, 15, 20, 25, 30, 35, 40, 45, 50,
    55, 60, 65, 70, 75, 80, 85, 90, 95, 100,
)

data class ConsumptionBlock10(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val startSocPct: Int,
    val endSocPct: Int,
    val socDropPct: Int,
    val totalAh: Double,
    val totalWh: Double,
    val totalKwh: Double,
    val avgLoadW: Double,
    val peakLoadW: Double,
    val durationSec: Long,
    val loadOnBatterySec: Long = 0L,
    val minPackV: Double,
    val avgTempC: Double,
    val source: String = "Live",
)

data class Active10Window(
    val active: Boolean = false,
    val startTimeMs: Long = 0L,
    val startSocPct: Int = 0,
    val currentSocPct: Int = 0,
    val consumedAh: Double = 0.0,
    val consumedWh: Double = 0.0,
    val peakLoadW: Double = 0.0,
    val loadSumW: Double = 0.0,
    val loadSamples: Int = 0,
    val loadOnBatterySec: Double = 0.0,
    val isLoadActive: Boolean = false,
    val minPackV: Double = 0.0,
    val tempSumC: Double = 0.0,
    val lastSampleMs: Long = 0L,
    val source: String = "Live",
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
    val usage5Blocks: List<ConsumptionBlock10> = emptyList(),
    val active5Window: Active10Window = Active10Window(),
    val usage5NotifEnabled: Boolean = true,
    val usage10Blocks: List<ConsumptionBlock10> = emptyList(),
    val active10Window: Active10Window = Active10Window(),
    val usage10NotifEnabled: Boolean = true,
    val usageStepBlocks: Map<Int, List<ConsumptionBlock10>> = emptyMap(),
    val activeStepWindows: Map<Int, Active10Window> = emptyMap(),
    val usageStepNotifEnabled: Map<Int, Boolean> = mapOf(5 to true, 10 to true, 20 to true, 25 to true, 50 to true, 100 to true),
    val etaText: String = "Standby",
    val dcirMohm: Double? = null,
    val irEvents: Int = 0,
    val fullCycleDrawnAh: Double? = null,
    val sessionAhIn: Double = 0.0,
    val sessionAhOut: Double = 0.0,
    val powerHistory: List<Double> = emptyList(),
    val rawHex: String = "No 300-byte BMS frame received yet",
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
