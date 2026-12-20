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
import type { BmsReading, BmsSettings, ProtectionWarning, Severity } from '../bms/types';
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
} as const;

export function isValidStreamId(id: string): boolean {
  return STREAM_ID_REGEX.test(id.trim());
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
): RemoteBmsStream {
  const cleanCells = reading.cells
    .slice(0, 32)
    .map((v) => clamp(Number(v.toFixed(3)), 0, 10));
  if (cleanCells.length === 0) cleanCells.push(0);

  return {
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
  const cleanId = streamId.trim();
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
  const cleanId = streamId.trim();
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
