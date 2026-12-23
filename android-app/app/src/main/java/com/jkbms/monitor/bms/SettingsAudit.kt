package com.jkbms.monitor.bms

import java.util.Locale
import kotlin.math.abs

data class AuditSettingItem(
    val group: String,
    val label: String,
    val value: String,
)

data class SettingComparison(
    val key: String,
    val parameter: String,
    val jkValue: String,
    val epeverValue: String,
    val diff: String,
    val severity: Severity,
    val advice: String,
)

object SettingsAudit {
    const val CELLS = 16
    const val CAPACITY_AH = 300.0
    const val MODEL = "UC5542-1050P20C"

    private fun f(v: Double, d: Int = 2): String = String.format(Locale.US, "%.${d}f", v)
    private fun signed(v: Double, unit: String): String =
        "${if (v >= 0) "+" else ""}${f(v, 2)} $unit"

    fun comparisons(): List<SettingComparison> {
        val ovpPack = 3.450 * CELLS // 55.20
        val rcvPack = 3.420 * CELLS // 54.72
        val ovprPack = 3.360 * CELLS // 53.76
        val rfvPack = 3.380 * CELLS // 54.08
        val uvpPack = 3.190 * CELLS // 51.04
        val uvprPack = 3.220 * CELLS // 51.52
        val pwrOffPack = 3.15 * CELLS // 50.40

        return listOf(
            SettingComparison(
                "chg_limit", "Overvoltage / Chg Limit",
                "${f(ovpPack)}V (3.450/c)", "56.10V (3.506/c)", signed(56.10 - ovpPack, "V"),
                Severity.CRITICAL, "Inverter limit exceeds BMS OVP. Lower to ≤ 55.0 V.",
            ),
            SettingComparison(
                "ov_rec", "Overvoltage Recovery",
                "${f(ovprPack)}V (3.360/c)", "56.00V (3.500/c)", signed(56.00 - ovprPack, "V"),
                Severity.CRITICAL, "OV recovery is still above BMS OVP (55.20 V). Lower to ~53.6–54.4 V.",
            ),
            SettingComparison(
                "aux_off", "Aux Charge OFF",
                "${f(ovpPack)}V (OVP)", "56.00V", signed(56.00 - ovpPack, "V"),
                Severity.CRITICAL, "Aux turns off above BMS OVP. Lower to ~54.5 V.",
            ),
            SettingComparison(
                "bulk", "Bulk vs RCV",
                "${f(rcvPack)}V (3.420/c)", "54.60V (3.413/c)", signed(54.60 - rcvPack, "V"),
                Severity.OK, "Good match: just under BMS RCV.",
            ),
            SettingComparison(
                "float", "Float vs RFV",
                "${f(rfvPack)}V (3.380/c)", "54.00V (3.375/c)", signed(54.00 - rfvPack, "V"),
                Severity.OK, "Good match: right under BMS RFV.",
            ),
            SettingComparison(
                "lvd", "Low Volt Disconnect vs UVP",
                "${f(uvpPack)}V (3.190/c)", "50.80V (3.175/c)", signed(50.80 - uvpPack, "V"),
                Severity.CRITICAL, "Inverter LVD is below BMS UVP. Raise LVD to ≥ 51.4 V.",
            ),
            SettingComparison(
                "lvd_rec", "LVD Recovery vs UVPR",
                "${f(uvprPack)}V (3.220/c)", "51.00V (3.188/c)", signed(51.00 - uvprPack, "V"),
                Severity.CRITICAL, "Below BMS UVPR (51.52 V). Raise to ≥ 52.0 V.",
            ),
            SettingComparison(
                "uv_alarm", "UV Alarm vs PwrOff",
                "${f(pwrOffPack)}V (3.15/c)", "48.00V (3.000/c)", signed(48.00 - pwrOffPack, "V"),
                Severity.CRITICAL, "BMS powers off before UV alarm sounds. Raise to ~51.6 V.",
            ),
            SettingComparison(
                "uv_rec", "UV Recovery vs UVPR",
                "${f(uvprPack)}V (3.220/c)", "48.80V (3.050/c)", signed(48.80 - uvprPack, "V"),
                Severity.CRITICAL, "Raise UV recovery to ≥ 52.0 V.",
            ),
            SettingComparison(
                "dsg_limit_v", "Discharging Limit vs PwrOff",
                "${f(pwrOffPack)}V (PwrOff)", "40.70V (2.544/c)", signed(40.70 - pwrOffPack, "V"),
                Severity.CRITICAL, "40.7 V is far below BMS PwrOff (50.40 V). Raise to ~50.8 V.",
            ),
            SettingComparison(
                "aux_on", "Aux Charge ON vs UVP",
                "${f(uvpPack)}V (UVP)", "51.00V", signed(51.00 - uvpPack, "V"),
                Severity.WARN, "Borderline (0.04 V under UVP). Consider ~51.8 V.",
            ),
            SettingComparison(
                "max_chg_a", "Max Charge Current",
                "50.0 A", "40.0 A", "-10.0 A",
                Severity.OK, "Safe: 10 A below BMS limit.",
            ),
            SettingComparison(
                "max_dsg_a", "Max Discharge Current",
                "80.0 A", "100.0 A", "+20.0 A",
                Severity.CRITICAL, "Inverter allows 100 A vs BMS 80 A. Lower inverter limit to ≤ 80 A.",
            ),
            SettingComparison(
                "cap", "Battery Capacity",
                "300 Ah", "300 Ah", "0 Ah",
                Severity.OK, "Exact match.",
            ),
            SettingComparison(
                "type", "Chemistry & Series",
                "LFP 16S", "LFP16S", "Match",
                Severity.OK, "Exact match.",
            ),
            SettingComparison(
                "otp", "Over Temp / Recovery",
                "50.0 / 45.0 °C", "50.0 / 45.0 °C", "0.0 °C",
                Severity.OK, "Exact match.",
            ),
            SettingComparison(
                "chg_lt", "Charge Low Temp Limit",
                "-10.0 °C", "0.0 °C", "+10.0 °C",
                Severity.WARN, "Set BMS Charge UTP ≥ 0 °C to protect LiFePO4 cells.",
            ),
            SettingComparison(
                "dsg_lt", "Discharge Low Temp Limit",
                "-35.0 °C", "0.0 °C", "+35.0 °C",
                Severity.WARN, "Large gap between inverter (0 °C) and BMS (−35 °C).",
            ),
            SettingComparison(
                "access_mode", "Access / Control Mode",
                "CAN: 002 PYLON", "Indep. / SOC", "Open-loop",
                Severity.WARN, "SOC mode in Independent access drifts without BMS comms.",
            ),
            SettingComparison(
                "temp_comp", "Temp Compensation",
                "0 (LiFePO4)", "3 mV/°C/2V", "+3",
                Severity.WARN, "Lead-acid setting. Set to 0 for LiFePO4.",
            ),
            SettingComparison(
                "eq", "Equalize Charging",
                "Disabled (LFP)", "Disable (54.6V)", "Safe",
                Severity.OK, "Properly disabled for LiFePO4.",
            ),
            SettingComparison(
                "wire", "Con. Wire Res. (C1–C16)",
                "All 0.00 mΩ", "N/A", "Unset",
                Severity.WARN, "All 16 sense-wire values are 0.00 mΩ in JK BMS.",
            ),
        )
    }

    fun jkAllSettings(): List<AuditSettingItem> = listOf(
        AuditSettingItem("Control", "Charge / Discharge", "ON / ON"),
        AuditSettingItem("Control", "Emergency / Dis-Lim / GPS", "OFF / OFF / OFF"),
        AuditSettingItem("Control", "LCD Always", "ON"),
        AuditSettingItem("Core", "Cells / Capacity", "16S / 300 Ah"),
        AuditSettingItem("Balancer", "Active Balancer", "ON · 1.0 A"),
        AuditSettingItem("Balancer", "Delta / Top Bal.", "0.009 V / 3.30 V"),
        AuditSettingItem("Volt Prot.", "OVP / RCV / SOC-100%", "3.450 / 3.420 / 3.400 V"),
        AuditSettingItem("Volt Prot.", "OVPR / UVPR / SOC-0%", "3.360 / 3.220 / 3.210 V"),
        AuditSettingItem("Volt Prot.", "UVP / PwrOff", "3.190 / 3.15 V"),
        AuditSettingItem("Current", "Chg A / Delay / OCPR", "50.0 A / 5 s / 60 s"),
        AuditSettingItem("Current", "Dsg A / Delay / OCPR", "80.0 A / 10 s / 60 s"),
        AuditSettingItem("Current", "PreDsg / OCP2 / OCP3", "5 s / OFF / OFF"),
        AuditSettingItem("Temp", "Disable Bat. Temp", "OFF"),
        AuditSettingItem("Temp", "Chg OTP / OTPR", "50.0 / 45.0 °C"),
        AuditSettingItem("Temp", "Chg UTPR / UTP", "0.0 / -10.0 °C"),
        AuditSettingItem("Temp", "Dsg OTP / OTPR", "50.0 / 45.0 °C"),
        AuditSettingItem("Temp", "Dsg UTPR / UTP", "-30 / -35 °C"),
        AuditSettingItem("Temp", "CMOS OTP / OTPR", "55.0 / 50.0 °C"),
        AuditSettingItem("SCP/Heat", "SCP Delay / SCPR", "50 µs / 500 s"),
        AuditSettingItem("SCP/Heat", "Dsg Heat / Stop / Start", "OFF / 0 / -10 °C"),
        AuditSettingItem("Alarm", "Intermittent / Emerg.", "OFF / 30 min"),
        AuditSettingItem("Alarm", "LCD Buzzer (09 MOS)", "100 / 95"),
        AuditSettingItem("Alarm", "DRY1 (08) / DRY2 (OFF)", "60 / 50 | 0 / 0"),
        AuditSettingItem("Sleep", "Smart Sleep", "OFF · 3.100 V · 100 h"),
        AuditSettingItem("Comms", "Addr / Store Data", "0 / OFF (3600 s)"),
        AuditSettingItem("Comms", "User Data 1 / 2", "JK-BMS / JK-BMS"),
        AuditSettingItem("Comms", "CAN / UART1", "002 PYLON | 005 PYLON"),
        AuditSettingItem("Comms", "UART2 / UART3", "21 | 015 JK BMS"),
        AuditSettingItem("Charge", "Float Mode / RCV Time", "ON / 4.0 h"),
        AuditSettingItem("Charge", "Cell RFV / Re-Bulk SOC", "3.380 V / 1%"),
        AuditSettingItem("Factory", "Volt / Curr Calib.", "52.537 V / -30.54 A"),
        AuditSettingItem("Wire Res.", "Con. Wire Res. 01–16", "All 0.00 mΩ"),
    )

    fun epeverAllSettings(): List<AuditSettingItem> = listOf(
        AuditSettingItem("Battery", "Detection / Type", "Connected / LFP16S"),
        AuditSettingItem("Battery", "Access / Control", "Independent / SOC"),
        AuditSettingItem("Battery", "Max Chg / Dsg A", "40.0 A / 100.0 A"),
        AuditSettingItem("Battery", "Capacity", "300.0 Ah"),
        AuditSettingItem("Battery", "Boost / Equalize Time", "120 / 120 min"),
        AuditSettingItem("Battery", "Equalize / Data", "Disable / 28"),
        AuditSettingItem("Battery", "Temp Comp.", "3 mV/°C/2V"),
        AuditSettingItem("SOC", "Full Disc / Recv", "100% / 95%"),
        AuditSettingItem("SOC", "Under Energy Alm / Recv", "10% / 40%"),
        AuditSettingItem("SOC", "Low Energy Disc / Recv", "10% / 20%"),
        AuditSettingItem("SOC", "Utility Chg ON / OFF", "20% / 60%"),
        AuditSettingItem("Temp/Aux", "BAT Over Temp / Recv", "50.0 / 45.0 °C"),
        AuditSettingItem("Temp/Aux", "Chg / Dsg Low Temp", "0.0 / 0.0 °C"),
        AuditSettingItem("Temp/Aux", "Aux Chg OFF / ON", "56.0 V / 51.0 V"),
        AuditSettingItem("Temp/Aux", "Li-ion Protect", "Enable"),
        AuditSettingItem("Voltage", "Chg Voltage Limit", "56.1 V"),
        AuditSettingItem("Voltage", "Overvoltage Recv", "56.0 V"),
        AuditSettingItem("Voltage", "Equalize / Bulk", "54.6 V / 54.6 V"),
        AuditSettingItem("Voltage", "Float Charging", "54.0 V"),
        AuditSettingItem("Voltage", "Bulk Recv", "51.6 V"),
        AuditSettingItem("Voltage", "LVD / LVD Recv", "50.8 V / 51.0 V"),
        AuditSettingItem("Voltage", "UV Alarm / UV Recv", "48.0 V / 48.8 V"),
        AuditSettingItem("Voltage", "Discharging Limit", "40.7 V"),
    )

    // Keep kotlin.math.abs referenced cleanly for lint symmetry
    fun deltaMag(a: Double, b: Double): Double = abs(a - b)
}
