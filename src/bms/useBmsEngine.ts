import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  fireBrowserNotification,
  formatStatusReport,
  getBrowserNotificationPermission,
  playAlertChime,
  requestBrowserNotificationPermission,
  resetLastWorkingRoute,
  sendExternalMessage,
} from './notify';
import {
  buildReadOnlyCommand,
  computeEtaText,
  computeUsage24h,
  decodeTelemetryFrame,
  evaluateCells,
  evaluateProtectionWarnings,
  formatHexPreview,
  lfpCellOcvToSoc,
  parseDeviceInfoFrame,
} from './protocol';
import { formatDateTimeCsv, readJson, todayKey, writeJson } from './storage';
import {
  type ActualEngineConfig,
  type ActualEngineState,
  type AlertLogEntry,
  type BatteryIdentity,
  type BmsDeviceInfo,
  type BmsReading,
  type BmsSettings,
  type CapacityTestRecord,
  type ConnState,
  type DayRecord,
  DEFAULT_ACTUAL,
  DEFAULT_ACTUAL_CFG,
  DEFAULT_BMS_SETTINGS,
  DEFAULT_IDENTITY,
  DEFAULT_LIFETIME,
  DEFAULT_NOTIFY_SETTINGS,
  type IrDayRecord,
  type LifetimeStats,
  type NotifySettings,
  STORAGE_KEYS,
  type TcapSample,
} from './types';

interface BluetoothCharacteristicLike {
  startNotifications: () => Promise<void>;
  writeValue: (data: BufferSource) => Promise<void>;
  addEventListener: (type: string, listener: (ev: Event) => void) => void;
  removeEventListener: (type: string, listener: (ev: Event) => void) => void;
  value?: DataView;
}

interface BluetoothDeviceLike {
  id?: string;
  name?: string;
  gatt?: {
    connected: boolean;
    connect: () => Promise<{
      getPrimaryService: (service: number) => Promise<{
        getCharacteristic: (characteristic: number) => Promise<BluetoothCharacteristicLike>;
      }>;
    }>;
  };
  addEventListener: (type: string, listener: () => void) => void;
  removeEventListener: (type: string, listener: () => void) => void;
}

interface SavedSnapshot {
  reading: BmsReading;
  pwrHist: number[];
  rawHex: string;
  lastRxAt: number;
  deviceName: string;
}

interface SavedDevice {
  id: string;
  name: string;
}

function getBluetoothApi(): {
  requestDevice: (opts: { acceptAllDevices: boolean; optionalServices: number[] }) => Promise<BluetoothDeviceLike>;
  getDevices?: () => Promise<BluetoothDeviceLike[]>;
} | null {
  const nav = navigator as Navigator & {
    bluetooth?: {
      requestDevice: (opts: { acceptAllDevices: boolean; optionalServices: number[] }) => Promise<BluetoothDeviceLike>;
      getDevices?: () => Promise<BluetoothDeviceLike[]>;
    };
  };
  return nav.bluetooth ?? null;
}

export function useBmsEngine() {
  const [settings, setSettings] = useState<BmsSettings>(() => ({
    ...DEFAULT_BMS_SETTINGS,
    ...(readJson<Partial<BmsSettings>>(STORAGE_KEYS.cfg) || {}),
  }));
  const [notify, setNotify] = useState<NotifySettings>(() => ({
    ...DEFAULT_NOTIFY_SETTINGS,
    ...(readJson<Partial<NotifySettings>>(STORAGE_KEYS.notif) || {}),
  }));
  const [identity, setIdentity] = useState<BatteryIdentity>(() => ({
    ...DEFAULT_IDENTITY,
    ...(readJson<Partial<BatteryIdentity>>(STORAGE_KEYS.id) || {}),
  }));

  const [days, setDays] = useState<Record<string, DayRecord>>(
    () => readJson<Record<string, DayRecord>>(STORAGE_KEYS.days) || {},
  );
  const [cellDriftSec, setCellDriftSec] = useState<Record<number, number>>(
    () => readJson<Record<number, number>>(STORAGE_KEYS.cellDrift) || {},
  );
  const [log, setLog] = useState<number[][]>(() => {
    const raw = readJson<number[][]>(STORAGE_KEYS.log);
    return Array.isArray(raw) ? raw : [];
  });
  const [ir, setIr] = useState<Record<string, IrDayRecord>>(() => {
    const raw = readJson<Record<string, IrDayRecord>>(STORAGE_KEYS.ir) || {};
    const cleaned: Record<string, IrDayRecord> = {};
    Object.keys(raw).forEach((k) => {
      if (!k.startsWith('9999')) cleaned[k] = raw[k];
    });
    return cleaned;
  });
  const [capTests, setCapTests] = useState<CapacityTestRecord[]>(() => {
    const raw = readJson<CapacityTestRecord[]>(STORAGE_KEYS.ct);
    return Array.isArray(raw) ? raw : [];
  });
  const [tcapHist, setTcapHist] = useState<TcapSample[]>(() => {
    const raw = readJson<TcapSample[]>(STORAGE_KEYS.tcap);
    return Array.isArray(raw) ? raw : [];
  });
  const [lifetime, setLifetime] = useState<LifetimeStats>(() => ({
    ...DEFAULT_LIFETIME,
    ...(readJson<Partial<LifetimeStats>>(STORAGE_KEYS.life) || {}),
  }));
  const [deviceInfo, setDeviceInfo] = useState<BmsDeviceInfo | null>(
    () => readJson<BmsDeviceInfo>(STORAGE_KEYS.info),
  );
  const [actual, setActual] = useState<ActualEngineState>(() => ({
    ...DEFAULT_ACTUAL,
    ...(readJson<Partial<ActualEngineState>>(STORAGE_KEYS.actual) || {}),
  }));
  const [actualCfg, setActualCfg] = useState<ActualEngineConfig>(() => ({
    ...DEFAULT_ACTUAL_CFG,
    ...(readJson<Partial<ActualEngineConfig>>(STORAGE_KEYS.actualCfg) || {}),
  }));
  const [alertLog, setAlertLog] = useState<AlertLogEntry[]>(() => {
    const raw = readJson<AlertLogEntry[]>(STORAGE_KEYS.alerts);
    return Array.isArray(raw) ? raw : [];
  });

  const savedSnap = useMemo(() => readJson<SavedSnapshot>(STORAGE_KEYS.lastSnapshot), []);
  const savedDevice = useMemo(() => readJson<SavedDevice>(STORAGE_KEYS.lastDevice), []);

  const [connState, setConnState] = useState<ConnState>('disconnected');
  const [connMessage, setConnMessage] = useState<string>(
    savedDevice?.name
      ? `Last paired with ${savedDevice.name}. Tap Connect BMS to resume live stream.`
      : 'Close the official JK app first, then connect over Bluetooth.',
  );
  const [deviceName, setDeviceName] = useState<string>(
    savedSnap?.deviceName || savedDevice?.name || '',
  );
  const [lastReading, setLastReading] = useState<BmsReading | null>(
    savedSnap?.reading ?? null,
  );
  const [lastRxAt, setLastRxAt] = useState<number>(savedSnap?.lastRxAt ?? 0);
  const [rawHex, setRawHex] = useState<string>(
    savedSnap?.rawHex || 'No 300-byte BMS frame captured yet.',
  );
  const [pwrHist, setPwrHist] = useState<number[]>(
    Array.isArray(savedSnap?.pwrHist) ? savedSnap.pwrHist : [],
  );
  const [sessionAhIn, setSessionAhIn] = useState<number>(0);
  const [sessionAhOut, setSessionAhOut] = useState<number>(0);
  const [dcir, setDcir] = useState<number | null>(null);
  const [irEvents, setIrEvents] = useState<number>(0);
  const [fullCycleDrawn, setFullCycleDrawn] = useState<number | null>(null);
  const [keepAwakeOn, setKeepAwakeOn] = useState<boolean>(false);
  const [nextReportLabel, setNextReportLabel] = useState<string>('–');
  const [reportStatus, setReportStatus] = useState<string>('Idle');
  const [diagLines, setDiagLines] = useState<string[]>([
    'Proxy diagnostic log ready. Enter Bot Token + Chat ID and click Test Telegram & Proxy.',
  ]);
  const [notifPerm, setNotifPerm] = useState<NotificationPermission | 'unsupported'>(() =>
    getBrowserNotificationPermission(),
  );
  const [toast, setToast] = useState<{ text: string; tone: 'ok' | 'wn' | 'bd' } | null>(null);

  // Mutable refs for high-frequency BLE callbacks
  const settingsRef = useRef(settings);
  const notifyRef = useRef(notify);
  const daysRef = useRef(days);
  const cellDriftRef = useRef(cellDriftSec);
  const logRef = useRef(log);
  const irRef = useRef(ir);
  const ctRef = useRef(capTests);
  const tcapRef = useRef(tcapHist);
  const lifeRef = useRef(lifetime);
  const actualRef = useRef(actual);
  const actualCfgRef = useRef(actualCfg);
  const lastRef = useRef<BmsReading | null>(null);
  const prevRef = useRef<BmsReading | null>(null);
  const prev2Ref = useRef<BmsReading | null>(null);
  const bufRef = useRef<number[]>([]);
  const hiCRef = useRef<Record<number, number>>({});
  const loCRef = useRef<Record<number, number>>({});
  const fullCycleRef = useRef<{ drawn: number; at: number; n: number; T: number; I: number } | null>(null);
  const chRef = useRef<BluetoothCharacteristicLike | null>(null);
  const devRef = useRef<BluetoothDeviceLike | null>(null);
  const pollTmRef = useRef<number | null>(null);
  const lastSnapSaveRef = useRef<number>(0);
  const pwrHistRef = useRef<number[]>(Array.isArray(savedSnap?.pwrHist) ? savedSnap.pwrHist : []);
  const rawHexRef = useRef<string>(savedSnap?.rawHex || 'No 300-byte BMS frame captured yet.');
  const deviceNameRef = useRef<string>(savedSnap?.deviceName || savedDevice?.name || '');
  const autoTriedRef = useRef<boolean>(false);
  const retryTmRef = useRef<number | null>(null);
  const lostAtRef = useRef<number>(0);
  const lastRxAtRef = useRef<number>(0);
  const lastLogRef = useRef<number>(0);
  const lastSaveRef = useRef<number>(0);
  const lastSentRef = useRef<number>(0);
  const lastAlertRef = useRef<number>(0);
  const alertSigRef = useRef<string>('');
  const dcirRef = useRef<number | null>(null);
  const emaCurrentRef = useRef<number | null>(null);
  const wakeLockRef = useRef<WakeLockSentinel | null>(null);
  const audioCtxRef = useRef<AudioContext | null>(null);
  const silentAudioRef = useRef<HTMLAudioElement | null>(null);
  const keepAwakeRef = useRef<boolean>(false);

  settingsRef.current = settings;
  notifyRef.current = notify;
  daysRef.current = days;
  cellDriftRef.current = cellDriftSec;
  logRef.current = log;
  irRef.current = ir;
  ctRef.current = capTests;
  tcapRef.current = tcapHist;
  lifeRef.current = lifetime;
  actualRef.current = actual;
  actualCfgRef.current = actualCfg;
  keepAwakeRef.current = keepAwakeOn;

  const bluetoothSupported = useMemo(() => Boolean(getBluetoothApi()), []);

  const showToast = useCallback((text: string, tone: 'ok' | 'wn' | 'bd' = 'ok') => {
    setToast({ text, tone });
    window.setTimeout(() => {
      setToast((prev) => (prev?.text === text ? null : prev));
    }, 3500);
  }, []);

  const appendDiag = useCallback((line: string) => {
    const ts = new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    setDiagLines((prev) => [...prev.slice(-8), `[${ts}] ${line}`]);
  }, []);

  const pushAlertEntry = useCallback(
    (severity: 'ok' | 'wn' | 'bd', title: string, detail: string) => {
      const entry: AlertLogEntry = {
        id: `${Date.now()}_${Math.random().toString(36).slice(2, 7)}`,
        t: Date.now(),
        severity,
        title,
        detail,
        acknowledged: false,
      };
      setAlertLog((prev) => {
        const next = [entry, ...prev].slice(0, 100);
        writeJson(STORAGE_KEYS.alerts, next);
        return next;
      });
    },
    [],
  );

  const saveAll = useCallback(() => {
    writeJson(STORAGE_KEYS.days, daysRef.current);
    writeJson(STORAGE_KEYS.cellDrift, cellDriftRef.current);
    writeJson(STORAGE_KEYS.log, logRef.current);
    writeJson(STORAGE_KEYS.life, lifeRef.current);
    writeJson(STORAGE_KEYS.tcap, tcapRef.current);
    writeJson(STORAGE_KEYS.actual, actualRef.current);
    writeJson(STORAGE_KEYS.actualCfg, actualCfgRef.current);
    const cleanedIr: Record<string, IrDayRecord> = {};
    Object.keys(irRef.current).forEach((k) => {
      if (!k.startsWith('9999')) cleanedIr[k] = irRef.current[k];
    });
    writeJson(STORAGE_KEYS.ir, cleanedIr);
  }, []);

  const updateSettings = useCallback((patch: Partial<BmsSettings>) => {
    setSettings((prev) => {
      const next = { ...prev, ...patch };
      next.n = Math.max(1, Math.min(32, next.n || 16));
      next.ir_step = Math.max(5, next.ir_step || 15);
      next.drift_warn = Math.max(5, next.drift_warn || 25);
      next.drift_crit = Math.max(next.drift_warn + 5, next.drift_crit || 60);
      writeJson(STORAGE_KEYS.cfg, next);
      return next;
    });
  }, []);

  const updateNotify = useCallback((patch: Partial<NotifySettings>) => {
    setNotify((prev) => {
      const next = { ...prev, ...patch };
      if (patch.iv !== undefined) next.iv = Math.max(1, patch.iv || 30);
      if (patch.tg_proxy !== undefined) next.tg_proxy = patch.tg_proxy.trim().replace(/\/+$/, '');
      if (patch.proxy_preset !== undefined || patch.tg_proxy !== undefined) {
        resetLastWorkingRoute();
      }
      writeJson(STORAGE_KEYS.notif, next);
      return next;
    });
  }, []);

  const updateIdentity = useCallback((patch: Partial<BatteryIdentity>) => {
    setIdentity((prev) => {
      const next = { ...prev, ...patch };
      if (patch.cycles !== undefined) next.cycles = Math.max(500, patch.cycles || 6000);
      writeJson(STORAGE_KEYS.id, next);
      return next;
    });
  }, []);

  const sendReadCmd = useCallback((cmd: 0x96 | 0x97) => {
    if (!chRef.current) return Promise.resolve();
    const packet = buildReadOnlyCommand(cmd);
    return chRef.current.writeValue(packet as unknown as BufferSource).catch(() => {});
  }, []);

  const keepAwake = useCallback(async (on: boolean) => {
    setKeepAwakeOn(on);
    keepAwakeRef.current = on;
    try {
      if (on && 'wakeLock' in navigator) {
        const sentinel = await navigator.wakeLock.request('screen');
        sentinel.addEventListener('release', () => {
          if (keepAwakeRef.current && document.visibilityState === 'visible') {
            navigator.wakeLock.request('screen').then((s2) => {
              wakeLockRef.current = s2;
            }).catch(() => {});
          }
        });
        wakeLockRef.current = sentinel;
      } else if (!on && wakeLockRef.current) {
        await wakeLockRef.current.release();
        wakeLockRef.current = null;
      }
    } catch {
      // Wake lock unavailable or denied
    }
  }, []);

  const startSleepGuard = useCallback(() => {
    if (notifyRef.current.bg === '0') return;
    try {
      if (!audioCtxRef.current) {
        const AudioCtx =
          window.AudioContext ||
          (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
        if (AudioCtx) {
          const ctx = new AudioCtx();
          const osc = ctx.createOscillator();
          const gain = ctx.createGain();
          gain.gain.value = 1e-5;
          osc.connect(gain);
          gain.connect(ctx.destination);
          osc.start();
          audioCtxRef.current = ctx;
        }
      }
      if (audioCtxRef.current?.state === 'suspended') {
        audioCtxRef.current.resume().catch(() => {});
      }
      if (!silentAudioRef.current) {
        const wav = 'data:audio/wav;base64,UklGRigAAABXQVZFZm10IBIAAAABAAEARKwAAIhYAQACABAAAABkYXRhAgAAAAEA';
        const audio = new Audio(wav);
        audio.loop = true;
        audio.volume = 0.01;
        silentAudioRef.current = audio;
      }
      silentAudioRef.current.play().catch(() => {});
    } catch {
      // Ignore audio failures
    }
  }, []);

  const stopSleepGuard = useCallback(() => {
    try {
      if (audioCtxRef.current?.state === 'running') audioCtxRef.current.suspend().catch(() => {});
      if (silentAudioRef.current) silentAudioRef.current.pause();
    } catch {
      // Ignore
    }
  }, []);

  useEffect(() => {
    if (notify.bg === '0') stopSleepGuard();
  }, [notify.bg, stopSleepGuard]);

  const processReading = useCallback(
    (r: BmsReading) => {
      const S = settingsRef.current;
      const N = notifyRef.current;
      const prev = prevRef.current;
      const prev2 = prev2Ref.current;
      const dk = todayKey();

      // Update Daily Energy & IR
      const nextDays = { ...daysRef.current };
      const d: DayRecord = nextDays[dk]
        ? { ...nextDays[dk] }
        : { n: 0, ai: 0, ao: 0, wi: 0, wo: 0, sp: 0, hi: 0, lo: 9, pk: 0, tm: 0, jump: 0, irMax: 0 };

      let nextIr = irRef.current;
      let nextDcir = dcirRef.current;
      let irAdded = false;

      if (prev) {
        const dt = Math.max(0, Math.min((r.t - prev.t) / 3600000, 0.005));
        const avgI = (prev.i + r.i) / 2;
        const avgV = (prev.pv + r.pv) / 2;
        if (dt > 0) {
          if (avgI > 0.15) {
            const ah = avgI * dt;
            d.ai += ah;
            d.wi += ah * avgV;
            setSessionAhIn((v) => v + ah);
          } else if (avgI < -0.15) {
            const ah = -avgI * dt;
            d.ao += ah;
            d.wo += ah * avgV;
            setSessionAhOut((v) => v + ah);
          }
          if (fullCycleRef.current) {
            if (Math.abs(avgI) > 0.15) {
              fullCycleRef.current.drawn -= avgI * dt;
            }
            fullCycleRef.current.n++;
            fullCycleRef.current.T += r.t1;
            fullCycleRef.current.I += avgI;
            setFullCycleDrawn(fullCycleRef.current.drawn);
          }
        }

        if (prev2) {
          const stepThresh = Math.max(20, S.ir_step || 20);
          const A = prev2;
          const B = prev;
          const dtAB = B.t - A.t;
          const dtBR = r.t - B.t;
          const dtAR = r.t - A.t;
          const diAB = B.i - A.i;
          const diAR = r.i - A.i;

          // Case 1: 1-frame step (A -> B) with steady plateau at r
          const steadyStep =
            dtAB > 0 &&
            dtAB < 8000 &&
            dtBR >= 0 &&
            dtBR < 8000 &&
            Math.abs(diAB) >= stepThresh &&
            Math.abs(r.i - B.i) <= Math.max(4, Math.abs(diAB) * 0.15);

          // Case 2: 2-frame ramp step (A -> B -> r where B lies between A and r)
          const rampStep =
            !steadyStep &&
            dtAB > 0 &&
            dtBR > 0 &&
            dtAR < 10000 &&
            Math.abs(diAR) >= stepThresh &&
            (B.i - A.i) * (r.i - B.i) >= 0;

          // Skip when balancer is active so sense-lead drop (I_bal × R_wire) does not corrupt cell IR
          const balancerQuiet = !A.balActive && !B.balActive && !r.balActive;

          if (balancerQuiet && (steadyStep || rampStep)) {
            const end = steadyStep ? B : r;
            const di = steadyStep ? diAB : diAR;
            // Algebraically identical to discharge-positive R = (V1 - V2) / (I2 - I1)
            const inst = (Math.abs((end.pv - A.pv) / di) / Math.max(1, S.n)) * 1000;
            if (Number.isFinite(inst) && inst >= 0.02 && inst <= 8.0) {
              const tf = Math.max(0.75, Math.min(1.8, 1 + 0.02 * (25 - end.t1)));
              let validCells = 0;
              const sample = end.cells.map((v, j) => {
                const aV = A.cells[j];
                if (aV === undefined || Math.abs(v - aV) < 0.0015) return -1;
                const rc = (((v - aV) / di) * 1000) / tf;
                if (Number.isFinite(rc) && rc >= 0.02 && rc <= 8.0) {
                  validCells++;
                  return +rc.toFixed(3);
                }
                return -1;
              });
              const minRequired = Math.max(1, Math.ceil(end.cells.length * 0.75));
              if (validCells >= minRequired) {
                nextDcir = nextDcir ? nextDcir * 0.85 + inst * 0.15 : inst;
                dcirRef.current = nextDcir;
                setDcir(nextDcir);
                setIrEvents((v) => v + 1);
                d.irMax = Math.max(d.irMax || 0, inst);

                const existing = irRef.current[dk] || {
                  n: 0,
                  b: 0,
                  a: end.cells.map(() => 0),
                  s: [],
                };
                const a = existing.a.map((val, j) =>
                  sample[j] >= 0.02 ? val + ((end.cells[j] - A.cells[j]) * di) / tf : val,
                );
                const s = [...(existing.s || []), sample].slice(-60);
                nextIr = {
                  ...irRef.current,
                  [dk]: { n: existing.n + 1, b: existing.b + di * di, a, s },
                };
                irRef.current = nextIr;
                irAdded = true;
              }
            }
          }
        }
        if (Math.abs(r.soc - prev.soc) >= 5) d.jump++;
      }

      d.n++;
      d.sp = Math.max(d.sp, r.sp);
      d.hi = Math.max(d.hi, r.hi);
      d.lo = Math.min(d.lo, r.lo);
      d.pk = Math.max(d.pk, Math.abs(r.i * r.pv));
      d.tm = Math.max(d.tm, r.t1);
      nextDays[dk] = d;
      daysRef.current = nextDays;
      setDays(nextDays);
      if (irAdded) setIr(nextIr);

      hiCRef.current[r.hiI] = (hiCRef.current[r.hiI] || 0) + 1;
      loCRef.current[r.loI] = (loCRef.current[r.loI] || 0) + 1;

      if (prev) {
        const dtSecDrift = Math.max(0, Math.min((r.t - prev.t) / 1000, 30));
        if (dtSecDrift > 0) {
          const avgV = r.sum / Math.max(1, r.cells.length);
          let driftChanged = false;
          const nextDrift = { ...cellDriftRef.current };
          r.cells.forEach((v, idx) => {
            if (Math.abs(v - avgV) * 1000 >= S.drift_warn) {
              nextDrift[idx] = (nextDrift[idx] || 0) + dtSecDrift;
              driftChanged = true;
            }
          });
          if (driftChanged) {
            cellDriftRef.current = nextDrift;
            setCellDriftSec(nextDrift);
          }
        }
      }

      if (r.hi >= S.ovp - 0.015 && Math.abs(r.i) < 2) {
        fullCycleRef.current = { drawn: 0, at: r.t, n: 0, T: 0, I: 0 };
        setFullCycleDrawn(0);
      } else if (
        fullCycleRef.current &&
        r.i < -1 &&
        r.lo <= S.uvp + 0.03 &&
        fullCycleRef.current.drawn > S.cap * 0.65 &&
        fullCycleRef.current.drawn <= S.cap * 1.12 &&
        fullCycleRef.current.n > 0
      ) {
        const fc = fullCycleRef.current;
        const nextCt = [...ctRef.current, { t: r.t, ah: fc.drawn, T: fc.T / fc.n, I: fc.I / fc.n }];
        ctRef.current = nextCt;
        setCapTests(nextCt);
        writeJson(STORAGE_KEYS.ct, nextCt);
        fullCycleRef.current = null;
        setFullCycleDrawn(null);
      }

      // Lifetime stats (trapezoidal integration with shunt noise deadband)
      if (prev) {
        const ds = Math.max(0, Math.min((r.t - prev.t) / 1000, 15));
        if (ds > 0) {
          const avgI = (prev.i + r.i) / 2;
          const avgV = (prev.pv + r.pv) / 2;
          const dHr = ds / 3600;
          const lf = { ...lifeRef.current };
          lf.conn += ds;
          if (!lf.first) lf.first = prev.t;
          if (avgI > 0.5) lf.chg += ds;
          else if (avgI < -0.5) lf.dis += ds;
          else lf.idle += ds;
          if (avgI > 0.15) {
            lf.ahIn += avgI * dHr;
            lf.whIn += avgI * avgV * dHr;
          } else if (avgI < -0.15) {
            lf.ahOut += -avgI * dHr;
            lf.whOut += -avgI * avgV * dHr;
          }
          lifeRef.current = lf;
          setLifetime(lf);
        }
      }

      // BMS tcap history for 24h energy
      if (r.tcap > 0 && r.tcap < 1e7) {
        const hist = tcapRef.current;
        const lastT = hist.length ? hist[hist.length - 1].t : 0;
        if (r.t - lastT > 300000 || !hist.length) {
          let nextHist = [...hist, { t: r.t, tcap: +r.tcap.toFixed(3), pv: +r.pv.toFixed(2) }];
          const cut48 = r.t - 172800000;
          if (nextHist.length > 600) nextHist = nextHist.filter((x) => x.t >= cut48);
          tcapRef.current = nextHist;
          setTcapHist(nextHist);
        }
      }

      // Periodic sample log (every 60s for clean Excel-friendly history)
      if (r.t - lastLogRef.current > 60000) {
        lastLogRef.current = r.t;
        const row = [
          Math.round(r.t / 1000),
          +r.pv.toFixed(2),
          +r.i.toFixed(2),
          r.soc,
          +r.rem.toFixed(1),
          +r.t1.toFixed(1),
          ...r.cells.map((x) => +x.toFixed(3)),
        ];
        const nextLog = [...logRef.current, row];
        if (nextLog.length > 10000) nextLog.splice(0, 500);
        logRef.current = nextLog;
        setLog(nextLog);
      }

      // Independent Actual Charge & Discharge Engine (trapezoidal integration)
      const act = { ...actualRef.current };
      const actCfg = { ...actualCfgRef.current };
      const nomCap = Math.max(1, S.cap || 300);
      const nCells = Math.max(1, S.n || 16);
      if (!act.capEstAh) act.capEstAh = nomCap;
      const ocvSoc = lfpCellOcvToSoc(r.sum / nCells);
      act.ocvSocPct = ocvSoc;

      if (!act.init) {
        act.init = true;
        act.lastT = r.t;
        act.lastI = r.i;
        act.lastV = r.pv;
        const seedSoc =
          actCfg.manualSoc !== null && !Number.isNaN(actCfg.manualSoc)
            ? Math.max(0, Math.min(100, actCfg.manualSoc))
            : r.soc >= 1 && r.soc <= 100
              ? r.soc
              : ocvSoc;
        act.socPct = seedSoc;
        act.remAh = (seedSoc / 100) * act.capEstAh;
        act.lastCalLabel =
          actCfg.manualSoc !== null ? 'Manual seed' : 'Seeded once (awaiting OCV anchor)';
        writeJson(STORAGE_KEYS.actual, act);
      } else {
        const dtSec = Math.max(0, Math.min((r.t - act.lastT) / 1000, 30));
        if (dtSec > 0) {
          const iAvg = (act.lastI + r.i) / 2;
          const vAvg = (act.lastV + r.pv) / 2;
          const dtHr = dtSec / 3600;
          if (Math.abs(iAvg) <= 0.15) {
            act.restSecs += dtSec;
            act.status = 'Resting (deadband)';
          } else if (iAvg > 0.15) {
            const dAhIn = iAvg * dtHr;
            const dWhIn = vAvg * dAhIn;
            act.ahIn += dAhIn;
            act.whIn += dWhIn;
            act.netAh += dAhIn;
            act.netWh += dWhIn;
            act.remAh = (act.remAh ?? 0) + dAhIn * actCfg.coulombEff;
            act.restSecs = 0;
            act.status = 'Charging (trapezoidal ∫I·dt)';
          } else {
            const absI = Math.abs(iAvg);
            const peukertFactor = Math.pow(
              Math.max(absI, 0.1) / Math.max(nomCap * 0.05, 1),
              actCfg.peukert - 1,
            );
            const effFactor = Math.min(1.25, Math.max(1.0, peukertFactor));
            const dAhOut = absI * dtHr;
            const dWhOut = vAvg * dAhOut;
            act.ahOut += dAhOut;
            act.whOut += dWhOut;
            act.netAh -= dAhOut;
            act.netWh -= dWhOut;
            act.remAh = (act.remAh ?? 0) - dAhOut * effFactor;
            if (absI < 1.0) act.restSecs += dtSec;
            else act.restSecs = 0;
            act.status = absI < 1.0 ? 'Resting / light load' : 'Discharging (∫I·dt + Peukert)';
          }

          if (r.hi >= S.ovp - 0.01 && Math.abs(r.i) < 6) {
            act.remAh = act.capEstAh;
            act.socPct = 100;
            act.lastCalLabel = 'Anchored 100% @ OVP';
            actCfg.lastCalAt = r.t;
          } else if (r.lo <= S.uvp + 0.01 && r.i <= 0) {
            act.remAh = 0;
            act.socPct = 0;
            act.lastCalLabel = 'Anchored 0% @ UVP';
            actCfg.lastCalAt = r.t;
          } else if (act.restSecs >= 900 && Math.abs(r.i) < 0.5) {
            const targetRem = (ocvSoc / 100) * act.capEstAh;
            act.remAh = (act.remAh ?? 0) * 0.98 + targetRem * 0.02;
            act.lastCalLabel = 'Soft OCV trim (15m rest)';
          }

          act.remAh = Math.max(0, Math.min(act.capEstAh, act.remAh ?? 0));
          act.socPct = (act.remAh / act.capEstAh) * 100;
          act.driftVsBmsPct = act.socPct - r.soc;
          act.samples++;
          act.lastT = r.t;
          act.lastI = r.i;
          act.lastV = r.pv;
          if (act.samples % 10 === 0) {
            writeJson(STORAGE_KEYS.actual, act);
            writeJson(STORAGE_KEYS.actualCfg, actCfg);
          }
        }
      }
      actualRef.current = act;
      actualCfgRef.current = actCfg;
      setActual(act);
      setActualCfg(actCfg);

      prev2Ref.current = prev;
      prevRef.current = r;
      lastRef.current = r;
      setLastReading(r);
      const nextPwrHist = [...pwrHistRef.current.slice(-89), r.pv * r.i];
      pwrHistRef.current = nextPwrHist;
      setPwrHist(nextPwrHist);

      // Persist last reading snapshot every 5s so page refreshes preserve live view
      if (r.t - lastSnapSaveRef.current > 5000) {
        lastSnapSaveRef.current = r.t;
        writeJson(STORAGE_KEYS.cellDrift, cellDriftRef.current);
        writeJson(STORAGE_KEYS.lastSnapshot, {
          reading: r,
          pwrHist: nextPwrHist,
          rawHex: rawHexRef.current,
          lastRxAt: lastRxAtRef.current || r.t,
          deviceName: deviceNameRef.current,
        } satisfies SavedSnapshot);
      }

      if (r.t - lastSaveRef.current > 60000) {
        lastSaveRef.current = r.t;
        saveAll();
      }

      // Smoothed current EMA for steady, accurate ETA
      const prevEma = emaCurrentRef.current;
      const nextEma =
        prevEma === null || prevEma * r.i < 0 || Math.abs(r.i - prevEma) > 15
          ? r.i
          : prevEma * 0.75 + r.i * 0.25;
      emaCurrentRef.current = nextEma;

      // Protection Warning & Notification Dispatch
      const cellEvals = evaluateCells(r, S, irRef.current, hiCRef.current, loCRef.current);
      const { warnings, severity } = evaluateProtectionWarnings(r, S, cellEvals);
      const eta = computeEtaText(r, S.cap, 5, nextEma);
      const u24 = computeUsage24h(tcapRef.current, logRef.current, r);
      const now = Date.now();

      if (!lastSentRef.current) {
        lastSentRef.current = now;
        if (N.m !== 'none') {
          sendExternalMessage(
            N,
            formatStatusReport(r, cellEvals, eta, u24, nextDcir, 'monitoring started'),
            appendDiag,
          ).catch(() => {});
        }
      }

      const isCritical = severity === 'bd' || r.soc <= S.low_soc;
      const sig = warnings.map((w) => w.title).join('|') + (r.soc <= S.low_soc ? '|low' : '');

      if (isCritical && (sig !== alertSigRef.current || now - lastAlertRef.current > 9e5)) {
        alertSigRef.current = sig;
        lastAlertRef.current = now;
        lastSentRef.current = now;
        const summary = warnings.map((w) => w.title).join(' · ') || 'Critical battery alert';
        pushAlertEntry('bd', 'Battery protection alert', summary);
        if (N.browserNotify) {
          fireBrowserNotification('JK BMS Protection Alert', summary, 'jk-bms-crit');
        }
        if (N.soundAlert) playAlertChime(true);
        if (N.m !== 'none') {
          sendExternalMessage(
            N,
            `ALERT\n${warnings.map((w) => w.title).join('\n')}\n\n${formatStatusReport(r, cellEvals, eta, u24, nextDcir, 'alert')}`,
            appendDiag,
          ).catch(() => {});
        }
      } else if (!isCritical && alertSigRef.current) {
        alertSigRef.current = '';
        pushAlertEntry('ok', 'Protection status cleared', 'All battery readings returned to safe bounds.');
        if (N.browserNotify) {
          fireBrowserNotification('JK BMS Normal', 'All battery readings returned to safe bounds.', 'jk-bms-ok');
        }
        if (N.m !== 'none') {
          sendExternalMessage(
            N,
            `OK\n\n${formatStatusReport(r, cellEvals, eta, u24, nextDcir, 'normal')}`,
            appendDiag,
          ).catch(() => {});
        }
      } else if (N.m !== 'none' && now - lastSentRef.current >= N.iv * 6e4) {
        lastSentRef.current = now;
        sendExternalMessage(
          N,
          formatStatusReport(r, cellEvals, eta, u24, nextDcir, `${N.iv}m`),
          appendDiag,
        ).catch(() => {});
      }
    },
    [appendDiag, pushAlertEntry, saveAll],
  );

  const onRx = useCallback(
    (ev: Event) => {
      const target = ev.target as unknown as BluetoothCharacteristicLike;
      if (!target.value) return;
      const v = new Uint8Array(target.value.buffer, target.value.byteOffset, target.value.byteLength);
      if (v[0] === 0x55 && v[1] === 0xaa && v[2] === 0xeb && v[3] === 0x90) {
        bufRef.current = [];
      }
      bufRef.current.push(...v);
      if (bufRef.current.length >= 300) {
        const frame = Uint8Array.from(bufRef.current.slice(0, 300));
        bufRef.current = [];
        const now = Date.now();
        lastRxAtRef.current = now;
        setLastRxAt(now);
        const hex = formatHexPreview(frame);
        rawHexRef.current = hex;
        setRawHex(hex);
        if (frame[4] === 3) {
          const info = parseDeviceInfoFrame(frame);
          setDeviceInfo(info);
          writeJson(STORAGE_KEYS.info, info);
        } else if (frame[4] === 2) {
          const reading = decodeTelemetryFrame(frame, settingsRef.current);
          processReading(reading);
        }
      }
    },
    [processReading],
  );

  const linkDevice = useCallback(
    async (device: BluetoothDeviceLike) => {
      if (!device.gatt) throw new Error('GATT server unavailable');
      if (chRef.current) {
        try {
          chRef.current.removeEventListener('characteristicvaluechanged', onRx);
        } catch {
          // Ignore
        }
      }
      const server = await device.gatt.connect();
      const svc = await server.getPrimaryService(0xffe0);
      const characteristic = await svc.getCharacteristic(0xffe1);
      chRef.current = characteristic;
      await characteristic.startNotifications();
      characteristic.removeEventListener('characteristicvaluechanged', onRx);
      characteristic.addEventListener('characteristicvaluechanged', onRx);
      lastRxAtRef.current = Date.now();
      await sendReadCmd(0x97);
      window.setTimeout(() => sendReadCmd(0x96), 600);
      if (pollTmRef.current) window.clearInterval(pollTmRef.current);
      // Silent read-only watchdog: only poll 0x96 when stream stalls >15s
      pollTmRef.current = window.setInterval(() => {
        if (Date.now() - lastRxAtRef.current > 15000) {
          sendReadCmd(0x96);
        }
      }, 5000);
    },
    [onRx, sendReadCmd],
  );

  const retryConnect = useCallback(async () => {
    if (!devRef.current) return;
    try {
      await linkDevice(devRef.current);
      startSleepGuard();
      setConnState('connected');
      setConnMessage(`Connected to ${devRef.current.name || 'JK BMS'} (read-only)`);
      if (lostAtRef.current) {
        lostAtRef.current = 0;
        pushAlertEntry('ok', 'BMS reconnected', `Resumed live stream from ${devRef.current.name || 'JK BMS'}.`);
        if (notifyRef.current.browserNotify) {
          fireBrowserNotification('JK BMS Reconnected', 'Live battery telemetry resumed.', 'jk-bms-conn');
        }
        if (notifyRef.current.m !== 'none') {
          sendExternalMessage(notifyRef.current, 'BMS reconnected.', appendDiag).catch(() => {});
        }
      }
    } catch {
      retryTmRef.current = window.setTimeout(retryConnect, 8000);
    }
  }, [appendDiag, linkDevice, pushAlertEntry, startSleepGuard]);

  const handleLost = useCallback(() => {
    if (pollTmRef.current) {
      window.clearInterval(pollTmRef.current);
      pollTmRef.current = null;
    }
    saveAll();
    setConnState('retrying');
    setConnMessage('Bluetooth link lost. Retrying automatically...');
    if (!lostAtRef.current) {
      lostAtRef.current = Date.now();
      pushAlertEntry('wn', 'BMS disconnected', 'Bluetooth link dropped. Retrying automatically every 8 seconds.');
      if (notifyRef.current.browserNotify) {
        fireBrowserNotification('JK BMS Disconnected', 'Bluetooth link lost. Retrying...', 'jk-bms-conn');
      }
      if (notifyRef.current.soundAlert) playAlertChime(false);
      if (notifyRef.current.m !== 'none') {
        sendExternalMessage(notifyRef.current, 'BMS disconnected. Retrying...', appendDiag).catch(() => {});
      }
    }
    if (retryTmRef.current) window.clearTimeout(retryTmRef.current);
    retryTmRef.current = window.setTimeout(retryConnect, 8000);
  }, [appendDiag, pushAlertEntry, retryConnect, saveAll]);

  const connectBms = useCallback(async () => {
    const bt = getBluetoothApi();
    if (!bt) {
      setConnState('failed');
      setConnMessage('Web Bluetooth is not supported in this browser. Use Chrome or Edge on Android, Windows, or macOS.');
      return;
    }
    try {
      setConnState('connecting');
      setConnMessage('Selecting JK BMS Bluetooth device...');
      const dev = await bt.requestDevice({ acceptAllDevices: true, optionalServices: [0xffe0] });
      if (devRef.current) {
        try {
          devRef.current.removeEventListener('gattserverdisconnected', handleLost);
        } catch {
          // Ignore
        }
      }
      devRef.current = dev;
      const dName = dev.name || 'JK BMS';
      deviceNameRef.current = dName;
      setDeviceName(dName);
      if (dev.id) {
        writeJson(STORAGE_KEYS.lastDevice, { id: dev.id, name: dName } satisfies SavedDevice);
      }
      dev.removeEventListener('gattserverdisconnected', handleLost);
      dev.addEventListener('gattserverdisconnected', handleLost);
      await linkDevice(dev);
      startSleepGuard();
      setConnState('connected');
      setConnMessage(`Read-only live stream · ${dName} · Step IR ≥ ${settingsRef.current.ir_step} A`);
      showToast(`Connected to ${dName}`, 'ok');
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      setConnState('failed');
      setConnMessage(`Connect error: ${msg}`);
      showToast('Bluetooth connection cancelled or failed', 'bd');
    }
  }, [handleLost, linkDevice, showToast, startSleepGuard]);

  // Attempt automatic silent reconnect to previously paired device after page refresh
  useEffect(() => {
    if (autoTriedRef.current) return;
    autoTriedRef.current = true;
    const bt = getBluetoothApi();
    if (!bt || typeof bt.getDevices !== 'function') return;

    const stored = readJson<SavedDevice>(STORAGE_KEYS.lastDevice);
    if (!stored?.id) return;

    let cancelled = false;
    (async () => {
      try {
        const devices = await bt.getDevices!();
        if (cancelled) return;
        const match = devices.find((d) => d.id === stored.id) || devices.find((d) => d.name && d.name === stored.name);
        if (!match || !match.gatt) return;
        devRef.current = match;
        const dName = match.name || stored.name || 'JK BMS';
        deviceNameRef.current = dName;
        setDeviceName(dName);
        setConnState('retrying');
        setConnMessage(`Reconnecting to ${dName}...`);
        match.removeEventListener('gattserverdisconnected', handleLost);
        match.addEventListener('gattserverdisconnected', handleLost);
        await linkDevice(match);
        if (cancelled) return;
        startSleepGuard();
        setConnState('connected');
        setConnMessage(`Reconnected to ${dName} (read-only)`);
        showToast(`Reconnected to ${dName}`, 'ok');
      } catch {
        if (!cancelled) {
          setConnState('disconnected');
          setConnMessage(
            `Browser paused Bluetooth on refresh. Tap Connect BMS to resume ${stored.name || 'JK BMS'}.`,
          );
        }
      }
    })();

    return () => {
      cancelled = true;
    };
  }, [handleLost, linkDevice, showToast, startSleepGuard]);

  // Periodic timer for next report countdown + watchdog
  useEffect(() => {
    const id = window.setInterval(() => {
      const N = notifyRef.current;
      if (N.m === 'none') setNextReportLabel('Alerts off');
      else if (!lastSentRef.current) setNextReportLabel('Next: –');
      else {
        const left = Math.max(0, lastSentRef.current + N.iv * 6e4 - Date.now());
        setNextReportLabel(`Next: ${Math.floor(left / 60000)}m ${Math.floor((left % 60000) / 1000)}s`);
      }

      const last = lastRef.current;
      if (!last) return;
      const now = Date.now();
      if (devRef.current?.gatt && !devRef.current.gatt.connected && !retryTmRef.current) {
        handleLost();
      } else if (chRef.current && now - lastRxAtRef.current > 12000) {
        sendReadCmd(0x96);
      }
      if (now - lastSaveRef.current > 60000) {
        lastSaveRef.current = now;
        saveAll();
      }
      if (N.m !== 'none' && lastSentRef.current && now - lastSentRef.current >= N.iv * 6e4) {
        lastSentRef.current = now;
        if (now - last.t < 60000) {
          const cells = evaluateCells(last, settingsRef.current, irRef.current, hiCRef.current, loCRef.current);
          const u24 = computeUsage24h(tcapRef.current, logRef.current, last);
          sendExternalMessage(
            N,
            formatStatusReport(last, cells, computeEtaText(last, settingsRef.current.cap), u24, dcirRef.current, `${N.iv}m`),
            appendDiag,
          ).catch(() => {});
        } else {
          sendExternalMessage(
            N,
            `No data from the BMS for ${Math.round((now - last.t) / 60000)} min. Check Bluetooth.`,
            appendDiag,
          ).catch(() => {});
        }
      }
    }, 1000);
    return () => window.clearInterval(id);
  }, [appendDiag, handleLost, saveAll, sendReadCmd]);

  // Flush logs & latest snapshot on hide / pagehide / beforeunload
  useEffect(() => {
    const flush = () => {
      saveAll();
      const r = lastRef.current;
      if (r) {
        writeJson(STORAGE_KEYS.lastSnapshot, {
          reading: r,
          pwrHist: pwrHistRef.current,
          rawHex: rawHexRef.current,
          lastRxAt: lastRxAtRef.current || r.t,
          deviceName: deviceNameRef.current,
        } satisfies SavedSnapshot);
      }
      if (r && Date.now() - lastLogRef.current > 60000) {
        lastLogRef.current = r.t;
        const row = [
          Math.round(r.t / 1000),
          +r.pv.toFixed(2),
          +r.i.toFixed(2),
          r.soc,
          +r.rem.toFixed(1),
          +r.t1.toFixed(1),
          ...r.cells.map((x) => +x.toFixed(3)),
        ];
        const nextLog = [...logRef.current, row];
        if (nextLog.length > 10000) nextLog.splice(0, 500);
        logRef.current = nextLog;
        writeJson(STORAGE_KEYS.log, nextLog);
      }
      if (notifyRef.current.bg !== '0') startSleepGuard();
    };
    const onVis = () => {
      if (!document.hidden) {
        if (keepAwakeRef.current) keepAwake(true);
        if (devRef.current?.gatt && !devRef.current.gatt.connected && !retryTmRef.current) {
          retryConnect();
        } else if (chRef.current && Date.now() - lastRxAtRef.current > 8000) {
          sendReadCmd(0x97);
          window.setTimeout(() => sendReadCmd(0x96), 400);
        }
      } else {
        flush();
      }
    };
    document.addEventListener('visibilitychange', onVis);
    window.addEventListener('pagehide', flush);
    window.addEventListener('beforeunload', flush);
    return () => {
      document.removeEventListener('visibilitychange', onVis);
      window.removeEventListener('pagehide', flush);
      window.removeEventListener('beforeunload', flush);
      if (pollTmRef.current) window.clearInterval(pollTmRef.current);
      if (retryTmRef.current) window.clearTimeout(retryTmRef.current);
    };
  }, [keepAwake, retryConnect, saveAll, sendReadCmd, startSleepGuard]);

  // Derived memoized telemetry
  const cellEvaluations = useMemo(
    () =>
      lastReading
        ? evaluateCells(lastReading, settings, ir, hiCRef.current, loCRef.current)
        : [],
    [lastReading, settings, ir],
  );

  const protection = useMemo(
    () =>
      lastReading
        ? evaluateProtectionWarnings(lastReading, settings, cellEvaluations)
        : { warnings: [], severity: 'ok' as const },
    [lastReading, settings, cellEvaluations],
  );

  const eta = useMemo(
    () =>
      lastReading
        ? computeEtaText(lastReading, settings.cap, 5, emaCurrentRef.current ?? undefined)
        : 'Standby',
    [lastReading, settings.cap],
  );

  const usage24h = useMemo(
    () => computeUsage24h(tcapHist, log, lastReading),
    [tcapHist, log, lastReading],
  );

  // Actions
  const anchorActual = useCallback(
    (pct: 0 | 100) => {
      const cap = actualRef.current.capEstAh || settingsRef.current.cap;
      const next: ActualEngineState = {
        ...actualRef.current,
        remAh: pct === 100 ? cap : 0,
        socPct: pct,
        lastCalLabel: `Manual ${pct}% anchor`,
      };
      actualRef.current = next;
      setActual(next);
      writeJson(STORAGE_KEYS.actual, next);
      showToast(`Anchored independent counter to ${pct}%`, 'ok');
    },
    [showToast],
  );

  const resetActual = useCallback(() => {
    const next: ActualEngineState = { ...DEFAULT_ACTUAL, lastCalLabel: 'Reset' };
    actualRef.current = next;
    setActual(next);
    writeJson(STORAGE_KEYS.actual, next);
    showToast('Reset independent charge/discharge counters', 'ok');
  }, [showToast]);

  const resetCellDriftTimers = useCallback(() => {
    cellDriftRef.current = {};
    setCellDriftSec({});
    writeJson(STORAGE_KEYS.cellDrift, {});
    showToast('Reset cell drift timers', 'ok');
  }, [showToast]);

  const exportCsv = useCallback(() => {
    saveAll();
    if (!logRef.current.length) {
      showToast('No log samples saved yet', 'wn');
      return;
    }
    const n = Math.max(1, settingsRef.current.n);
    const cellHeaders = Array.from({ length: n }, (_, i) => `Cell_${String(i + 1).padStart(2, '0')}_V`).join(',');
    const header =
      `Date,Time,ISO_Timestamp,Unix_s,Pack_V,Current_A,Power_W,Mode,BMS_SOC_Pct,BMS_Rem_Ah,Temp_C,Cell_Min_V,Cell_Max_V,Cell_Avg_V,Spread_mV,High_Cell,Low_Cell,${cellHeaders}`;
    const rows = logRef.current.map((row) => {
      const ts = Number(row[0] || 0);
      const pv = Number(row[1] || 0);
      const cur = Number(row[2] || 0);
      const soc = Number(row[3] || 0);
      const rem = Number(row[4] || 0);
      const tC = Number(row[5] || 0);
      const pwr = pv * cur;
      const mode = cur > 0.3 ? 'Charge' : cur < -0.3 ? 'Discharge' : 'Idle';
      const cells = row.slice(6, 6 + n).map((x) => Number(x || 0));
      const valid = cells.filter((v) => v > 0);
      const minV = valid.length ? Math.min(...valid) : 0;
      const maxV = valid.length ? Math.max(...valid) : 0;
      const avgV = valid.length ? valid.reduce((a, b) => a + b, 0) / valid.length : 0;
      const spreadMv = (maxV - minV) * 1000;
      const hiCell = valid.length ? cells.indexOf(maxV) + 1 : 0;
      const loCell = valid.length ? cells.indexOf(minV) + 1 : 0;
      const iso = ts > 0 ? new Date(ts * 1000).toISOString() : '';
      const paddedCells = Array.from({ length: n }, (_, idx) =>
        cells[idx] !== undefined ? cells[idx].toFixed(3) : '',
      ).join(',');
      return [
        formatDateTimeCsv(ts),
        iso,
        ts,
        pv.toFixed(2),
        cur.toFixed(2),
        pwr.toFixed(1),
        mode,
        soc,
        rem.toFixed(1),
        tC.toFixed(1),
        minV.toFixed(3),
        maxV.toFixed(3),
        avgV.toFixed(3),
        spreadMv.toFixed(1),
        hiCell ? `C${hiCell}` : '',
        loCell ? `C${loCell}` : '',
        paddedCells,
      ].join(',');
    });
    // Include UTF-8 BOM so Microsoft Excel detects UTF-8 and splits columns cleanly
    const blob = new Blob([`\uFEFF${header}\r\n${rows.join('\r\n')}`], {
      type: 'text/csv;charset=utf-8;',
    });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = `jk-bms-detailed-${todayKey()}.csv`;
    a.click();
    showToast('Exported Excel CSV log', 'ok');
  }, [saveAll, showToast]);

  const exportJsonBackup = useCallback(() => {
    saveAll();
    const payload = {
      cfg: settingsRef.current,
      notif: notifyRef.current,
      days: daysRef.current,
      ir: irRef.current,
      ct: ctRef.current,
      log: logRef.current,
      id: identity,
    };
    const blob = new Blob([JSON.stringify(payload)], { type: 'application/json' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = `jk-bms-backup-${todayKey()}.json`;
    a.click();
    showToast('Exported JSON backup', 'ok');
  }, [identity, saveAll, showToast]);

  const importJsonBackup = useCallback(
    (file: File) => {
      const fr = new FileReader();
      fr.onload = () => {
        try {
          const p = JSON.parse(String(fr.result)) as Record<string, unknown>;
          if (p.cfg) {
            const nextCfg = { ...settingsRef.current, ...(p.cfg as Partial<BmsSettings>) };
            setSettings(nextCfg);
            writeJson(STORAGE_KEYS.cfg, nextCfg);
          }
          if (p.notif) {
            const nextN = { ...notifyRef.current, ...(p.notif as Partial<NotifySettings>) };
            setNotify(nextN);
            writeJson(STORAGE_KEYS.notif, nextN);
          }
          if (p.days) {
            daysRef.current = p.days as Record<string, DayRecord>;
            setDays(daysRef.current);
            writeJson(STORAGE_KEYS.days, daysRef.current);
          }
          if (p.ir) {
            irRef.current = p.ir as Record<string, IrDayRecord>;
            setIr(irRef.current);
            writeJson(STORAGE_KEYS.ir, irRef.current);
          }
          if (p.ct) {
            ctRef.current = p.ct as CapacityTestRecord[];
            setCapTests(ctRef.current);
            writeJson(STORAGE_KEYS.ct, ctRef.current);
          }
          if (p.log) {
            logRef.current = p.log as number[][];
            setLog(logRef.current);
            writeJson(STORAGE_KEYS.log, logRef.current);
          }
          if (p.id) {
            const nextId = { ...identity, ...(p.id as Partial<BatteryIdentity>) };
            setIdentity(nextId);
            writeJson(STORAGE_KEYS.id, nextId);
          }
          showToast('Backup restored successfully', 'ok');
        } catch {
          showToast('Invalid JSON backup file', 'bd');
        }
      };
      fr.readAsText(file);
    },
    [identity, showToast],
  );

  const clearDays = useCallback(() => {
    daysRef.current = {};
    setDays({});
    writeJson(STORAGE_KEYS.days, {});
    showToast('Daily log cleared', 'ok');
  }, [showToast]);

  const clearLog = useCallback(() => {
    logRef.current = [];
    setLog([]);
    writeJson(STORAGE_KEYS.log, []);
    showToast('Sample log cleared', 'ok');
  }, [showToast]);

  const enableBrowserNotifications = useCallback(async () => {
    const res = await requestBrowserNotificationPermission();
    setNotifPerm(res);
    if (res === 'granted') {
      updateNotify({ browserNotify: true });
      fireBrowserNotification('JK BMS Monitor', 'Battery protection notifications are now active.', 'jk-bms-setup');
      showToast('Device notifications enabled', 'ok');
    } else if (res === 'denied') {
      showToast('Notifications blocked in browser settings', 'wn');
    }
  }, [showToast, updateNotify]);

  const sendTestAlert = useCallback(async () => {
    if (notifyRef.current.browserNotify && notifPerm === 'granted') {
      fireBrowserNotification('JK BMS Test Alert', 'Battery protection notification channel is working.', 'jk-bms-test');
    }
    if (notifyRef.current.soundAlert) playAlertChime(false);
    pushAlertEntry('ok', 'Test notification triggered', 'Verified local notification & chime.');
    if (notifyRef.current.m !== 'none') {
      setReportStatus('Routing...');
      try {
        await sendExternalMessage(notifyRef.current, 'JK BMS Monitor test alert.', appendDiag);
        setReportStatus('Sent OK');
        showToast('External test alert sent', 'ok');
      } catch (err) {
        const msg = err instanceof Error ? err.message : 'See diagnostic log';
        setReportStatus(`Failed: ${msg}`);
        showToast(`Alert route failed: ${msg}`, 'bd');
      }
    } else {
      showToast('Local test alert fired', 'ok');
    }
  }, [appendDiag, notifPerm, pushAlertEntry, showToast]);

  const sendReportNow = useCallback(async () => {
    const r = lastRef.current;
    if (!r) {
      setReportStatus('Connect BMS first');
      showToast('Connect to the BMS first', 'wn');
      return;
    }
    lastSentRef.current = Date.now();
    setReportStatus('Routing...');
    try {
      const cells = evaluateCells(r, settingsRef.current, irRef.current, hiCRef.current, loCRef.current);
      const u24 = computeUsage24h(tcapRef.current, logRef.current, r);
      await sendExternalMessage(
        notifyRef.current,
        formatStatusReport(r, cells, computeEtaText(r, settingsRef.current.cap), u24, dcirRef.current, 'now'),
        appendDiag,
      );
      setReportStatus('Report Sent');
      showToast('Status report sent', 'ok');
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'See diagnostic log';
      setReportStatus(`Failed: ${msg}`);
      showToast(`Send failed: ${msg}`, 'bd');
    }
  }, [appendDiag, showToast]);

  const acknowledgeAlert = useCallback((id: string) => {
    setAlertLog((prev) => {
      const next = prev.map((entry) => (entry.id === id ? { ...entry, acknowledged: true } : entry));
      writeJson(STORAGE_KEYS.alerts, next);
      return next;
    });
  }, []);

  const clearAlertLog = useCallback(() => {
    setAlertLog([]);
    writeJson(STORAGE_KEYS.alerts, []);
    showToast('Alert history cleared', 'ok');
  }, [showToast]);

  return {
    settings,
    notify,
    identity,
    days,
    cellDriftSec,
    log,
    ir,
    capTests,
    lifetime,
    deviceInfo,
    actual,
    alertLog,
    connState,
    connMessage,
    deviceName,
    lastReading,
    lastRxAt,
    rawHex,
    pwrHist,
    sessionAhIn,
    sessionAhOut,
    dcir,
    irEvents,
    fullCycleDrawn,
    keepAwakeOn,
    nextReportLabel,
    reportStatus,
    diagLines,
    notifPerm,
    toast,
    bluetoothSupported,
    cellEvaluations,
    protection,
    eta,
    usage24h,
    updateSettings,
    updateNotify,
    updateIdentity,
    connectBms,
    keepAwake,
    anchorActual,
    resetActual,
    resetCellDriftTimers,
    exportCsv,
    exportJsonBackup,
    importJsonBackup,
    clearDays,
    clearLog,
    enableBrowserNotifications,
    sendTestAlert,
    sendReportNow,
    acknowledgeAlert,
    clearAlertLog,
    showToast,
  };
}
