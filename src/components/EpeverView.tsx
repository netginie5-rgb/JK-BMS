import { useEffect, useRef, useState } from 'react';
import { Bluetooth, PlugZap, Unplug, Wifi } from 'lucide-react';
import {
  buildReadInputRegistersRtu,
  buildReadInputRegistersTcp,
  bytesToHex,
  decodeEpeverRegisters,
  EPEVER_STORAGE_KEY,
  fmtOpt,
  parseRtuResponse,
  parseTcpResponse,
  TRACER_BATCHES,
  UPOWER_BATCHES,
  WIFI_WAKE_MAGIC,
  type EpeverProfilePref,
  type EpeverReading,
  type EpeverTransport,
  type EpeverWireProto,
} from '../bms/epever';

interface SavedCfg {
  transport: EpeverTransport;
  wsUrl: string;
  wifiHost: string;
  wifiPort: number;
  wifiProto: EpeverWireProto;
  sendWake: boolean;
  profilePref: EpeverProfilePref;
  slavePref: number;
}

const DEFAULT_CFG: SavedCfg = {
  transport: 'wifi',
  wsUrl: 'ws://192.168.1.50:8765',
  wifiHost: '10.10.100.254',
  wifiPort: 9999,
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

export function EpeverView({ onToast }: EpeverViewProps) {
  const [cfg, setCfg] = useState<SavedCfg>(loadCfg);
  const [connState, setConnState] = useState<'disconnected' | 'connecting' | 'connected' | 'failed'>('disconnected');
  const [statusNote, setStatusNote] = useState(
    'Close official Solar Guardian app first. Use Android APK v3.3.0 for Auto Find WiFi LAN & direct TCP.',
  );
  const [reading, setReading] = useState<EpeverReading | null>(null);
  const [framesOk, setFramesOk] = useState(0);
  const [framesBad, setFramesBad] = useState(0);
  const [lastHex, setLastHex] = useState('No Modbus frame received yet.');
  const [uuidInfo, setUuidInfo] = useState('Not connected.');

  const wsRef = useRef<WebSocket | null>(null);
  const bleDeviceRef = useRef<BleGattLike['device'] | null>(null);
  const pollTimerRef = useRef<number | null>(null);
  const rxBufRef = useRef<number[]>([]);
  const regCacheRef = useRef<Map<number, number>>(new Map());
  const txRef = useRef(1);
  const pollIdxRef = useRef(0);
  const probeStepRef = useRef(0);
  const probingRef = useRef(true);
  const activeProfileRef = useRef<'upower' | 'tracer'>('upower');
  const activeSlaveRef = useRef(1);
  const activeWireRef = useRef<'RTU-TCP' | 'Modbus-TCP' | 'RTU-BLE'>('RTU-TCP');
  const awaitingRef = useRef<{ slaveId: number; startAddr: number; isProbe: boolean; profile: 'upower' | 'tracer' } | null>(null);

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
      const profs: Array<'upower' | 'tracer'> =
        cfg.profilePref === 'upower' ? ['upower'] : cfg.profilePref === 'tracer' ? ['tracer'] : ['upower', 'tracer'];
      const slaves = cfg.slavePref > 0 ? [cfg.slavePref] : [1, 3, 10];
      const combos: Array<{ p: 'upower' | 'tracer'; s: number }> = [];
      profs.forEach((p) => slaves.forEach((s) => combos.push({ p, s })));
      const pick = combos[probeStepRef.current % combos.length];
      probeStepRef.current += 1;
      return {
        slaveId: pick.s,
        startAddr: pick.p === 'upower' ? 0x3500 : 0x3100,
        qty: 4,
        isProbe: true,
        profile: pick.p,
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
    if (parsed.kind === 'exception') return;
    if (pending.isProbe) {
      probingRef.current = false;
      activeProfileRef.current = pending.profile;
      activeSlaveRef.current = pending.slaveId;
      pollIdxRef.current = 0;
    }
    parsed.registers.forEach((v, idx) => regCacheRef.current.set(pending.startAddr + idx, v));
    const hex = bytesToHex(parsed.raw);
    setFramesOk((c) => c + 1);
    setLastHex(hex);
    setStatusNote(
      `Live ${transportLabel} · ${activeWireRef.current} · Slave ${activeSlaveRef.current} · ${activeProfileRef.current === 'upower' ? 'UPower-Hi' : 'Tracer/IPower'}`,
    );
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

  const connectWsBridge = () => {
    stopAll();
    const url = cfg.wsUrl.trim();
    if (!url.startsWith('ws://') && !url.startsWith('wss://')) {
      setConnState('failed');
      setStatusNote('Enter a valid ws:// or wss:// WebSocket-to-TCP bridge URL.');
      return;
    }
    setConnState('connecting');
    setStatusNote(`Opening ${url}…`);
    regCacheRef.current.clear();
    rxBufRef.current = [];
    probingRef.current = cfg.profilePref === 'auto' || cfg.slavePref === 0;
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
        setStatusNote(`Connected to ${url}. Polling read-only 0x04…`);
        onToast('EPEVER WiFi bridge connected', 'ok');
        pollTimerRef.current = window.setInterval(() => {
          if (ws.readyState !== WebSocket.OPEN) return;
          if (awaitingRef.current) setFramesBad((c) => c + 1);
          const spec = nextQuerySpec();
          awaitingRef.current = spec;
          rxBufRef.current = [];
          const req =
            activeWireRef.current === 'Modbus-TCP'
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
        setStatusNote('WebSocket bridge error. For direct TCP (9999/8088/8899/502), use Android APK v3.3.0.');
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
      setStatusNote('Could not open WebSocket bridge URL.');
    }
  };

  const connectBle = async () => {
    if (!btSupported) {
      onToast('Web Bluetooth not supported in this browser', 'bd');
      return;
    }
    stopAll();
    setConnState('connecting');
    setStatusNote('Select your EPEVER / XTRA / eBOX-BLE-01 adapter…');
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
        setStatusNote('EPEVER BLE disconnected.');
      });
      const server = await dev.gatt!.connect();
      const svcs = await server.getPrimaryServices();

      let notifyC: BleCharLike | null = null;
      let writeC: BleCharLike | null = null;
      let used = '';
      let ch2b10: BleCharLike | null = null;
      let ch2b14: BleCharLike | null = null;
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
          if (!anyN && isN && !u.startsWith('00002a')) anyN = c;
          if (!anyW && isW && !u.startsWith('00002a')) anyW = c;
        }
        if (!notifyC && !writeC) {
          const n = chars.find((c) => c.properties.notify || c.properties.indicate) ?? null;
          const w = chars.find((c) => c.properties.write || c.properties.writeWithoutResponse) ?? null;
          if (n && w) {
            notifyC = n;
            writeC = w;
            used = `${svc.uuid.slice(0, 8)} (${n.uuid.slice(4, 8)}/${w.uuid.slice(4, 8)})`;
          }
        }
      }

      if (ch2b10 && ch2b14) {
        notifyC = ch2b10;
        writeC = ch2b14;
        used = 'EPEVER 0x2B14 / 0x2B10';
      } else if ((!notifyC || !writeC) && anyN && anyW) {
        notifyC = anyN;
        writeC = anyW;
        used = `Cross (${anyN.uuid.slice(4, 8)}/${anyW.uuid.slice(4, 8)})`;
      }

      if (!notifyC || !writeC) {
        setConnState('failed');
        setUuidInfo(`Services: ${svcs.map((s) => s.uuid.slice(0, 8)).join(', ') || 'none'}`);
        setStatusNote('No compatible UART BLE service found. Close Solar Guardian app and retry.');
        return;
      }

      setUuidInfo(used);
      await notifyC.startNotifications();
      notifyC.addEventListener('characteristicvaluechanged', (ev) => {
        const dv = ev.target?.value;
        if (!dv) return;
        handleIncoming(new Uint8Array(dv.buffer, dv.byteOffset, dv.byteLength), 'BLE');
      });

      activeWireRef.current = 'RTU-BLE';
      regCacheRef.current.clear();
      rxBufRef.current = [];
      probingRef.current = cfg.profilePref === 'auto' || cfg.slavePref === 0;
      probeStepRef.current = 0;
      pollIdxRef.current = 0;
      if (cfg.profilePref !== 'auto') activeProfileRef.current = cfg.profilePref;
      if (cfg.slavePref > 0) activeSlaveRef.current = cfg.slavePref;

      setConnState('connected');
      setStatusNote(`BLE connected (${dev.name || 'EPEVER'} · ${used}). Probing read-only 0x04…`);
      onToast('EPEVER BLE connected', 'ok');

      pollTimerRef.current = window.setInterval(async () => {
        if (!dev.gatt?.connected || !writeC) return;
        if (awaitingRef.current) setFramesBad((c) => c + 1);
        const spec = nextQuerySpec();
        awaitingRef.current = spec;
        rxBufRef.current = [];
        const frame = buildReadInputRegistersRtu(spec.slaveId, spec.startAddr, spec.qty);
        try {
          if (writeC.properties.writeWithoutResponse && writeC.writeValueWithoutResponse) {
            await writeC.writeValueWithoutResponse(frame);
          } else {
            await writeC.writeValue(frame);
          }
        } catch {
          setFramesBad((c) => c + 1);
        }
      }, 1200);
    } catch (e) {
      setConnState('disconnected');
      setStatusNote(e instanceof Error ? e.message : 'BLE connection cancelled.');
    }
  };

  return (
    <div className="space-y-4">
      {/* Header + Status */}
      <div className="rounded-xl border border-[#222d3d] bg-[#111722] p-4">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-bold text-[#e6ecf2]">Solar Guardian · EPEVER Monitor (Read-Only)</h2>
            <p className="text-xs text-[#8b99ab]">{statusNote}</p>
          </div>
          <span
            className={`rounded-md px-2.5 py-1 text-[11px] font-semibold uppercase ${
              connState === 'connected'
                ? 'bg-[#10b981]/15 text-[#34d399]'
                : connState === 'connecting'
                  ? 'bg-[#f59e0b]/15 text-[#fbbf24]'
                  : connState === 'failed'
                    ? 'bg-[#ef4444]/15 text-[#f87171]'
                    : 'bg-[#1d2635] text-[#8b99ab]'
            }`}
          >
            {connState}
          </span>
        </div>

        {/* Solar Guardian Power Flow Grid */}
        <div className="mb-4 grid grid-cols-3 items-center gap-2 rounded-xl border border-[#222d3d] bg-[#0b1018] p-3 text-center">
          <div className="col-start-2 rounded-lg border border-[#f59e0b]/50 bg-[#111722] p-2">
            <div className="text-[10px] font-bold uppercase text-[#fbbf24]">PV Solar</div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.pvPower, 0, ' W')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {fmtOpt(reading?.pvVoltage, 1, 'V')} · {fmtOpt(reading?.pvCurrent, 1, 'A')}
            </div>
          </div>

          <div className="col-start-1 row-start-2 rounded-lg border border-[#38bdf8]/50 bg-[#111722] p-2">
            <div className="text-[10px] font-bold uppercase text-[#38bdf8]">Grid In</div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.gridPower, 0, ' W')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">{fmtOpt(reading?.gridVoltage, 1, 'V')}</div>
          </div>

          <div className="col-start-2 row-start-2 rounded-xl border border-[#f59e0b] bg-[#161c28] p-2.5">
            <div className="text-[10px] font-bold uppercase text-[#fbbf24]">Inverter</div>
            <div className="text-xs font-bold text-[#e6ecf2]">{reading?.profile ?? 'EPEVER'}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {reading?.chargingStage ?? 'Standby'} · {fmtOpt(reading?.inverterTempC, 0, '°C')}
            </div>
          </div>

          <div className="col-start-3 row-start-2 rounded-lg border border-[#fb923c]/50 bg-[#111722] p-2">
            <div className="text-[10px] font-bold uppercase text-[#fb923c]">AC Load</div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.loadPower, 0, ' W')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {fmtOpt(reading?.loadVoltage, 0, 'V')} · {fmtOpt(reading?.loadCurrent, 1, 'A')}
            </div>
          </div>

          <div className="col-start-2 row-start-3 rounded-lg border border-[#10b981]/50 bg-[#111722] p-2">
            <div className="text-[10px] font-bold uppercase text-[#34d399]">
              Battery{reading?.batterySocPct != null ? ` ${reading.batterySocPct}%` : ''}
            </div>
            <div className="font-mono text-sm font-bold text-[#e6ecf2]">{fmtOpt(reading?.batteryVoltage, 2, ' V')}</div>
            <div className="font-mono text-[10px] text-[#8b99ab]">
              {fmtOpt(reading?.batteryCurrent, 1, 'A')} · {fmtOpt(reading?.batteryTempC, 0, '°C')}
            </div>
          </div>
        </div>

        {/* Energy Yield Row */}
        <div className="mb-4 grid grid-cols-2 gap-2 sm:grid-cols-4">
          <MiniStat label="Today PV" value={fmtOpt(reading?.todayGenKwh, 2, ' kWh')} accent="text-[#fbbf24]" />
          <MiniStat label="Total PV" value={fmtOpt(reading?.totalGenKwh, 1, ' kWh')} accent="text-[#34d399]" />
          <MiniStat label="Today Load" value={fmtOpt(reading?.todayConsumedKwh, 2, ' kWh')} accent="text-[#fb923c]" />
          <MiniStat label="Total Load" value={fmtOpt(reading?.totalConsumedKwh, 1, ' kWh')} accent="text-[#38bdf8]" />
        </div>

        <div className="mb-3 grid grid-cols-2 gap-2">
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
            <Wifi className="h-4 w-4" /> WiFi (Bridge)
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
            <Bluetooth className="h-4 w-4" /> Bluetooth (BLE)
          </button>
        </div>

        {cfg.transport === 'wifi' ? (
          <div className="space-y-3">
            <div className="rounded-lg border border-[#f59e0b]/30 bg-[#1a150b] px-3 py-2 text-xs text-[#fcd34d]">
              <strong>Use Android APK v3.3.0</strong> for <strong>Auto Find EPEVER on WiFi</strong> (scans 9999/8899/8088/502) and direct TCP with zero bridge. Close the official Solar Guardian app first (single TCP slot).
            </div>
            <div className="grid gap-2 sm:grid-cols-3">
              <input
                value={cfg.wsUrl}
                onChange={(e) => setCfg((c) => ({ ...c, wsUrl: e.target.value }))}
                placeholder="ws://192.168.1.50:8765"
                className="rounded-lg border border-[#222d3d] bg-[#0b1018] px-3 py-2 text-xs font-mono text-[#e6ecf2] sm:col-span-2"
              />
              <select
                value={cfg.wifiProto}
                onChange={(e) => setCfg((c) => ({ ...c, wifiProto: e.target.value as EpeverWireProto }))}
                className="rounded-lg border border-[#222d3d] bg-[#0b1018] px-3 py-2 text-xs text-[#e6ecf2]"
              >
                <option value="auto">Auto Proto</option>
                <option value="rtu_tcp">RTU-over-TCP</option>
                <option value="modbus_tcp">Modbus-TCP</option>
              </select>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {connState === 'connected' ? (
                <button
                  type="button"
                  onClick={stopAll}
                  className="inline-flex items-center gap-2 rounded-lg border border-[#ef4444]/50 bg-[#ef4444]/15 px-4 py-2 text-xs font-semibold text-[#f87171] cursor-pointer"
                >
                  <Unplug className="h-4 w-4" /> Disconnect
                </button>
              ) : (
                <button
                  type="button"
                  onClick={connectWsBridge}
                  className="inline-flex items-center gap-2 rounded-lg bg-[#f59e0b] px-4 py-2 text-xs font-bold text-[#090d12] cursor-pointer"
                >
                  <PlugZap className="h-4 w-4" /> Connect WiFi Bridge
                </button>
              )}
              <label className="flex items-center gap-1.5 text-xs text-[#8b99ab]">
                <input
                  type="checkbox"
                  checked={cfg.sendWake}
                  onChange={(e) => setCfg((c) => ({ ...c, sendWake: e.target.checked }))}
                />
                Send RJ45-D wake frame (<code className="font-mono">20020000</code>)
              </label>
            </div>
          </div>
        ) : (
          <div className="space-y-3">
            {!btSupported && (
              <div className="rounded-lg border border-[#ef4444]/30 bg-[#1f1214] px-3 py-2 text-xs text-[#fca5a5]">
                Web Bluetooth not supported here. Use Chrome/Edge or the native Android APK v3.3.0.
              </div>
            )}
            <div className="flex flex-wrap gap-2">
              {connState === 'connected' ? (
                <button
                  type="button"
                  onClick={stopAll}
                  className="inline-flex items-center gap-2 rounded-lg border border-[#ef4444]/50 bg-[#ef4444]/15 px-4 py-2 text-xs font-semibold text-[#f87171] cursor-pointer"
                >
                  <Unplug className="h-4 w-4" /> Disconnect BLE
                </button>
              ) : (
                <button
                  type="button"
                  disabled={!btSupported}
                  onClick={connectBle}
                  className="inline-flex items-center gap-2 rounded-lg bg-[#38bdf8] px-4 py-2 text-xs font-bold text-[#090d12] disabled:opacity-50 cursor-pointer"
                >
                  <Bluetooth className="h-4 w-4" /> Pair EPEVER BLE
                </button>
              )}
            </div>
            <p className="text-[11px] text-[#8b99ab]">
              Supports built-in EPEVER BLE (0x2B14/0x2B10), eBOX-BLE-01 (0xFFE0/0xFFE1), 0xFFF0, and cross-service UART bridges.
            </p>
          </div>
        )}

        <div className="mt-3 flex flex-wrap gap-2 border-t border-[#222d3d] pt-3">
          {(['auto', 'upower', 'tracer'] as EpeverProfilePref[]).map((p) => (
            <button
              key={p}
              type="button"
              onClick={() => setCfg((c) => ({ ...c, profilePref: p }))}
              className={`rounded-md border px-2.5 py-1 text-[11px] font-semibold cursor-pointer ${
                cfg.profilePref === p
                  ? 'border-[#14b8a6] bg-[#14b8a6]/15 text-[#2dd4bf]'
                  : 'border-[#222d3d] bg-[#0b1018] text-[#8b99ab]'
              }`}
            >
              {p === 'auto' ? 'Auto Profile' : p === 'upower' ? 'UPower-Hi' : 'Tracer/IPower'}
            </button>
          ))}
          {[0, 1, 3, 10].map((id) => (
            <button
              key={id}
              type="button"
              onClick={() => setCfg((c) => ({ ...c, slavePref: id }))}
              className={`rounded-md border px-2.5 py-1 text-[11px] font-semibold cursor-pointer ${
                cfg.slavePref === id
                  ? 'border-[#f59e0b] bg-[#f59e0b]/15 text-[#fbbf24]'
                  : 'border-[#222d3d] bg-[#0b1018] text-[#8b99ab]'
              }`}
            >
              {id === 0 ? 'Auto ID' : `ID ${id}`}
            </button>
          ))}
        </div>
      </div>

      {/* Diagnostics */}
      <div className="rounded-xl border border-[#222d3d] bg-[#111722] p-4 text-xs">
        <div className="mb-2 flex items-center justify-between text-[#8b99ab]">
          <span className="font-bold uppercase text-[#f59e0b]">Modbus Diagnostics (FC 0x04)</span>
          <span className="font-mono">
            OK {framesOk} · ERR {framesBad}
          </span>
        </div>
        {cfg.transport === 'ble' && <p className="mb-1 text-[#8b99ab]">GATT UUID: {uuidInfo}</p>}
        <pre className="overflow-x-auto rounded-lg border border-[#222d3d] bg-[#0b1018] p-2.5 font-mono text-[11px] text-[#cbd5e1]">
          {lastHex}
        </pre>
      </div>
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
