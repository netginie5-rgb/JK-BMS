export type AuditSeverity = 'ok' | 'warn' | 'critical';

export interface SettingItem {
  group: string;
  label: string;
  value: string;
  note?: string;
}

export interface SettingComparison {
  key: string;
  category: string;
  parameter: string;
  jkValue: string;
  epeverValue: string;
  diff: string;
  status: AuditSeverity;
  advice: string;
}

export interface JkBmsProfileSnapshot {
  capturedAt: string;
  cells: number;
  capacityAh: number;
  // Control
  chargeOn: boolean;
  dischargeOn: boolean;
  emergencyOn: boolean;
  disLimiterOn: boolean;
  gpsLockOn: boolean;
  lcdAlwaysOn: boolean;
  // Balancer
  balancerOn: boolean;
  balDeltaV: number;
  topBalV: number;
  maxBalA: number;
  // Voltage protection (per cell)
  ovpV: number;
  rcvV: number;
  soc100V: number;
  ovprV: number;
  uvprV: number;
  soc0V: number;
  uvpV: number;
  pwrOffV: number;
  // Current protection
  maxChgA: number;
  chgOcpDelayS: number;
  chgOcprS: number;
  maxDsgA: number;
  dsgOcpDelayS: number;
  dsgOcprS: number;
  preDsgS: number;
  dsgOcp2On: boolean;
  dsgOcp3On: boolean;
  // Temperature protection
  disableBatTemp: boolean;
  chgOtpC: number;
  chgOtprC: number;
  chgUtprC: number;
  chgUtpC: number;
  dsgOtpC: number;
  dsgOtprC: number;
  dsgUtprC: number;
  dsgUtpC: number;
  cmosOtpC: number;
  cmosOtprC: number;
  // SCP & heating
  scpDelayUs: number;
  scprTimeS: number;
  dsgHeatOn: boolean;
  heaterStopC: number;
  heaterStartC: number;
  // Alarm & emergency
  intermittentAlarm: boolean;
  lcdBuzzerTrigger: string;
  lcdBuzzerVal: number;
  lcdBuzzerRel: number;
  dry1Trigger: string;
  dry1Val: number;
  dry1Rel: number;
  dry2Trigger: string;
  dry2Val: number;
  dry2Rel: number;
  emergTimeMin: number;
  // Smart sleep
  smartSleepOn: boolean;
  smartSleepV: number;
  smartSleepH: number;
  // Data & comms
  deviceAddr: number;
  timedStoredData: boolean;
  dataStorePeriodS: number;
  userData1: string;
  userData2: string;
  canProto: string;
  uart1Proto: string;
  uart2Proto: string;
  uart3Proto: string;
  // Charge control
  floatModeOn: boolean;
  rcvTimeH: number;
  rfvV: number;
  reBulkSocPct: number;
  // Factory calibration
  voltCalV: number;
  currCalA: number;
  // Wire resistance
  wireResMohm: number[];
}

export interface EpeverProfileSnapshot {
  deviceName: string;
  model: string;
  capturedAt: string;
  // Battery Settings
  batteryDetection: string;
  batteryType: string;
  accessMode: string;
  chargeControlMode: string;
  maxChgA: number;
  maxDsgA: number;
  capacityAh: number;
  boostTimeMin: number;
  equalizeTimeMin: number;
  equalizeEnable: boolean;
  equalizeData: number;
  tempCompMvPerCPer2V: number;
  fullDiscSoc: number;
  fullDiscRecvSoc: number;
  underEnergyAlarmRecvSoc: number;
  underEnergyAlarmSoc: number;
  lowEnergyDiscRecvSoc: number;
  lowEnergyDiscSoc: number;
  utilityChgOnSoc: number;
  utilityChgOffSoc: number;
  batOverTempC: number;
  batOverTempRecC: number;
  chgLowTempLimitC: number;
  dsgLowTempLimitC: number;
  auxChgOffV: number;
  auxChgOnV: number;
  liIonProtect: boolean;
  // Battery Voltage Settings
  chgVoltLimitV: number;
  ovRecV: number;
  equalizeV: number;
  bulkV: number;
  floatV: number;
  bulkRecV: number;
  lvdRecV: number;
  uvRecV: number;
  uvAlarmV: number;
  lvdV: number;
  dischargingLimitV: number;
}

export const CAPTURED_JK_BMS: JkBmsProfileSnapshot = {
  capturedAt: '2026-12-23',
  cells: 16,
  capacityAh: 300,
  chargeOn: true,
  dischargeOn: true,
  emergencyOn: false,
  disLimiterOn: false,
  gpsLockOn: false,
  lcdAlwaysOn: true,
  balancerOn: true,
  balDeltaV: 0.009,
  topBalV: 3.3,
  maxBalA: 1.0,
  ovpV: 3.45,
  rcvV: 3.42,
  soc100V: 3.4,
  ovprV: 3.36,
  uvprV: 3.22,
  soc0V: 3.21,
  uvpV: 3.19,
  pwrOffV: 3.15,
  maxChgA: 50.0,
  chgOcpDelayS: 5,
  chgOcprS: 60,
  maxDsgA: 80.0,
  dsgOcpDelayS: 10,
  dsgOcprS: 60,
  preDsgS: 5,
  dsgOcp2On: false,
  dsgOcp3On: false,
  disableBatTemp: false,
  chgOtpC: 50.0,
  chgOtprC: 45.0,
  chgUtprC: 0.0,
  chgUtpC: -10.0,
  dsgOtpC: 50.0,
  dsgOtprC: 45.0,
  dsgUtprC: -30.0,
  dsgUtpC: -35.0,
  cmosOtpC: 55.0,
  cmosOtprC: 50.0,
  scpDelayUs: 50,
  scprTimeS: 500,
  dsgHeatOn: false,
  heaterStopC: 0,
  heaterStartC: -10,
  intermittentAlarm: false,
  lcdBuzzerTrigger: '09 - MOSFET O...',
  lcdBuzzerVal: 100,
  lcdBuzzerRel: 95,
  dry1Trigger: '08 - Battery ove...',
  dry1Val: 60,
  dry1Rel: 50,
  dry2Trigger: '00 - OFF',
  dry2Val: 0,
  dry2Rel: 0,
  emergTimeMin: 30,
  smartSleepOn: false,
  smartSleepV: 3.1,
  smartSleepH: 100,
  deviceAddr: 0,
  timedStoredData: false,
  dataStorePeriodS: 3600,
  userData1: 'JK-BMS',
  userData2: 'JK-BMS',
  canProto: '002 - PYLON-lo...',
  uart1Proto: '005 - PYLON_lo...',
  uart2Proto: '21',
  uart3Proto: '015 - JK BMS P...',
  floatModeOn: true,
  rcvTimeH: 4.0,
  rfvV: 3.38,
  reBulkSocPct: 1,
  voltCalV: 52.537,
  currCalA: -30.54,
  wireResMohm: Array(16).fill(0),
};

export const CAPTURED_EPEVER: EpeverProfileSnapshot = {
  deviceName: 'Netginie_1791093758757',
  model: 'UC5542-1050P20C',
  capturedAt: '2026-12-23',
  batteryDetection: 'Connected',
  batteryType: 'LFP16S',
  accessMode: 'Independent',
  chargeControlMode: 'SOC',
  maxChgA: 40.0,
  maxDsgA: 100.0,
  capacityAh: 300.0,
  boostTimeMin: 120,
  equalizeTimeMin: 120,
  equalizeEnable: false,
  equalizeData: 28,
  tempCompMvPerCPer2V: 3,
  fullDiscSoc: 100,
  fullDiscRecvSoc: 95,
  underEnergyAlarmRecvSoc: 40,
  underEnergyAlarmSoc: 10,
  lowEnergyDiscRecvSoc: 20,
  lowEnergyDiscSoc: 10,
  utilityChgOnSoc: 20,
  utilityChgOffSoc: 60,
  batOverTempC: 50.0,
  batOverTempRecC: 45.0,
  chgLowTempLimitC: 0.0,
  dsgLowTempLimitC: 0.0,
  auxChgOffV: 56.0,
  auxChgOnV: 51.0,
  liIonProtect: true,
  chgVoltLimitV: 56.1,
  ovRecV: 56.0,
  equalizeV: 54.6,
  bulkV: 54.6,
  floatV: 54.0,
  bulkRecV: 51.6,
  lvdRecV: 51.0,
  uvRecV: 48.8,
  uvAlarmV: 48.0,
  lvdV: 50.8,
  dischargingLimitV: 40.7,
};

function fmtV(v: number, digits = 2): string {
  return `${v.toFixed(digits)} V`;
}

export function buildSettingsComparisons(
  jk: JkBmsProfileSnapshot = CAPTURED_JK_BMS,
  ep: EpeverProfileSnapshot = CAPTURED_EPEVER,
): SettingComparison[] {
  const n = jk.cells;
  const ovpPack = jk.ovpV * n;
  const rcvPack = jk.rcvV * n;
  const ovprPack = jk.ovprV * n;
  const rfvPack = jk.rfvV * n;
  const uvpPack = jk.uvpV * n;
  const uvprPack = jk.uvprV * n;
  const pwrOffPack = jk.pwrOffV * n;

  const d = (a: number, b: number, unit: string) => {
    const x = b - a;
    return `${x >= 0 ? '+' : ''}${x.toFixed(2)} ${unit}`;
  };

  return [
    // Overvoltage & Charging
    {
      key: 'chg_limit',
      category: 'Charge V',
      parameter: 'Overvoltage / Chg Limit',
      jkValue: `${fmtV(ovpPack)} (${jk.ovpV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.chgVoltLimitV)} (${(ep.chgVoltLimitV / n).toFixed(3)}/c)`,
      diff: d(ovpPack, ep.chgVoltLimitV, 'V'),
      status: ep.chgVoltLimitV > ovpPack ? 'critical' : 'ok',
      advice:
        ep.chgVoltLimitV > ovpPack
          ? 'Inverter limit is above BMS OVP. Lower to ≤ 55.0 V so inverter stops before BMS trips.'
          : 'Inverter stops safely below BMS OVP.',
    },
    {
      key: 'ov_rec',
      category: 'Charge V',
      parameter: 'Overvoltage Recovery',
      jkValue: `${fmtV(ovprPack)} (${jk.ovprV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.ovRecV)} (${(ep.ovRecV / n).toFixed(3)}/c)`,
      diff: d(ovprPack, ep.ovRecV, 'V'),
      status: ep.ovRecV > ovpPack ? 'critical' : ep.ovRecV > ovprPack + 0.5 ? 'warn' : 'ok',
      advice:
        ep.ovRecV > ovpPack
          ? 'OV recovery (56.0 V) is still above BMS OVP (55.20 V). Lower to ~53.6–54.4 V.'
          : 'Aligned with BMS OVPR.',
    },
    {
      key: 'aux_off',
      category: 'Charge V',
      parameter: 'Aux Charge OFF',
      jkValue: `${fmtV(ovpPack)} (OVP)`,
      epeverValue: fmtV(ep.auxChgOffV),
      diff: d(ovpPack, ep.auxChgOffV, 'V'),
      status: ep.auxChgOffV > ovpPack ? 'critical' : 'ok',
      advice:
        ep.auxChgOffV > ovpPack
          ? 'Aux charge shuts off above BMS OVP. Lower to ~54.5 V.'
          : 'Aligned.',
    },
    {
      key: 'bulk',
      category: 'Charge V',
      parameter: 'Bulk vs RCV',
      jkValue: `${fmtV(rcvPack)} (${jk.rcvV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.bulkV)} (${(ep.bulkV / n).toFixed(3)}/c)`,
      diff: d(rcvPack, ep.bulkV, 'V'),
      status: ep.bulkV > rcvPack ? 'warn' : 'ok',
      advice: 'Good match: bulk sits just below BMS RCV (54.72 V).',
    },
    {
      key: 'float',
      category: 'Charge V',
      parameter: 'Float vs RFV',
      jkValue: `${fmtV(rfvPack)} (${jk.rfvV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.floatV)} (${(ep.floatV / n).toFixed(3)}/c)`,
      diff: d(rfvPack, ep.floatV, 'V'),
      status: ep.floatV > rfvPack + 0.1 ? 'warn' : 'ok',
      advice: 'Good match: float sits right under BMS RFV (54.08 V).',
    },
    // Discharge & Low Voltage
    {
      key: 'lvd',
      category: 'Low V',
      parameter: 'Low Volt Disconnect vs UVP',
      jkValue: `${fmtV(uvpPack)} (${jk.uvpV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.lvdV)} (${(ep.lvdV / n).toFixed(3)}/c)`,
      diff: d(uvpPack, ep.lvdV, 'V'),
      status: ep.lvdV < uvpPack ? 'critical' : 'ok',
      advice:
        ep.lvdV < uvpPack
          ? 'Inverter LVD is below BMS UVP — BMS cuts off first. Raise LVD to ≥ 51.4 V (or lower BMS UVP).'
          : 'Inverter disconnects cleanly before BMS UVP.',
    },
    {
      key: 'lvd_rec',
      category: 'Low V',
      parameter: 'LVD Recovery vs UVPR',
      jkValue: `${fmtV(uvprPack)} (${jk.uvprV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.lvdRecV)} (${(ep.lvdRecV / n).toFixed(3)}/c)`,
      diff: d(uvprPack, ep.lvdRecV, 'V'),
      status: ep.lvdRecV < uvprPack ? 'critical' : 'ok',
      advice:
        ep.lvdRecV < uvprPack
          ? 'LVD recovery (51.0 V) is below BMS UVPR (51.52 V). Raise to ≥ 52.0 V.'
          : 'Aligned.',
    },
    {
      key: 'uv_alarm',
      category: 'Low V',
      parameter: 'UV Alarm vs PwrOff',
      jkValue: `${fmtV(pwrOffPack)} (${jk.pwrOffV.toFixed(2)}/c)`,
      epeverValue: `${fmtV(ep.uvAlarmV)} (${(ep.uvAlarmV / n).toFixed(3)}/c)`,
      diff: d(pwrOffPack, ep.uvAlarmV, 'V'),
      status: ep.uvAlarmV < pwrOffPack ? 'critical' : 'ok',
      advice:
        ep.uvAlarmV < pwrOffPack
          ? 'BMS powers off at 50.40 V before inverter UV alarm (48.0 V) triggers. Raise alarm to ~51.6 V.'
          : 'Aligned.',
    },
    {
      key: 'uv_rec',
      category: 'Low V',
      parameter: 'UV Recovery vs UVPR',
      jkValue: `${fmtV(uvprPack)} (${jk.uvprV.toFixed(3)}/c)`,
      epeverValue: `${fmtV(ep.uvRecV)} (${(ep.uvRecV / n).toFixed(3)}/c)`,
      diff: d(uvprPack, ep.uvRecV, 'V'),
      status: ep.uvRecV < uvprPack ? 'critical' : 'ok',
      advice: 'Raise UV recovery to ≥ 52.0 V so it recovers above BMS UVPR (51.52 V).',
    },
    {
      key: 'dsg_limit_v',
      category: 'Low V',
      parameter: 'Discharging Limit vs PwrOff',
      jkValue: `${fmtV(pwrOffPack)} (PwrOff)`,
      epeverValue: `${fmtV(ep.dischargingLimitV)} (${(ep.dischargingLimitV / n).toFixed(3)}/c)`,
      diff: d(pwrOffPack, ep.dischargingLimitV, 'V'),
      status: ep.dischargingLimitV < pwrOffPack - 1 ? 'critical' : 'ok',
      advice: '40.7 V (2.54 V/cell) is far below BMS PwrOff (50.40 V). Raise to ~50.8 V if editable.',
    },
    {
      key: 'aux_on',
      category: 'Low V',
      parameter: 'Aux Charge ON vs UVP',
      jkValue: `${fmtV(uvpPack)} (UVP)`,
      epeverValue: fmtV(ep.auxChgOnV),
      diff: d(uvpPack, ep.auxChgOnV, 'V'),
      status: ep.auxChgOnV < uvpPack ? 'warn' : 'ok',
      advice: 'Borderline: 51.0 V sits 0.04 V under UVP. Raising to ~51.8 V triggers aux charging earlier.',
    },
    // Current & Capacity
    {
      key: 'max_chg_a',
      category: 'Current',
      parameter: 'Max Charge Current',
      jkValue: `${jk.maxChgA.toFixed(1)} A`,
      epeverValue: `${ep.maxChgA.toFixed(1)} A`,
      diff: `${(ep.maxChgA - jk.maxChgA).toFixed(1)} A`,
      status: ep.maxChgA > jk.maxChgA ? 'critical' : 'ok',
      advice: 'Safe: inverter caps charge 10 A below BMS limit.',
    },
    {
      key: 'max_dsg_a',
      category: 'Current',
      parameter: 'Max Discharge Current',
      jkValue: `${jk.maxDsgA.toFixed(1)} A`,
      epeverValue: `${ep.maxDsgA.toFixed(1)} A`,
      diff: `+${(ep.maxDsgA - jk.maxDsgA).toFixed(1)} A`,
      status: ep.maxDsgA > jk.maxDsgA ? 'critical' : 'ok',
      advice: 'Inverter allows 100 A while BMS trips at 80 A. Lower inverter max discharge to ≤ 80 A.',
    },
    {
      key: 'capacity',
      category: 'Core',
      parameter: 'Battery Capacity',
      jkValue: `${jk.capacityAh.toFixed(0)} Ah`,
      epeverValue: `${ep.capacityAh.toFixed(0)} Ah`,
      diff: '0 Ah',
      status: Math.abs(ep.capacityAh - jk.capacityAh) > 1 ? 'warn' : 'ok',
      advice: 'Exact match (300 Ah).',
    },
    {
      key: 'type',
      category: 'Core',
      parameter: 'Chemistry & Series',
      jkValue: `LFP ${jk.cells}S`,
      epeverValue: ep.batteryType,
      diff: 'Match',
      status: ep.batteryType === `LFP${jk.cells}S` ? 'ok' : 'critical',
      advice: 'Exact match (16S LiFePO4).',
    },
    // Temperature
    {
      key: 'otp',
      category: 'Temp',
      parameter: 'Over Temp / Recovery',
      jkValue: `${jk.chgOtpC.toFixed(1)} / ${jk.chgOtprC.toFixed(1)} °C`,
      epeverValue: `${ep.batOverTempC.toFixed(1)} / ${ep.batOverTempRecC.toFixed(1)} °C`,
      diff: '0.0 °C',
      status: ep.batOverTempC === jk.chgOtpC && ep.batOverTempRecC === jk.chgOtprC ? 'ok' : 'warn',
      advice: 'Exact match (50 °C / 45 °C).',
    },
    {
      key: 'chg_lt',
      category: 'Temp',
      parameter: 'Charge Low Temp Limit',
      jkValue: `${jk.chgUtpC.toFixed(1)} °C`,
      epeverValue: `${ep.chgLowTempLimitC.toFixed(1)} °C`,
      diff: `+${(ep.chgLowTempLimitC - jk.chgUtpC).toFixed(1)} °C`,
      status: jk.chgUtpC < 0 ? 'warn' : 'ok',
      advice: 'BMS allows charging down to −10 °C while inverter stops at 0 °C. Set BMS Charge UTP ≥ 0 °C.',
    },
    {
      key: 'dsg_lt',
      category: 'Temp',
      parameter: 'Discharge Low Temp Limit',
      jkValue: `${jk.dsgUtpC.toFixed(1)} °C`,
      epeverValue: `${ep.dsgLowTempLimitC.toFixed(1)} °C`,
      diff: `+${(ep.dsgLowTempLimitC - jk.dsgUtpC).toFixed(1)} °C`,
      status: Math.abs(ep.dsgLowTempLimitC - jk.dsgUtpC) > 15 ? 'warn' : 'ok',
      advice: 'Large gap: inverter cuts discharge at 0 °C; BMS allows down to −35 °C.',
    },
    // Control / LiFePO4 specific
    {
      key: 'access_mode',
      category: 'Control',
      parameter: 'Access vs Control Mode',
      jkValue: `CAN: ${jk.canProto}`,
      epeverValue: `${ep.accessMode} / ${ep.chargeControlMode}`,
      diff: 'Open-loop',
      status: ep.accessMode === 'Independent' && ep.chargeControlMode === 'SOC' ? 'warn' : 'ok',
      advice: 'Inverter uses SOC control in Independent mode — without BMS comms its SOC will drift.',
    },
    {
      key: 'temp_comp',
      category: 'Control',
      parameter: 'Temp Compensation',
      jkValue: '0 (LiFePO4)',
      epeverValue: `${ep.tempCompMvPerCPer2V} mV/°C/2V`,
      diff: `+${ep.tempCompMvPerCPer2V}`,
      status: ep.tempCompMvPerCPer2V !== 0 ? 'warn' : 'ok',
      advice: 'Lead-acid setting. Set to 0 mV/°C/2V for LiFePO4.',
    },
    {
      key: 'equalize',
      category: 'Control',
      parameter: 'Equalize Charging',
      jkValue: 'Disabled (LFP)',
      epeverValue: `${ep.equalizeEnable ? 'ON' : 'OFF'} (${ep.equalizeV.toFixed(1)} V)`,
      diff: ep.equalizeEnable ? 'Active' : 'Safe',
      status: ep.equalizeEnable ? 'critical' : 'ok',
      advice: 'Equalize is properly disabled for LiFePO4.',
    },
    {
      key: 'wire_res',
      category: 'BMS',
      parameter: 'Con. Wire Res. (C1–C16)',
      jkValue: jk.wireResMohm.every((v) => v === 0) ? 'All 0.00 mΩ' : 'Set',
      epeverValue: 'N/A',
      diff: 'Unset',
      status: jk.wireResMohm.every((v) => v === 0) ? 'warn' : 'ok',
      advice: 'All 16 sense-wire resistance values are 0.00 mΩ in JK BMS.',
    },
  ];
}

export function buildJkAllSettingsList(jk: JkBmsProfileSnapshot = CAPTURED_JK_BMS): SettingItem[] {
  return [
    { group: 'Control', label: 'Charge / Discharge', value: `${jk.chargeOn ? 'ON' : 'OFF'} / ${jk.dischargeOn ? 'ON' : 'OFF'}` },
    { group: 'Control', label: 'Emergency / Dis-Limiter / GPS', value: `${jk.emergencyOn ? 'ON' : 'OFF'} / ${jk.disLimiterOn ? 'ON' : 'OFF'} / ${jk.gpsLockOn ? 'ON' : 'OFF'}` },
    { group: 'Control', label: 'LCD Always', value: jk.lcdAlwaysOn ? 'ON' : 'OFF' },
    { group: 'Core', label: 'Cell Count (n) / Capacity', value: `${jk.cells}S / ${jk.capacityAh} Ah` },
    { group: 'Active Balancer', label: 'Balancer', value: jk.balancerOn ? 'ON' : 'OFF' },
    { group: 'Active Balancer', label: 'Bal. Delta Volt.', value: `${jk.balDeltaV.toFixed(3)} V (9 mV)` },
    { group: 'Active Balancer', label: 'Top Bal. Volt.', value: `${jk.topBalV.toFixed(2)} V` },
    { group: 'Active Balancer', label: 'Max. Bal. Current', value: `${jk.maxBalA.toFixed(1)} A` },
    { group: 'Voltage Protection', label: 'Cell OVP', value: `${jk.ovpV.toFixed(3)} V (${(jk.ovpV * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'Cell RCV', value: `${jk.rcvV.toFixed(3)} V (${(jk.rcvV * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'SOC-100% Volt.', value: `${jk.soc100V.toFixed(3)} V (${(jk.soc100V * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'Cell OVPR', value: `${jk.ovprV.toFixed(3)} V (${(jk.ovprV * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'Cell UVPR', value: `${jk.uvprV.toFixed(3)} V (${(jk.uvprV * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'SOC-0% Volt.', value: `${jk.soc0V.toFixed(3)} V (${(jk.soc0V * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'Cell UVP', value: `${jk.uvpV.toFixed(3)} V (${(jk.uvpV * jk.cells).toFixed(2)} V)` },
    { group: 'Voltage Protection', label: 'PwrOff Volt.', value: `${jk.pwrOffV.toFixed(2)} V (${(jk.pwrOffV * jk.cells).toFixed(2)} V)` },
    { group: 'Current Protection', label: 'Continued ChgCurr.', value: `${jk.maxChgA.toFixed(1)} A` },
    { group: 'Current Protection', label: 'Chg OCP Delay / OCPR', value: `${jk.chgOcpDelayS} s / ${jk.chgOcprS} s` },
    { group: 'Current Protection', label: 'Continued DsgCurr.', value: `${jk.maxDsgA.toFixed(1)} A` },
    { group: 'Current Protection', label: 'Dsg OCP Delay / OCPR', value: `${jk.dsgOcpDelayS} s / ${jk.dsgOcprS} s` },
    { group: 'Current Protection', label: 'PreDsg Time', value: `${jk.preDsgS} s` },
    { group: 'Current Protection', label: 'Discharge OCP 2 / OCP 3', value: `${jk.dsgOcp2On ? 'ON' : 'OFF'} / ${jk.dsgOcp3On ? 'ON' : 'OFF'}` },
    { group: 'Temperature', label: 'Disable Battery Temp', value: jk.disableBatTemp ? 'ON' : 'OFF' },
    { group: 'Temperature', label: 'Charge OTP / OTPR', value: `${jk.chgOtpC.toFixed(1)} / ${jk.chgOtprC.toFixed(1)} °C` },
    { group: 'Temperature', label: 'Charge UTPR / UTP', value: `${jk.chgUtprC.toFixed(1)} / ${jk.chgUtpC.toFixed(1)} °C` },
    { group: 'Temperature', label: 'Discharge OTP / OTPR', value: `${jk.dsgOtpC.toFixed(1)} / ${jk.dsgOtprC.toFixed(1)} °C` },
    { group: 'Temperature', label: 'Discharge UTPR / UTP', value: `${jk.dsgUtprC.toFixed(0)} / ${jk.dsgUtpC.toFixed(0)} °C` },
    { group: 'Temperature', label: 'CMOS OTP / OTPR', value: `${jk.cmosOtpC.toFixed(1)} / ${jk.cmosOtprC.toFixed(1)} °C` },
    { group: 'SCP & Heating', label: 'SCP Delay / SCPR Time', value: `${jk.scpDelayUs} µs / ${jk.scprTimeS} s` },
    { group: 'SCP & Heating', label: 'Dsg Heat / Stop / Start', value: `${jk.dsgHeatOn ? 'ON' : 'OFF'} / ${jk.heaterStopC} °C / ${jk.heaterStartC} °C` },
    { group: 'Alarm & DRY', label: 'Intermittent Alarm', value: jk.intermittentAlarm ? 'ON' : 'OFF' },
    { group: 'Alarm & DRY', label: 'LCD Buzzer Trigger', value: `${jk.lcdBuzzerTrigger} (${jk.lcdBuzzerVal} / ${jk.lcdBuzzerRel})` },
    { group: 'Alarm & DRY', label: 'DRY1 Trigger', value: `${jk.dry1Trigger} (${jk.dry1Val} / ${jk.dry1Rel})` },
    { group: 'Alarm & DRY', label: 'DRY2 Trigger', value: `${jk.dry2Trigger} (${jk.dry2Val} / ${jk.dry2Rel})` },
    { group: 'Alarm & DRY', label: 'Emerg. Time', value: `${jk.emergTimeMin} min` },
    { group: 'Smart Sleep', label: 'Smart Sleep / V / Time', value: `${jk.smartSleepOn ? 'ON' : 'OFF'} / ${jk.smartSleepV.toFixed(3)} V / ${jk.smartSleepH} h` },
    { group: 'Comms', label: 'Device Addr / Data Store', value: `${jk.deviceAddr} / ${jk.timedStoredData ? 'ON' : 'OFF'} (${jk.dataStorePeriodS} s)` },
    { group: 'Comms', label: 'User Data 1 / 2', value: `${jk.userData1} / ${jk.userData2}` },
    { group: 'Comms', label: 'CAN / UART1', value: `${jk.canProto} | ${jk.uart1Proto}` },
    { group: 'Comms', label: 'UART2 / UART3', value: `${jk.uart2Proto} | ${jk.uart3Proto}` },
    { group: 'Charge Control', label: 'Charge Float Mode', value: jk.floatModeOn ? 'ON' : 'OFF' },
    { group: 'Charge Control', label: 'RCV Time / Cell RFV', value: `${jk.rcvTimeH.toFixed(1)} h / ${jk.rfvV.toFixed(3)} V (${(jk.rfvV * jk.cells).toFixed(2)} V)` },
    { group: 'Charge Control', label: 'Re-Bulk SOC', value: `${jk.reBulkSocPct}%` },
    { group: 'Factory', label: 'Volt. / Curr. Calib.', value: `${jk.voltCalV.toFixed(3)} V / ${jk.currCalA.toFixed(2)} A` },
    { group: 'Wire Res.', label: 'Con. Wire Res. 01–16', value: jk.wireResMohm.every((v) => v === 0) ? 'All 0.00 mΩ' : jk.wireResMohm.map((v, i) => `C${i + 1}:${v}`).join(' ') },
  ];
}

export function buildEpeverAllSettingsList(ep: EpeverProfileSnapshot = CAPTURED_EPEVER): SettingItem[] {
  return [
    { group: 'Battery', label: 'Detection / Type', value: `${ep.batteryDetection} / ${ep.batteryType}` },
    { group: 'Battery', label: 'Access / Control Mode', value: `${ep.accessMode} / ${ep.chargeControlMode}` },
    { group: 'Battery', label: 'Max Chg / Dsg Current', value: `${ep.maxChgA.toFixed(1)} A / ${ep.maxDsgA.toFixed(1)} A` },
    { group: 'Battery', label: 'Battery Capacity', value: `${ep.capacityAh.toFixed(1)} Ah` },
    { group: 'Battery', label: 'Boost / Equalize Time', value: `${ep.boostTimeMin} / ${ep.equalizeTimeMin} min` },
    { group: 'Battery', label: 'Equalize Enable / Data', value: `${ep.equalizeEnable ? 'Enable' : 'Disable'} / ${ep.equalizeData}` },
    { group: 'Battery', label: 'Temp Compensation', value: `${ep.tempCompMvPerCPer2V} mV/°C/2V` },
    { group: 'SOC', label: 'Full Disc. / Recv SOC', value: `${ep.fullDiscSoc}% / ${ep.fullDiscRecvSoc}%` },
    { group: 'SOC', label: 'Under Energy Alarm / Recv', value: `${ep.underEnergyAlarmSoc}% / ${ep.underEnergyAlarmRecvSoc}%` },
    { group: 'SOC', label: 'Low Energy Disc. / Recv', value: `${ep.lowEnergyDiscSoc}% / ${ep.lowEnergyDiscRecvSoc}%` },
    { group: 'SOC', label: 'Utility Chg ON / OFF SOC', value: `${ep.utilityChgOnSoc}% / ${ep.utilityChgOffSoc}%` },
    { group: 'Temp & Aux', label: 'BAT Over Temp / Recv', value: `${ep.batOverTempC.toFixed(1)} / ${ep.batOverTempRecC.toFixed(1)} °C` },
    { group: 'Temp & Aux', label: 'Chg / Dsg Low Temp Limit', value: `${ep.chgLowTempLimitC.toFixed(1)} / ${ep.dsgLowTempLimitC.toFixed(1)} °C` },
    { group: 'Temp & Aux', label: 'Aux Charge OFF / ON', value: `${ep.auxChgOffV.toFixed(1)} V / ${ep.auxChgOnV.toFixed(1)} V` },
    { group: 'Temp & Aux', label: 'Li-ion Battery Protect', value: ep.liIonProtect ? 'Enable' : 'Disable' },
    { group: 'Voltage', label: 'Charging Voltage Limit', value: `${ep.chgVoltLimitV.toFixed(1)} V` },
    { group: 'Voltage', label: 'Overvoltage Recovery', value: `${ep.ovRecV.toFixed(1)} V` },
    { group: 'Voltage', label: 'Equalize Charging', value: `${ep.equalizeV.toFixed(1)} V` },
    { group: 'Voltage', label: 'Bulk Charging', value: `${ep.bulkV.toFixed(1)} V` },
    { group: 'Voltage', label: 'Float Charging', value: `${ep.floatV.toFixed(1)} V` },
    { group: 'Voltage', label: 'Bulk Charging Recovery', value: `${ep.bulkRecV.toFixed(1)} V` },
    { group: 'Voltage', label: 'LVD / LVD Recovery', value: `${ep.lvdV.toFixed(1)} V / ${ep.lvdRecV.toFixed(1)} V` },
    { group: 'Voltage', label: 'UV Alarm / UV Recovery', value: `${ep.uvAlarmV.toFixed(1)} V / ${ep.uvRecV.toFixed(1)} V` },
    { group: 'Voltage', label: 'Discharging Limit', value: `${ep.dischargingLimitV.toFixed(1)} V` },
  ];
}
