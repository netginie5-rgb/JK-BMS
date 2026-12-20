export type FrameLayout = 'auto' | '32' | '24';
export type NotifyMode = 'tg' | 'both' | 'wa' | 'none';
export type ProxyPreset = 'smart_pk' | 'custom_cf' | 'corsproxy' | 'allorigins' | 'direct';
export type Severity = 'ok' | 'wn' | 'bd';
export type TabId = 'live' | 'health' | 'alerts' | 'history' | 'epever' | 'remote' | 'settings';
export type ConnState = 'disconnected' | 'connecting' | 'connected' | 'retrying' | 'failed';

export interface BmsSettings {
  n: number;
  cap: number;
  ovp: number;
  ovpr: number;
  rcv: number;
  soc100: number;
  uvp: number;
  uvpr: number;
  soc0: number;
  pwroff: number;
  rfv: number;
  rcv_h: number;
  bal_delta: number;
  top_bal: number;
  bal_max_a: number;
  max_chg_a: number;
  max_dsg_a: number;
  chg_otp: number;
  chg_otpr: number;
  chg_utp: number;
  chg_utpr: number;
  dsg_otp: number;
  dsg_otpr: number;
  cmos_otp: number;
  scp_us: number;
  scpr_s: number;
  can_proto: string;
  prof: FrameLayout;
  flip: '0' | '1';
  ir_step: number;
  drift_warn: number;
  drift_crit: number;
  low_soc: number;
  high_temp: number;
}

export interface NotifySettings {
  m: NotifyMode;
  ph: string;
  key: string;
  tk: string;
  ci: string;
  proxy_preset: ProxyPreset;
  tg_proxy: string;
  iv: number;
  bg: '0' | '1';
  browserNotify: boolean;
  soundAlert: boolean;
}

export interface BatteryIdentity {
  brand: string;
  model: string;
  batch: string;
  date: string;
  cycles: number;
}

export interface BmsDeviceInfo {
  vendor: string;
  hw: string;
  sw: string;
  pwron: number;
  name: string;
  made: string;
  serial: string;
}

export interface BmsReading {
  t: number;
  cells: number[];
  sum: number;
  pv: number;
  i: number;
  soc: number;
  rem: number;
  nom: number;
  t1: number;
  t2: number;
  tmos: number;
  bal: number;
  cyc: number;
  run: number;
  chg: boolean;
  dis: boolean;
  balActive: boolean;
  tcap: number;
  soh: number;
  err: number;
  wire: number[];
  hi: number;
  lo: number;
  hiI: number;
  loI: number;
  sp: number;
  bad: boolean;
  p: '32' | '24';
}

export interface CellEvaluation {
  i: number;
  v: number;
  devMv: number;
  neighborMv: number | null;
  cellIR: number | null;
  irRatio: number;
  lvl: Severity;
  label: string;
  reasons: string[];
  balRole: '' | 'BAL -' | 'BAL +';
  rank: number;
  hiPct: number;
  loPct: number;
}

export interface DayRecord {
  n: number;
  ai: number;
  ao: number;
  wi: number;
  wo: number;
  sp: number;
  hi: number;
  lo: number;
  pk: number;
  tm: number;
  jump: number;
  irMax: number;
}

export interface IrDayRecord {
  n: number;
  b: number;
  a: number[];
  s: number[][];
}

export interface CapacityTestRecord {
  t: number;
  ah: number;
  T: number;
  I: number;
}

export interface TcapSample {
  t: number;
  tcap: number;
  pv: number;
}

export interface LifetimeStats {
  conn: number;
  chg: number;
  dis: number;
  idle: number;
  ahIn: number;
  ahOut: number;
  whIn: number;
  whOut: number;
  first: number;
}

export interface ActualEngineState {
  init: boolean;
  socPct: number | null;
  remAh: number | null;
  capEstAh: number | null;
  ahIn: number;
  ahOut: number;
  whIn: number;
  whOut: number;
  netAh: number;
  netWh: number;
  lastT: number;
  lastI: number;
  lastV: number;
  samples: number;
  restSecs: number;
  ocvSocPct: number | null;
  driftVsBmsPct: number | null;
  status: string;
  lastCalLabel: string;
}

export interface ActualEngineConfig {
  peukert: number;
  coulombEff: number;
  calMode: string;
  manualSoc: number | null;
  lastCalAt: number;
  lastCalReason: string;
}

export interface ProtectionWarning {
  id: string;
  code: string;
  severity: Severity;
  title: string;
  detail: string;
}

export interface AlertLogEntry {
  id: string;
  t: number;
  severity: Severity;
  title: string;
  detail: string;
  acknowledged: boolean;
}

export interface Usage24h {
  whOut24: number;
  whIn24: number;
  ahOut24: number;
  ahIn24: number;
  pts: number;
  src: 'bms_tcap' | 'log';
  spanH?: number;
}

export interface FrameOffsets {
  pv: number;
  cur: number;
  t1: number;
  t2: number;
  tmos: number;
  bal: number;
  soc: number;
  rem: number;
  nom: number;
  cyc: number;
  mos: number;
  run: number;
  tcap: number;
  soh: number;
  err: number;
  wire: number;
}

export const FRAME_OFFSETS: Record<'32' | '24', FrameOffsets> = {
  '32': { pv: 150, cur: 158, t1: 162, t2: 164, tmos: 144, bal: 170, soc: 173, rem: 174, nom: 178, cyc: 182, mos: 198, run: 194, tcap: 186, soh: 190, err: 166, wire: 80 },
  '24': { pv: 118, cur: 126, t1: 130, t2: 132, tmos: 112, bal: 136, soc: 139, rem: 140, nom: 144, cyc: 148, mos: 164, run: 160, tcap: 152, soh: 156, err: 134, wire: 64 },
};

export const CHEM_PRESETS: Record<string, { label: string; n: number; ovp: number; uvp: number }> = {
  lfp16: { label: '16S LiFePO4 (51.2V)', n: 16, ovp: 3.45, uvp: 3.19 },
  lfp8: { label: '8S LiFePO4 (25.6V)', n: 8, ovp: 3.45, uvp: 3.19 },
  lfp4: { label: '4S LiFePO4 (12.8V)', n: 4, ovp: 3.45, uvp: 3.19 },
  nmc14: { label: '14S NMC (51.8V)', n: 14, ovp: 4.20, uvp: 3.10 },
  nmc20: { label: '20S NMC (72.0V)', n: 20, ovp: 4.20, uvp: 3.10 },
};

export const BMS_ERR_FLAGS: string[] = [
  'Charge overtemperature',
  'Charge undertemperature',
  'Coprocessor communication',
  'Cell undervoltage',
  'Pack undervoltage',
  'Discharge overcurrent',
  'Discharge short circuit',
  'Discharge overtemperature',
  'Wire resistance',
  'MOS overtemperature',
  'Cell count mismatch',
  'Current sensor fault',
  'Cell overvoltage',
  'Pack overvoltage',
  'Charge overcurrent',
  'Charge short circuit',
];

export const DEFAULT_BMS_SETTINGS: BmsSettings = {
  n: 16,
  cap: 300,
  ovp: 3.45,
  ovpr: 3.36,
  rcv: 3.42,
  soc100: 3.4,
  uvp: 3.19,
  uvpr: 3.22,
  soc0: 3.21,
  pwroff: 3.15,
  rfv: 3.38,
  rcv_h: 4.0,
  bal_delta: 0.009,
  top_bal: 3.3,
  bal_max_a: 1.0,
  max_chg_a: 50.0,
  max_dsg_a: 80.0,
  chg_otp: 50.0,
  chg_otpr: 45.0,
  chg_utp: -10.0,
  chg_utpr: 0.0,
  dsg_otp: 50.0,
  dsg_otpr: 45.0,
  cmos_otp: 55.0,
  scp_us: 50,
  scpr_s: 500,
  can_proto: '002 - PYLON-low-voltage-V1.5',
  prof: 'auto',
  flip: '0',
  ir_step: 20,
  drift_warn: 9,
  drift_crit: 25,
  low_soc: 15,
  high_temp: 45,
};

export const DEFAULT_NOTIFY_SETTINGS: NotifySettings = {
  m: 'tg',
  ph: '',
  key: '',
  tk: '',
  ci: '',
  proxy_preset: 'smart_pk',
  tg_proxy: '',
  iv: 30,
  bg: '1',
  browserNotify: true,
  soundAlert: true,
};

export const DEFAULT_IDENTITY: BatteryIdentity = {
  brand: '',
  model: '',
  batch: '',
  date: '',
  cycles: 6000,
};

export const DEFAULT_LIFETIME: LifetimeStats = {
  conn: 0,
  chg: 0,
  dis: 0,
  idle: 0,
  ahIn: 0,
  ahOut: 0,
  whIn: 0,
  whOut: 0,
  first: 0,
};

export const DEFAULT_ACTUAL: ActualEngineState = {
  init: false,
  socPct: null,
  remAh: null,
  capEstAh: null,
  ahIn: 0,
  ahOut: 0,
  whIn: 0,
  whOut: 0,
  netAh: 0,
  netWh: 0,
  lastT: 0,
  lastI: 0,
  lastV: 0,
  samples: 0,
  restSecs: 0,
  ocvSocPct: null,
  driftVsBmsPct: null,
  status: 'Waiting for BMS current/voltage',
  lastCalLabel: 'Not anchored yet',
};

export const DEFAULT_ACTUAL_CFG: ActualEngineConfig = {
  peukert: 1.04,
  coulombEff: 0.985,
  calMode: 'auto',
  manualSoc: null,
  lastCalAt: 0,
  lastCalReason: 'Un-anchored (integrating from pack/cell model)',
};

export const CF_WORKER_CODE = `export default {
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
};`;

export const ANDROID_MANIFEST_SNIPPET = `<!-- AndroidManifest.xml permissions for Bluetooth LE + Notifications -->
<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" android:maxSdkVersion="30" />
<uses-permission android:name="android.permission.BLUETOOTH_SCAN" android:usesPermissionFlags="neverForLocation" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.WAKE_LOCK" />
<uses-permission android:name="android.permission.INTERNET" />
<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />`;

export const STORAGE_KEYS = {
  cfg: 'jk_cfg_v4',
  notif: 'jk_nt_v4',
  days: 'jk_days',
  log: 'jk_log',
  ir: 'jk_ir2',
  ct: 'jk_ct',
  tcap: 'jk_tcap_h',
  id: 'jk_id',
  life: 'jk_life',
  info: 'jk_info',
  actual: 'jk_actual_v15',
  actualCfg: 'jk_actual_cfg_v15',
  alerts: 'jk_alerts_v1',
  lastDevice: 'jk_last_device',
  lastSnapshot: 'jk_last_snapshot',
  cellDrift: 'jk_cell_drift_v1',
} as const;
