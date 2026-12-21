import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  onSnapshot,
  query,
  serverTimestamp,
  setDoc,
  where,
  limit,
  type Unsubscribe,
} from 'firebase/firestore';
import type {
  ActualEngineState,
  BatteryIdentity,
  BmsDeviceInfo,
  BmsReading,
  BmsSettings,
  DayRecord,
  IrDayRecord,
  LifetimeStats,
  ProtectionWarning,
  Severity,
  Usage24h,
} from '../bms/types';
import { getLatestCellIR } from '../bms/protocol';
import { auth, db, handleFirestoreError, OperationType } from './firebase';

export interface RemoteBmsStream {
  streamId: string;
  seq: number;
  deviceName: string;
  cellCount: number;
  capacityAh: number;
  ovp: number;
  uvp: number;
  packV: number;
  cellSumV: number;
  currentA: number;
  powerW: number;
  socPct: number;
  remAh: number;
  nomAh: number;
  temp1C: number;
  temp2C: number;
  tempMosC: number;
  balanceA: number;
  balanceActive: boolean;
  chargeOn: boolean;
  dischargeOn: boolean;
  cycles: number;
  runtimeSec: number;
  sohPct: number;
  totalCapAh: number;
  errorMask: number;
  spreadMv: number;
  highV: number;
  lowV: number;
  highIndex: number;
  lowIndex: number;
  cells: number[];
  severity: 'OK' | 'WARN' | 'CRITICAL';
  warningSummary: string;
  etaText: string;
  connState: string;
  updatedAtMs: number;
  hostPlatform: 'android' | 'web';
  extrasJson?: string;
}

export interface RemoteExtras {
  dk?: {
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
    j: number;
    irM: number;
  };
  sess?: [number, number];
  fcd?: number;
  u24?: {
    wo: number;
    wi: number;
    ao: number;
    ai: number;
    p: number;
    s: string;
    h: number;
  };
  act?: {
    in: boolean;
    soc?: number;
    rem?: number;
    cap: number;
    ai: number;
    ao: number;
    wi: number;
    wo: number;
    na: number;
    nw: number;
    rs: number;
    ocv?: number;
    dr?: number;
    st: string;
    cal: string;
  };
  lf?: {
    c: number;
    ch: number;
    d: number;
    i: number;
    ai: number;
    ao: number;
    wi: number;
    wo: number;
    f: number;
  };
  dev?: {
    vn: string;
    hw: string;
    sw: string;
    po: number;
    nm: string;
    mf: string;
    sn: string;
  };
  id?: {
    br: string;
    mo: string;
    bt: string;
    dt: string;
    rc: number;
  };
  ir?: {
    d?: number;
    e: number;
    s: number;
  };
  cellIr?: number[];
  dr?: Record<string, number>;
}

function roundN(v: number, dec = 2): number {
  if (!Number.isFinite(v)) return 0;
  const p = 10 ** dec;
  return Math.round(v * p) / p;
}

export function buildRemoteExtrasJson(opts: {
  todayDay?: DayRecord;
  sessionAhIn: number;
  sessionAhOut: number;
  fullCycleDrawn: number | null;
  usage24h: Usage24h;
  actual: ActualEngineState;
  lifetime: LifetimeStats;
  deviceInfo: BmsDeviceInfo | null;
  identity: BatteryIdentity;
  dcir: number | null;
  irEvents: number;
  ir: Record<string, IrDayRecord>;
  cellDriftSec: Record<number, number>;
}): string {
  try {
    const dk = opts.todayDay;
    const irArr = getLatestCellIR(opts.ir);
    const irSamples = Object.keys(opts.ir)
      .sort()
      .slice(-3)
      .reduce((acc, k) => acc + (opts.ir[k].s?.length || 0), 0);

    const payload: RemoteExtras = {
      dk: dk
        ? {
            n: dk.n,
            ai: roundN(dk.ai, 2),
            ao: roundN(dk.ao, 2),
            wi: roundN(dk.wi, 1),
            wo: roundN(dk.wo, 1),
            sp: roundN(dk.sp, 1),
            hi: roundN(dk.hi, 3),
            lo: roundN(dk.lo, 3),
            pk: roundN(dk.pk, 0),
            tm: roundN(dk.tm, 1),
            j: dk.jump,
            irM: roundN(dk.irMax, 2),
          }
        : undefined,
      sess: [roundN(opts.sessionAhIn, 2), roundN(opts.sessionAhOut, 2)],
      fcd: opts.fullCycleDrawn !== null ? roundN(opts.fullCycleDrawn, 1) : undefined,
      u24: {
        wo: roundN(opts.usage24h.whOut24, 1),
        wi: roundN(opts.usage24h.whIn24, 1),
        ao: roundN(opts.usage24h.ahOut24, 2),
        ai: roundN(opts.usage24h.ahIn24, 2),
        p: opts.usage24h.pts,
        s: (opts.usage24h.src || 'log').slice(0, 12),
        h: roundN(opts.usage24h.spanH || 0, 1),
      },
      act: {
        in: opts.actual.init,
        soc: opts.actual.socPct !== null ? roundN(opts.actual.socPct, 1) : undefined,
        rem: opts.actual.remAh !== null ? roundN(opts.actual.remAh, 1) : undefined,
        cap: roundN(opts.actual.capEstAh || 300, 1),
        ai: roundN(opts.actual.ahIn, 2),
        ao: roundN(opts.actual.ahOut, 2),
        wi: roundN(opts.actual.whIn, 1),
        wo: roundN(opts.actual.whOut, 1),
        na: roundN(opts.actual.netAh, 2),
        nw: roundN(opts.actual.netWh, 1),
        rs: roundN(opts.actual.restSecs, 0),
        ocv: opts.actual.ocvSocPct !== null ? roundN(opts.actual.ocvSocPct, 1) : undefined,
        dr: opts.actual.driftVsBmsPct !== null ? roundN(opts.actual.driftVsBmsPct, 1) : undefined,
        st: (opts.actual.status || '').slice(0, 40),
        cal: (opts.actual.lastCalLabel || '').slice(0, 40),
      },
      lf: {
        c: roundN(opts.lifetime.conn, 0),
        ch: roundN(opts.lifetime.chg, 0),
        d: roundN(opts.lifetime.dis, 0),
        i: roundN(opts.lifetime.idle, 0),
        ai: roundN(opts.lifetime.ahIn, 2),
        ao: roundN(opts.lifetime.ahOut, 2),
        wi: roundN(opts.lifetime.whIn, 1),
        wo: roundN(opts.lifetime.whOut, 1),
        f: opts.lifetime.first || 0,
      },
      dev: opts.deviceInfo
        ? {
            vn: (opts.deviceInfo.vendor || '').slice(0, 20),
            hw: (opts.deviceInfo.hw || '').slice(0, 16),
            sw: (opts.deviceInfo.sw || '').slice(0, 16),
            po: opts.deviceInfo.pwron || 0,
            nm: (opts.deviceInfo.name || '').slice(0, 24),
            mf: (opts.deviceInfo.made || '').slice(0, 16),
            sn: (opts.deviceInfo.serial || '').slice(0, 20),
          }
        : undefined,
      id: {
        br: (opts.identity.brand || '').slice(0, 24),
        mo: (opts.identity.model || '').slice(0, 24),
        bt: (opts.identity.batch || '').slice(0, 20),
        dt: (opts.identity.date || '').slice(0, 16),
        rc: Math.max(500, opts.identity.cycles || 6000),
      },
      ir: {
        d: opts.dcir !== null ? roundN(opts.dcir, 3) : undefined,
        e: opts.irEvents,
        s: irSamples,
      },
      cellIr: irArr ? irArr.slice(0, 32).map((v) => roundN(v, 3)) : undefined,
    };
    const drEntries = Object.entries(opts.cellDriftSec)
      .filter(([, v]) => v >= 1)
      .slice(0, 32);
    if (drEntries.length > 0) {
      payload.dr = Object.fromEntries(drEntries.map(([k, v]) => [k, roundN(v, 0)]));
    }
    const raw = JSON.stringify(payload);
    return new TextEncoder().encode(raw).length <= 3800 ? raw : '';
  } catch {
    return '';
  }
}

export function parseRemoteExtras(raw?: string): RemoteExtras | null {
  if (!raw || typeof raw !== 'string') return null;
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? (parsed as RemoteExtras) : null;
  } catch {
    return null;
  }
}

export interface SavedMonitor {
  streamId: string;
  label: string;
  ownerId: string;
}

const STREAM_ID_REGEX = /^[a-zA-Z0-9_-]{16,64}$/;
export const REMOTE_STORAGE_KEYS = {
  hostStreamId: 'jk_remote_host_id',
  hostSeq: 'jk_remote_host_seq',
  watchStreamId: 'jk_remote_watch_id',
  intervalSec: 'jk_remote_interval_sec',
} as const;

export function normalizeStreamId(raw: string): string {
  const cleaned = raw.trim().replace(/^["'<>`]+|["'<>`]+$/g, '');
  const m = /[?&]watch=([a-zA-Z0-9_-]{16,64})/.exec(cleaned);
  return m ? m[1] : cleaned;
}

export function isValidStreamId(id: string): boolean {
  return STREAM_ID_REGEX.test(normalizeStreamId(id));
}

export function generateStreamId(): string {
  const alphabet = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';
  const bytes = new Uint8Array(20);
  crypto.getRandomValues(bytes);
  let out = 'jk-';
  for (let i = 0; i < bytes.length; i++) {
    out += alphabet[bytes[i] % alphabet.length];
  }
  return out;
}

function clamp(n: number, min: number, max: number): number {
  if (!Number.isFinite(n)) return min;
  return Math.max(min, Math.min(max, n));
}

function mapSeverity(sev: Severity): 'OK' | 'WARN' | 'CRITICAL' {
  if (sev === 'bd') return 'CRITICAL';
  if (sev === 'wn') return 'WARN';
  return 'OK';
}

export function buildStreamPayload(
  streamId: string,
  seq: number,
  deviceName: string,
  reading: BmsReading,
  settings: BmsSettings,
  warnings: ProtectionWarning[],
  severity: Severity,
  etaText: string,
  connState: string,
  extrasJson?: string,
): RemoteBmsStream {
  const cleanCells = reading.cells
    .slice(0, 32)
    .map((v) => clamp(Number(v.toFixed(3)), 0, 10));
  if (cleanCells.length === 0) cleanCells.push(0);

  const base: RemoteBmsStream = {
    streamId: streamId.trim().slice(0, 64),
    seq: clamp(Math.floor(seq), 1, 1000000000000),
    deviceName: (deviceName || 'JK BMS').slice(0, 48),
    cellCount: clamp(Math.round(settings.n), 1, 32),
    capacityAh: clamp(settings.cap, 1, 10000),
    ovp: clamp(settings.ovp, 1.0, 5.5),
    uvp: clamp(settings.uvp, 0.5, 5.0),
    packV: clamp(Number(reading.pv.toFixed(2)), 0, 250),
    cellSumV: clamp(Number(reading.sum.toFixed(2)), 0, 250),
    currentA: clamp(Number(reading.i.toFixed(2)), -1000, 1000),
    powerW: clamp(Number((reading.pv * reading.i).toFixed(1)), -100000, 100000),
    socPct: clamp(Math.round(reading.soc), 0, 100),
    remAh: clamp(Number(reading.rem.toFixed(2)), 0, 10000),
    nomAh: clamp(Number(reading.nom.toFixed(2)), 0, 10000),
    temp1C: clamp(Number(reading.t1.toFixed(1)), -60, 200),
    temp2C: clamp(Number(reading.t2.toFixed(1)), -60, 200),
    tempMosC: clamp(Number(reading.tmos.toFixed(1)), -60, 200),
    balanceA: clamp(Number(reading.bal.toFixed(3)), -50, 50),
    balanceActive: Boolean(reading.balActive),
    chargeOn: Boolean(reading.chg),
    dischargeOn: Boolean(reading.dis),
    cycles: clamp(Math.floor(reading.cyc), 0, 1000000),
    runtimeSec: clamp(Math.floor(reading.run), 0, 10000000000),
    sohPct: clamp(Math.round(reading.soh), 0, 255),
    totalCapAh: clamp(Number(reading.tcap.toFixed(1)), 0, 100000000),
    errorMask: clamp(Math.floor(reading.err), 0, 65535),
    spreadMv: clamp(Number(reading.sp.toFixed(1)), 0, 10000),
    highV: clamp(Number(reading.hi.toFixed(3)), 0, 10),
    lowV: clamp(Number(reading.lo.toFixed(3)), 0, 10),
    highIndex: clamp(Math.floor(reading.hiI), 0, 31),
    lowIndex: clamp(Math.floor(reading.loI), 0, 31),
    cells: cleanCells,
    severity: mapSeverity(severity),
    warningSummary: warnings.map((w) => w.title).join(' · ').slice(0, 300),
    etaText: (etaText || 'Standby').slice(0, 48),
    connState: (connState || 'Connected').slice(0, 32),
    updatedAtMs: Date.now(),
    hostPlatform: 'web',
  };
  if (extrasJson && new TextEncoder().encode(extrasJson).length <= 3800) {
    base.extrasJson = extrasJson;
  }
  return base;
}

export async function publishBmsStream(payload: RemoteBmsStream): Promise<void> {
  const path = `bms_streams/${payload.streamId}`;
  try {
    await setDoc(doc(db, 'bms_streams', payload.streamId), payload);
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, path);
  }
}

export function subscribeBmsStream(
  streamId: string,
  onData: (stream: RemoteBmsStream | null) => void,
  onError: (err: Error) => void,
): Unsubscribe {
  const cleanId = normalizeStreamId(streamId);
  const path = `bms_streams/${cleanId}`;
  return onSnapshot(
    doc(db, 'bms_streams', cleanId),
    (snap) => {
      if (!snap.exists()) {
        onData(null);
      } else {
        onData(snap.data() as RemoteBmsStream);
      }
    },
    (error) => {
      try {
        handleFirestoreError(error, OperationType.GET, path);
      } catch (wrapped) {
        onError(wrapped instanceof Error ? wrapped : new Error(String(wrapped)));
      }
    },
  );
}

export async function saveUserMonitor(streamId: string, label: string): Promise<void> {
  const uid = auth.currentUser?.uid;
  if (!uid) return;
  const cleanId = streamId.trim();
  const cleanLabel = (label.trim() || 'JK BMS').slice(0, 64);
  const path = `users/${uid}/monitors/${cleanId}`;
  try {
    const ref = doc(db, 'users', uid, 'monitors', cleanId);
    const existing = await getDoc(ref);
    if (existing.exists()) {
      await setDoc(
        ref,
        {
          streamId: cleanId,
          label: cleanLabel,
          ownerId: uid,
          createdAt: existing.data().createdAt,
          updatedAt: serverTimestamp(),
        },
      );
    } else {
      await setDoc(ref, {
        streamId: cleanId,
        label: cleanLabel,
        ownerId: uid,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
    }
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, path);
  }
}

export async function deleteUserMonitor(streamId: string): Promise<void> {
  const uid = auth.currentUser?.uid;
  if (!uid) return;
  const path = `users/${uid}/monitors/${streamId}`;
  try {
    await deleteDoc(doc(db, 'users', uid, 'monitors', streamId));
  } catch (error) {
    handleFirestoreError(error, OperationType.DELETE, path);
  }
}

export function subscribeUserMonitors(
  uid: string,
  onData: (monitors: SavedMonitor[]) => void,
  onError: (err: Error) => void,
): Unsubscribe {
  const path = `users/${uid}/monitors`;
  const q = query(collection(db, 'users', uid, 'monitors'), where('ownerId', '==', uid), limit(20));
  return onSnapshot(
    q,
    (snap) => {
      const items = snap.docs.map((d) => ({
        streamId: String(d.data().streamId ?? d.id),
        label: String(d.data().label ?? 'JK BMS'),
        ownerId: String(d.data().ownerId ?? uid),
      }));
      onData(items);
    },
    (error) => {
      try {
        handleFirestoreError(error, OperationType.LIST, path);
      } catch (wrapped) {
        onError(wrapped instanceof Error ? wrapped : new Error(String(wrapped)));
      }
    },
  );
}

export interface RemoteEpeverStream {
  streamId: string;
  seq: number;
  profile: string;
  chargingStage: string;
  pvVoltage: number;
  pvCurrent: number;
  pvPower: number;
  pvTodayKwh: number;
  pvTotalKwh: number;
  pvStatus: string;
  gridVoltage: number;
  gridCurrent: number;
  gridPower: number;
  gridTotalKwh: number;
  gridStatus: string;
  loadVoltage: number;
  loadCurrent: number;
  loadPower: number;
  loadTodayKwh: number;
  loadTotalKwh: number;
  loadStatus: string;
  batteryVoltage: number;
  batteryCurrent: number;
  batteryPower: number;
  batterySocPct: number;
  batteryTempC: number;
  inverterTempC: number;
  todayBatMinV: number;
  todayBatMaxV: number;
  updatedAtMs: number;
  hostPlatform: 'android' | 'web';
}

export function optNum(v: number | null | undefined, sentinel = -1): number {
  if (v === null || v === undefined || !Number.isFinite(v) || v <= sentinel + 0.5) {
    return NaN;
  }
  return v;
}

export function subscribeEpeverStream(
  streamId: string,
  onData: (stream: RemoteEpeverStream | null) => void,
  onError: (err: Error) => void,
): Unsubscribe {
  const cleanId = normalizeStreamId(streamId);
  const path = `epever_streams/${cleanId}`;
  return onSnapshot(
    doc(db, 'epever_streams', cleanId),
    (snap) => {
      if (!snap.exists()) {
        onData(null);
      } else {
        onData(snap.data() as RemoteEpeverStream);
      }
    },
    (error) => {
      try {
        handleFirestoreError(error, OperationType.GET, path);
      } catch (wrapped) {
        onError(wrapped instanceof Error ? wrapped : new Error(String(wrapped)));
      }
    },
  );
}

export function buildWatchUrl(streamId: string): string {
  const base = window.location.origin + window.location.pathname;
  return `${base}?watch=${encodeURIComponent(streamId.trim())}`;
}
