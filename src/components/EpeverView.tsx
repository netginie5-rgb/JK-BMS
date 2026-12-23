import { useEffect, useRef, useState } from 'react';
import { Bluetooth, PlugZap, Settings2, Unplug, Wifi } from 'lucide-react';
import {
  buildReadDeviceIdRtu,
  buildReadDeviceIdTcp,
  buildReadInputRegistersRtu,
  buildReadInputRegistersTcp,
  bytesToHex,
  CANDIDATE_SLAVES,
  decodeEpeverRegisters,
  EPEVER_STORAGE_KEY,
  fmtOpt,
  inferProfileFromModel,
  parseRtuResponse,
  parseTcpResponse,
  probeBatchesFor,
  TRACER_BATCHES,
  UPOWER_BATCHES,
  WIFI_WAKE_MAGIC,
  type EpeverProfilePref,
  type EpeverReading,
  type EpeverTransport,
  type EpeverWireProto,
} from '../bms/epever';
import { SettingsComparePanel } from './SettingsComparePanel';

interface SavedCfg {
  transport: EpeverTransport;
  wsUrl: string;
  wifiPort: number;
  wifiProto: EpeverWireProto;
  sendWake: boolean;
  profilePref: EpeverProfilePref;
  slavePref: number;
}

const DEFAULT_CFG: SavedCfg = {
  transport: 'wifi',
  wsUrl: '',
  wifiPort: 8899,
  wifiProto: 'auto',
  sendWake: true,
  profilePref: 'auto',
  slavePref: 0,
};

interface EpeverViewProps {
  onToast: (text: string, tone?: 'ok' | 'wn' | 'bd') => void;
}

interface BleGattLike {
  device: {
    name?: string;
    addEventListener: (ev: string, fn: () => void) => void;
    gatt?: { connect: () => Promise<BleServerLike>; disconnect: () => void; connected: boolean };
  };
}

interface BleServerLike {
  getPrimaryServices: () => Promise<BleServiceLike[]>;
}

interface BleServiceLike {
  uuid: string;
  getCharacteristics: () => Promise<BleCharLike[]>;
}

interface BleCharLike {
  uuid: string;
  properties: { notify: boolean; indicate: boolean; write: boolean; writeWithoutResponse: boolean };
  startNotifications: () => Promise<BleCharLike>;
  addEventListener: (ev: string, fn: (e: { target?: { value?: DataView } }) => void) => void;
  writeValueWithoutResponse?: (v: Uint8Array<ArrayBuffer>) => Promise<void>;
  writeValue: (v: Uint8Array<ArrayBuffer>) => Promise<void>;
}

function loadCfg(): SavedCfg {
  try {
    const raw = localStorage.getItem(EPEVER_STORAGE_KEY);
    if (!raw) return DEFAULT_CFG;
    return { ...DEFAULT_CFG, ...JSON.parse(raw) };
  } catch {
    return DEFAULT_CFG;
  }
}

function statusClass(status?: string): string {
  switch ((status ?? '').toLowerCase()) {
    case 'generating':
    case 'normal':
    case 'active':
    case 'charging':
      return 'text-[#34d399]';
    case 'low voltage':
    case 'high voltage':
    case 'abnormal':
      return 'text-[#fb923c]';
    case 'disconnected':
      return 'text-[#f87171]';
    case 'idle':
      return 'text-[#fbbf24]';
    default:
      return 'text-[#cbd5e1]';
  }
}

export function EpeverView({ onToast }: EpeverViewProps) {
  const [cfg, setCfg] = useState<SavedCfg>(loadCfg);
  const [showBridgeOption, setShowBridgeOption] = useState(false);
  const [connState, setConnState] = useState<'disconnected' | 'connecting' | 'connected' | 'failed'>('disconnected');
  const [statusNote, setStatusNote] = useState(
    'Tap Connect to monitor your EPEVER inverter. Close the official Solar Guardian app first.',
  );
  const [reading, setReading] = useState<EpeverReading | null>(null);

  const wsRef = useRef<WebSocket | null>(null);
  const bleDeviceRef = useRef<BleGattLike['device'] | null>(null);
  const pollTimerRef = useRef<number | null>(null);
  const rxBufRef = useRef<number[]>([]);
  const regCacheRef = useRef<Map<number, number>>(new Map());
  const txRef = useRef(1);
  const pollIdxRef = useRef(0);
  const probeStepRef = useRef(0);
  const probingRef = useRef(true);
  const sentDeviceIdRef = useRef(false);
  const activeProfileRef = useRef<'upower' | 'tracer'>('upower');
  const activeSlaveRef = useRef(1);
  const activeWireRef = useRef<'RTU-TCP' | 'Modbus-TCP' | 'RTU-BLE'>('RTU-TCP');
  const awaitingRef = useRef<{ slaveId: number; startAddr: number; isProbe: boolean; profile: 'upower' | 'tracer'; isDeviceId?: boolean } | null>(null);

  const btSupported = typeof navigator !== 'undefined' && 'bluetooth' in navigator;

  useEffect(() => {
    try {
      localStorage.setItem(EPEVER_STORAGE_KEY, JSON.stringify(cfg));
    } catch {
      // Ignore
    }
  }, [cfg]);

  const stopAll = () => {
    if (pollTimerRef.current !== null) {
      window.clearInterval(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    try {
      wsRef.current?.close();
    } catch {
      // Ignore
    }
    wsRef.current = null;
    try {
      bleDeviceRef.current?.gatt?.disconnect();
    } catch {
      // Ignore
    }
    bleDeviceRef.current = null;
    awaitingRef.current = null;
    setConnState('disconnected');
  };

  useEffect(() => () => stopAll(), []);

  const nextQuerySpec = () => {
    if (probingRef.current) {
      const slaves = cfg.slavePref > 0 ? [cfg.slavePref] : CANDIDATE_SLAVES;
      if (!sentDeviceIdRef.current && probeStepRef.current < slaves.length) {
        const s = slaves[probeStepRef.current];
        probeStepRef.current += 1;
        return {
          slaveId: s,
          startAddr: 0,
          qty: 0,
          isProbe: true,
          profile: activeProfileRef.current,
          isDeviceId: true,
        };
      }
      if (!sentDeviceIdRef.current) {
        sentDeviceIdRef.current = true;
        probeStepRef.current = 0;
      }
      const profs: Array<'upower' | 'tracer'> =
        cfg.profilePref === 'upower' ? ['upower'] : cfg.profilePref === 'tracer' ? ['tracer'] : ['upower', 'tracer'];
      const combos: Array<{ p: 'upower' | 'tracer'; s: number; startAddr: number; qty: number }> = [];
      profs.forEach((p) => {
        const pBatches = probeBatchesFor(p);
        slaves.forEach((s) => {
          pBatches.forEach((b) => combos.push({ p, s, startAddr: b.startAddr, qty: b.qty }));
        });
      });
      const pick = combos[probeStepRef.current % combos.length];
      probeStepRef.current += 1;
      return {
        slaveId: pick.s,
        startAddr: pick.startAddr,
        qty: pick.qty,
        isProbe: true,
        profile: pick.p,
        isDeviceId: false,
      };
    }
    const batches = activeProfileRef.current === 'upower' ? UPOWER_BATCHES : TRACER_BATCHES;
    const b = batches[pollIdxRef.current % batches.length];
    pollIdxRef.current = (pollIdxRef.current + 1) % batches.length;
    return {
      slaveId: activeSlaveRef.current,
      startAddr: b.startAddr,
      qty: b.qty,
      isProbe: false,
      profile: activeProfileRef.current,
      isDeviceId: false,
    };
  };

  const handleIncoming = (bytes: Uint8Array, transportLabel: string) => {
    const pending = awaitingRef.current;
    if (!pending) return;
    rxBufRef.current.push(...bytes);
    if (rxBufRef.current.length > 256) rxBufRef.current.splice(0, rxBufRef.current.length - 128);
    const parsed =
      activeWireRef.current === 'Modbus-TCP'
        ? parseTcpResponse(rxBufRef.current)
        : parseRtuResponse(rxBufRef.current, pending.slaveId);
    if (parsed.kind === 'incomplete') return;
    awaitingRef.current = null;
    if (parsed.kind === 'exception') {
      if (pending.isProbe) {
        activeSlaveRef.current = parsed.slaveId;
        sentDeviceIdRef.current = true;
      }
      return;
    }
    if (parsed.kind === 'deviceId') {
      probingRef.current = false;
      activeSlaveRef.current = parsed.slaveId;
      const inferred = inferProfileFromModel(parsed.model);
      if (cfg.profilePref === 'auto' && inferred) activeProfileRef.current = inferred;
      pollIdxRef.current = 0;
      setStatusNote(`Live · ${parsed.model || (activeProfileRef.current === 'upower' ? 'UPower-Hi' : 'Tracer/IPower')}`);
      return;
    }
    if (pending.isProbe) {
      probingRef.current = false;
      activeProfileRef.current = pending.profile;
      activeSlaveRef.current = pending.slaveId;
      pollIdxRef.current = 0;
    }
    parsed.registers.forEach((v, idx) => regCacheRef.current.set(pending.startAddr + idx, v));
    const hex = bytesToHex(parsed.raw);
    const modelLabel = activeProfileRef.current === 'upower' ? 'UPower-Hi' : 'Tracer/IPower';
    setStatusNote(`Live · ${modelLabel}`);
    setReading(
      decodeEpeverRegisters(
        regCacheRef.current,
        activeProfileRef.current,
        activeSlaveRef.current,
        transportLabel,
        activeWireRef.current,
        hex,
      ),
    );
  };

  const connectWifi = () => {
    const url = cfg.wsUrl.trim();
    if (!url) {
      setShowBridgeOption(true);
      setStatusNote('For direct WiFi auto-connect, open the Android app (v3.16.0) or enter a local bridge link below.');
      return;
    }
    if (!url.startsWith('ws://') && !url.startsWith('wss://')) {
      setConnState('failed');
      setShowBridgeOption(true);
      setStatusNote('Invalid bridge link format.');
      return;
    }
    stopAll();
    setConnState('connecting');
    setStatusNote('Connecting to inverter…');
    regCacheRef.current.clear();
    rxBufRef.current = [];
    probingRef.current = cfg.profilePref === 'auto' || cfg.slavePref === 0;
    sentDeviceIdRef.current = false;
    probeStepRef.current = 0;
    pollIdxRef.current = 0;
    activeWireRef.current = cfg.wifiProto === 'modbus_tcp' || cfg.wifiPort === 502 ? 'Modbus-TCP' : 'RTU-TCP';
    if (cfg.profilePref !== 'auto') activeProfileRef.current = cfg.profilePref;
    if (cfg.slavePref > 0) activeSlaveRef.current = cfg.slavePref;

    try {
      const ws = new WebSocket(url);
      ws.binaryType = 'arraybuffer';
      wsRef.current = ws;
      ws.onopen = () => {
        setConnState('connected');
        if (cfg.sendWake) {
          ws.send(WIFI_WAKE_MAGIC);
        }
        setStatusNote('Reading inverter data…');
        onToast('EPEVER inverter connected', 'ok');
        pollTimerRef.current = window.setInterval(() => {
          if (ws.readyState !== WebSocket.OPEN) return;
          const spec = nextQuerySpec();
          awaitingRef.current = spec;
          rxBufRef.current = [];
          const req = spec.isDeviceId
            ? activeWireRef.current === 'Modbus-TCP'
              ? buildReadDeviceIdTcp(txRef.current++, spec.slaveId)
              : buildReadDeviceIdRtu(spec.slaveId)
            : activeWireRef.current === 'Modbus-TCP'
              ? buildReadInputRegistersTcp(txRef.current++, spec.slaveId, spec.startAddr, spec.qty)
              : buildReadInputRegistersRtu(spec.slaveId, spec.startAddr, spec.qty);
          ws.send(req);
        }, 1200);
      };
      ws.onmessage = (ev) => {
        if (ev.data instanceof ArrayBuffer) {
          handleIncoming(new Uint8Array(ev.data), 'WiFi');
        }
      };
      ws.onerror = () => {
        setConnState('failed');
        setStatusNote('Could not reach inverter. Use Android app v3.16.0 for automatic WiFi discovery.');
      };
      ws.onclose = () => {
        if (pollTimerRef.current !== null) {
          window.clearInterval(pollTimerRef.current);
          pollTimerRef.current = null;
        }
        setConnState((s) => (s === 'failed' ? s : 'disconnected'));
      };
    } catch {
      setConnState('failed');
      setStatusNote('Could not connect to inverter.');
    }
  };

  const connectBle = async () => {
    if (!btSupported) {
      onToast('Bluetooth is not supported in this browser', 'bd');
      return;
    }
    stopAll();
    setConnState('connecting');
    setStatusNote('Select your EPEVER inverter…');
    try {
      const nav = navigator as unknown as {
        bluetooth: {
          requestDevice: (opts: Record<string, unknown>) => Promise<BleGattLike['device']>;
        };
      };
      const dev = await nav.bluetooth.requestDevice({
        acceptAllDevices: true,
        optionalServices: [
          '0000ffe0-0000-1000-8000-00805f9b34fb',
          '0000fff0-0000-1000-8000-00805f9b34fb',
          '00002b10-0000-1000-8000-00805f9b34fb',
          '00002b14-0000-1000-8000-00805f9b34fb',
        ],
      });
      bleDeviceRef.current = dev;
      dev.addEventListener('gattserverdisconnected', () => {
        stopAll();
        setStatusNote('Disconnected from inverter.');
      });
      const server = await dev.gatt!.connect();
      const svcs = await server.getPrimaryServices();

      let notifyC: BleCharLike | null = null;
      let writeC: BleCharLike | null = null;
      let ch2b10: BleCharLike | null = null;
      let ch2b14: BleCharLike | null = null;
      let ch2b16: BleCharLike | null = null;
      let anyN: BleCharLike | null = null;
      let anyW: BleCharLike | null = null;

      for (const svc of svcs) {
        const chars = await svc.getCharacteristics();
        for (const c of chars) {
          const u = c.uuid.toLowerCase();
          const isN = c.properties.notify || c.properties.indicate;
          const isW = c.properties.write || c.properties.writeWithoutResponse;
          if (u.startsWith('00002b10') && isN) ch2b10 = c;
          if (u.startsWith('00002b14') && isW) ch2b14 = c;
          if (u.startsWith('00002b16') && isN) ch2b16 = c;
          if (!anyN && isN && !u.startsWith('00002a')) anyN = c;
          if (!anyW && isW && !u.startsWith('00002a')) anyW = c;
        }
        if (!notifyC && !writeC) {
          const n = chars.find((c) => c.properties.notify || c.properties.indicate) ?? null;
          const w = chars.find((c) => c.properties.write || c.properties.writeWithoutResponse) ?? null;
          if (n && w) {
            notifyC = n;
            writeC = w;
          }
        }
      }

      if (ch2b10 && ch2b14) {
        notifyC = ch2b10;
        writeC = ch2b14;
      } else if ((!notifyC || !writeC) && anyN && anyW) {
        notifyC = anyN;
        writeC = anyW;
      }

      if (!notifyC || !writeC) {
        setConnState('failed');
        setStatusNote('Incompatible inverter adapter. Close Solar Guardian app and retry.');
        return;
      }

      await notifyC.startNotifications();
      notifyC.addEventListener('characteristicvaluechanged', (ev) => {
        const dv = ev.target?.value;
        if (!dv) return;
        handleIncoming(new Uint8Array(dv.buffer, dv.byteOffset, dv.byteLength), 'Bluetooth');
      });
      if (ch2b16 && ch2b16 !== notifyC) {
        try {
          await ch2b16.startNotifications();
          ch2b16.addEventListener('characteristicvaluechanged', (ev) => {
            const dv = ev.target?.value;
            if (!dv) return;
            handleIncoming(new Uint8Array(dv.buffer, dv.byteOffset, dv.byteLength), 'Bluetooth');
          });
        } catch {
          // Optional mirror notify
        }
      }

      activeWireRef.current = 'RTU-BLE';
      regCacheRef.current.clear();
      rxBufRef.current = [];
      probingRef.current = cfg.profilePref === 'auto' || cfg.slavePref === 0;
      sentDeviceIdRef.current = false;
      probeStepRef.current = 0;
      pollIdxRef.current = 0;
      if (cfg.profilePref !== 'auto') activeProfileRef.current = cfg.profilePref;
      if (cfg.slavePref > 0) activeSlaveRef.current = cfg.slavePref;

      setConnState('connected');
      setStatusNote(`Connected to ${dev.name || 'EPEVER Inverter'} · Reading data…`);
      onToast('EPEVER Bluetooth connected', 'ok');

      pollTimerRef.current = window.setInterval(async () => {
        if (!dev.gatt?.connected || !writeC) return;
        const spec = nextQuerySpec();
        awaitingRef.current = spec;
        rxBufRef.current = [];
        const frame = spec.isDeviceId
          ? buildReadDeviceIdRtu(spec.slaveId)
          : buildReadInputRegistersRtu(spec.slaveId, spec.startAddr, spec.qty);
        try {
          if (writeC.properties.writeWithoutResponse && writeC.writeValueWithoutResponse) {
            await writeC.writeValueWithoutResponse(frame);
          } else {
            await writeC.writeValue(frame);
          }
        } catch {
          // Ignore transient write error
        }
      }, 1200);
    } catch {
      setConnState('disconnected');
      setStatusNote('Bluetooth connection cancelled.');
    }
  };

  const soc = reading?.batterySocPct ?? null;
  const pvActive = (reading?.pvPower ?? 0) > 2;
  const gridActive = (reading?.gridPower ?? 0) > 2;
  const loadActive = (reading?.loadPower ?? 0) > 2;
  const batActive = Math.abs(reading?.batteryPower ?? 0) > 2;

  return (
    <div className="space-y-4">
      {/* Clean Header + Connection Control */}
      <div className="rounded-xl border border-[#222d3d] bg-[#111722] p-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <span
              className={`h-2.5 w-2.5 rounded-full ${
                connState === 'connected'
                  ? 'bg-[#34d399]'
                  : connState === 'connecting'
                    ? 'bg-[#fbbf24]'
                    : connState === 'failed'
                      ? 'bg-[#f87171]'
                      : 'bg-[#64748b]'
              }`}
            />
            <div>
              <h2 className="text-sm font-bold text-[#e6ecf2]">EPEVER Inverter</h2>
              <p className="text-xs text-[#8b99ab]">{statusNote}</p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            {cfg.transport === 'wifi' && (
              <button
                type="button"
                onClick={() => setShowBridgeOption((v) => !v)}
                aria-label="Connection options"
                className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-[#222d3d] bg-[#0b1018] text-[#8b99ab] hover:text-[#e6ecf2] cursor-pointer"
              >
                <Settings2 className="h-3.5 w-3.5" />
              </button>
            )}
            {connState === 'connected' || connState === 'connecting' ? (
              <button
                type="button"
                onClick={stopAll}
                className="inline-flex items-center gap-1.5 rounded-lg border border-[#ef4444]/50 bg-[#ef4444]/15 px-3.5 py-1.5 text-xs font-semibold text-[#f87171] cursor-pointer"
              >
                <Unplug className="h-3.5 w-3.5" /> Disconnect
              </button>
            ) : cfg.transport === 'wifi' ? (
              <button
                type="button"
                onClick={connectWifi}
                className="inline-flex items-center gap-1.5 rounded-lg bg-[#f59e0b] px-4 py-1.5 text-xs font-bold text-[#090d12] cursor-pointer"
              >
                <PlugZap className="h-3.5 w-3.5" /> Connect
              </button>
            ) : (
              <button
                type="button"
                disabled={!btSupported}
                onClick={connectBle}
                className="inline-flex items-center gap-1.5 rounded-lg bg-[#38bdf8] px-4 py-1.5 text-xs font-bold text-[#090d12] disabled:opacity-50 cursor-pointer"
              >
                <Bluetooth className="h-3.5 w-3.5" /> Scan & Connect
              </button>
            )}
          </div>
        </div>

        <div className="mt-3 grid grid-cols-2 gap-2">
          <button
            type="button"
            onClick={() => {
              stopAll();
              setCfg((c) => ({ ...c, transport: 'wifi' }));
            }}
            className={`flex items-center justify-center gap-2 rounded-lg border px-3 py-2 text-xs font-semibold cursor-pointer ${
              cfg.transport === 'wifi'
                ? 'border-[#f59e0b] bg-[#f59e0b]/15 text-[#fbbf24]'
                : 'border-[#222d3d] bg-[#0b1018] text-[#8b99ab]'
            }`}
          >
            <Wifi className="h-4 w-4" /> WiFi
          </button>
          <button
            type="button"
            onClick={() => {
              stopAll();
              setCfg((c) => ({ ...c, transport: 'ble' }));
            }}
            className={`flex items-center justify-center gap-2 rounded-lg border px-3 py-2 text-xs font-semibold cursor-pointer ${
              cfg.transport === 'ble'
                ? 'border-[#38bdf8] bg-[#38bdf8]/15 text-[#38bdf8]'
                : 'border-[#222d3d] bg-[#0b1018] text-[#8b99ab]'
            }`}
          >
            <Bluetooth className="h-4 w-4" /> Bluetooth
          </button>
        </div>

        {cfg.transport === 'wifi' && showBridgeOption && (
          <div className="mt-3 space-y-2 border-t border-[#222d3d] pt-3">
            <p className="text-[11px] text-[#8b99ab]">
              Browsers require a local bridge for WiFi. For 1-tap automatic WiFi connection with no setup, use the Android app v3.16.0.
            </p>
            <input
              value={cfg.wsUrl}
              onChange={(e) => setCfg((c) => ({ ...c, wsUrl: e.target.value }))}
              placeholder="Optional local bridge link"
              className="w-full rounded-lg border border-[#222d3d] bg-[#0b1018] px-3 py-2 text-xs text-[#e6ecf2]"
            />
          </div>
        )}
      </div>

      {/* Spacious Power Flow Diagram */}
      <div className="rounded-xl border border-[#222d3d] bg-[#111722] p-4">
        <div className="mb-3 flex items-center justify-between">
          <h3 className="text-[11px] font-bold uppercase tracking-wider text-[#fbbf24]">Power Flow</h3>
          <span className="text-[11px] font-medium text-[#8b99ab]">{reading?.chargingStage ?? 'Standby'}</span>
        </div>

        <div className="grid grid-cols-3 items-center gap-4 rounded-xl border border-[#222d3d] bg-[#0b1018] p-4 text-center">
          <div className={`col-start-2 rounded-lg border bg-[#111722] p-2.5 ${pvActive ? 'border-[#f59e0b]' : 'border-[#f59e0b]/40'}`}>
            <div className="text-[10px] font-bold uppercase text-[#fbbf24]">PV Solar</div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.pvPower, 0, ' W')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {fmtOpt(reading?.pvVoltage, 1, 'V')} · {fmtOpt(reading?.pvCurrent, 1, 'A')}
            </div>
          </div>

          <div className={`col-start-1 row-start-2 rounded-lg border bg-[#111722] p-2.5 ${gridActive ? 'border-[#38bdf8]' : 'border-[#38bdf8]/40'}`}>
            <div className="text-[10px] font-bold uppercase text-[#38bdf8]">Utility / Grid</div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.gridPower, 0, ' W')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">{fmtOpt(reading?.gridVoltage, 1, 'V')}</div>
          </div>

          <div className="col-start-2 row-start-2 rounded-xl border border-[#f59e0b] bg-[#161c28] p-3">
            <div className="text-[10px] font-bold uppercase text-[#fbbf24]">Inverter</div>
            <div className="text-xs font-bold text-[#e6ecf2]">{reading?.profile ?? 'EPEVER'}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">{fmtOpt(reading?.inverterTempC, 0, '°C')}</div>
          </div>

          <div className={`col-start-3 row-start-2 rounded-lg border bg-[#111722] p-2.5 ${loadActive ? 'border-[#fb923c]' : 'border-[#fb923c]/40'}`}>
            <div className="text-[10px] font-bold uppercase text-[#fb923c]">AC Load</div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.loadPower, 0, ' W')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {fmtOpt(reading?.loadVoltage, 0, 'V')} · {fmtOpt(reading?.loadCurrent, 1, 'A')}
            </div>
          </div>

          <div className={`col-start-2 row-start-3 rounded-lg border bg-[#111722] p-2.5 ${batActive ? 'border-[#10b981]' : 'border-[#10b981]/40'}`}>
            <div className="text-[10px] font-bold uppercase text-[#34d399]">
              Battery{soc !== null ? ` ${soc}%` : ''}
            </div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.batteryVoltage, 2, ' V')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {fmtOpt(reading?.batteryCurrent, 1, 'A')} · {fmtOpt(reading?.batteryTempC, 0, '°C')}
            </div>
          </div>
        </div>
      </div>

      {/* Energy Summary */}
      <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
        <MiniStat label="PV Today" value={fmtOpt(reading?.pvTodayKwh, 2, ' kWh')} accent="text-[#fbbf24]" />
        <MiniStat label="PV Total" value={fmtOpt(reading?.pvTotalKwh, 1, ' kWh')} accent="text-[#34d399]" />
        <MiniStat label="Load Today" value={fmtOpt(reading?.loadTodayKwh, 2, ' kWh')} accent="text-[#fb923c]" />
        <MiniStat label="Load Total" value={fmtOpt(reading?.loadTotalKwh, 1, ' kWh')} accent="text-[#38bdf8]" />
      </div>

      {/* 4 Complete Detail Cards */}
      <div className="grid gap-3 md:grid-cols-2">
        {/* PV Solar Details */}
        <DetailCard title="PV Solar Details" badge={reading?.pvStatus ?? 'Standby'} badgeClass={statusClass(reading?.pvStatus)}>
          <div className="grid grid-cols-3 gap-2">
            <MiniStat label="Power" value={fmtOpt(reading?.pvPower, 0, ' W')} accent="text-[#fbbf24]" />
            <MiniStat label="Voltage" value={fmtOpt(reading?.pvVoltage, 1, ' V')} accent="text-[#e6ecf2]" />
            <MiniStat label="Current" value={fmtOpt(reading?.pvCurrent, 2, ' A')} accent="text-[#e6ecf2]" />
          </div>
          <div className="mt-2.5 divide-y divide-[#222d3d]/60 text-xs">
            <DetailRow label="Status" value={reading?.pvStatus ?? 'Standby'} valueClass={statusClass(reading?.pvStatus)} />
            <DetailRow label="Today Energy" value={fmtOpt(reading?.pvTodayKwh, 2, ' kWh')} valueClass="text-[#34d399]" />
            <DetailRow label="Total Energy" value={fmtOpt(reading?.pvTotalKwh, 1, ' kWh')} valueClass="text-[#34d399]" />
          </div>
        </DetailCard>

        {/* Utility / Grid Details */}
        <DetailCard title="Utility / Grid Details" badge={reading?.gridStatus ?? 'Standby'} badgeClass={statusClass(reading?.gridStatus)}>
          <div className="grid grid-cols-3 gap-2">
            <MiniStat label="Power" value={fmtOpt(reading?.gridPower, 0, ' W')} accent="text-[#38bdf8]" />
            <MiniStat label="Voltage" value={fmtOpt(reading?.gridVoltage, 1, ' V')} accent="text-[#e6ecf2]" />
            <MiniStat label="Current" value={fmtOpt(reading?.gridCurrent, 2, ' A')} accent="text-[#e6ecf2]" />
          </div>
          <div className="mt-2.5 divide-y divide-[#222d3d]/60 text-xs">
            <DetailRow label="Grid Status" value={reading?.gridStatus ?? 'Standby'} valueClass={statusClass(reading?.gridStatus)} />
            <DetailRow label="Total Energy" value={fmtOpt(reading?.gridTotalKwh, 1, ' kWh')} valueClass="text-[#38bdf8]" />
          </div>
        </DetailCard>

        {/* AC Load Details */}
        <DetailCard title="AC Load Details" badge={reading?.loadStatus ?? 'Standby'} badgeClass={statusClass(reading?.loadStatus)}>
          <div className="grid grid-cols-3 gap-2">
            <MiniStat label="Power" value={fmtOpt(reading?.loadPower, 0, ' W')} accent="text-[#fb923c]" />
            <MiniStat label="Voltage" value={fmtOpt(reading?.loadVoltage, 1, ' V')} accent="text-[#e6ecf2]" />
            <MiniStat label="Current" value={fmtOpt(reading?.loadCurrent, 2, ' A')} accent="text-[#e6ecf2]" />
          </div>
          <div className="mt-2.5 divide-y divide-[#222d3d]/60 text-xs">
            <DetailRow label="Load Status" value={reading?.loadStatus ?? 'Standby'} valueClass={statusClass(reading?.loadStatus)} />
            <DetailRow label="Today Energy" value={fmtOpt(reading?.loadTodayKwh, 2, ' kWh')} valueClass="text-[#fb923c]" />
            <DetailRow label="Total Energy" value={fmtOpt(reading?.loadTotalKwh, 1, ' kWh')} valueClass="text-[#38bdf8]" />
          </div>
        </DetailCard>

        {/* Battery & Inverter Details */}
        <DetailCard title="Battery & Inverter Details" badge={reading?.chargingStage ?? 'Standby'} badgeClass="text-[#fbbf24]">
          <div className="grid grid-cols-3 gap-2">
            <MiniStat label="SOC" value={soc !== null ? `${soc}%` : '–'} accent={soc !== null && soc < 25 ? 'text-[#f87171]' : 'text-[#34d399]'} />
            <MiniStat label="Voltage" value={fmtOpt(reading?.batteryVoltage, 2, ' V')} accent="text-[#34d399]" />
            <MiniStat label="Current" value={fmtOpt(reading?.batteryCurrent, 2, ' A')} accent="text-[#e6ecf2]" />
          </div>
          {soc !== null && (
            <div className="mt-2.5">
              <div className="mb-1 flex justify-between text-[11px] text-[#8b99ab]">
                <span>Battery Charge Level</span>
                <span className="font-mono font-semibold text-[#e6ecf2]">{soc}%</span>
              </div>
              <div className="h-2 w-full overflow-hidden rounded-full bg-[#1d2635]">
                <div
                  className={`h-full transition-all ${soc < 20 ? 'bg-[#ef4444]' : soc < 45 ? 'bg-[#fb923c]' : 'bg-[#22c55e]'}`}
                  style={{ width: `${Math.max(2, Math.min(100, soc))}%` }}
                />
              </div>
            </div>
          )}
          <div className="mt-2.5 divide-y divide-[#222d3d]/60 text-xs">
            <DetailRow
              label="Battery Power"
              value={fmtOpt(reading?.batteryPower, 1, ' W')}
              valueClass={(reading?.batteryPower ?? 0) > 5 ? 'text-[#34d399]' : (reading?.batteryPower ?? 0) < -5 ? 'text-[#fb923c]' : 'text-[#e6ecf2]'}
            />
            <DetailRow label="Today Min / Max V" value={`${fmtOpt(reading?.todayBatMinV, 2)} / ${fmtOpt(reading?.todayBatMaxV, 2, ' V')}`} />
            <DetailRow label="Battery Temp" value={fmtOpt(reading?.batteryTempC, 1, '°C')} valueClass={(reading?.batteryTempC ?? 0) > 45 ? 'text-[#f87171]' : 'text-[#e6ecf2]'} />
            <DetailRow label="Inverter Temp" value={fmtOpt(reading?.inverterTempC, 1, '°C')} valueClass={(reading?.inverterTempC ?? 0) > 65 ? 'text-[#f87171]' : 'text-[#e6ecf2]'} />
            <DetailRow label="Model Family" value={reading?.profile ?? 'Waiting'} />
          </div>
        </DetailCard>
      </div>

      {/* JK BMS vs EPEVER Settings Audit & Full Lists */}
      <SettingsComparePanel />
    </div>
  );
}

function DetailCard({
  title,
  badge,
  badgeClass,
  children,
}: {
  title: string;
  badge: string;
  badgeClass: string;
  children: React.ReactNode;
}) {
  return (
    <div className="rounded-xl border border-[#222d3d] bg-[#111722] p-4">
      <div className="mb-3 flex items-center justify-between">
        <h3 className="text-[11px] font-bold uppercase tracking-wider text-[#fbbf24]">{title}</h3>
        <span className={`text-[11px] font-semibold ${badgeClass}`}>{badge}</span>
      </div>
      {children}
    </div>
  );
}

function DetailRow({ label, value, valueClass = 'text-[#e6ecf2]' }: { label: string; value: string; valueClass?: string }) {
  return (
    <div className="flex items-center justify-between py-1.5">
      <span className="text-[#8b99ab]">{label}</span>
      <span className={`font-mono font-medium ${valueClass}`}>{value}</span>
    </div>
  );
}

function MiniStat({ label, value, accent }: { label: string; value: string; accent: string }) {
  return (
    <div className="rounded-lg border border-[#222d3d] bg-[#0b1018] p-2.5 text-center">
      <div className="text-[10px] uppercase text-[#8b99ab]">{label}</div>
      <div className={`font-mono text-xs font-bold ${accent}`}>{value}</div>
    </div>
  );
}
