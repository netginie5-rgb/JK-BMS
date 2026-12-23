import { useEffect, useRef, useState } from 'react';
import { onAuthStateChanged, signInWithPopup, signOut, type User } from 'firebase/auth';
import {
  AlertTriangle,
  Bell,
  BellOff,
  Check,
  Copy,
  Link2,
  LogIn,
  LogOut,
  Radio,
  Share2,
  Trash2,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { auth, googleProvider } from '../lib/firebase';
import {
  computeIndependentBackup,
  estimateSocPctFromCellV,
  formatDriftTime,
  nominalPackVoltage,
  resolveSohPct,
} from '../bms/protocol';
import {
  buildWatchUrl,
  deleteUserMonitor,
  isValidStreamId,
  normalizeStreamId,
  optNum,
  parseRemoteExtras,
  saveUserMonitor,
  subscribeBmsStream,
  subscribeEpeverStream,
  subscribeUserMonitors,
  type RemoteBmsStream,
  type RemoteEpeverStream,
  type SavedMonitor,
} from '../lib/remoteSync';

interface RemoteMonitorViewProps {
  initialWatchId: string;
  hostEnabled: boolean;
  hostStreamId: string;
  hostStatus: string;
  hostLastPushAt: number;
  hostIntervalSec: number;
  hasLocalReading: boolean;
  onToggleHost: (enable: boolean) => void;
  onChangeHostInterval: (sec: number) => void;
  onChangeWatchId: (streamId: string) => void;
  onToast: (text: string, tone?: 'ok' | 'wn' | 'bd') => void;
}

function fmt(v: number, dec = 2): string {
  return Number.isFinite(v) ? v.toFixed(dec) : '–';
}

function signed(v: number, dec = 1): string {
  return `${v >= 0 ? '+' : ''}${fmt(v, dec)}`;
}

const HOURLY_NOTIF_INTERVAL_MS = 3_600_000;
const HOURLY_ENABLED_KEY = 'jk_remote_hourly_enabled';
const HOURLY_LAST_KEY = 'jk_remote_hourly_last_ms';

function readHourlyEnabled(): boolean {
  try {
    return localStorage.getItem(HOURLY_ENABLED_KEY) !== '0';
  } catch {
    return true;
  }
}

function readHourlyLastMs(): number {
  try {
    return Number(localStorage.getItem(HOURLY_LAST_KEY) || '0') || 0;
  } catch {
    return 0;
  }
}

function fmtOpt(v: number, dec = 1, unit = '', sentinel = -1): string {
  const n = optNum(v, sentinel);
  return Number.isFinite(n) ? `${n.toFixed(dec)}${unit}` : '–';
}

function epeverStatusClass(status?: string): string {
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

export function RemoteMonitorView({
  initialWatchId,
  hostEnabled,
  hostStreamId,
  hostStatus,
  hostLastPushAt,
  hostIntervalSec,
  hasLocalReading,
  onToggleHost,
  onChangeHostInterval,
  onChangeWatchId,
  onToast,
}: RemoteMonitorViewProps) {
  const [user, setUser] = useState<User | null>(null);
  const [authReady, setAuthReady] = useState(false);
  const [savedMonitors, setSavedMonitors] = useState<SavedMonitor[]>([]);

  const [watchInput, setWatchInput] = useState(initialWatchId);
  const [activeWatchId, setActiveWatchId] = useState(initialWatchId);
  const [remote, setRemote] = useState<RemoteBmsStream | null>(null);
  const [remoteEpever, setRemoteEpever] = useState<RemoteEpeverStream | null>(null);
  const [watchError, setWatchError] = useState<string | null>(null);
  const [copiedKey, setCopiedKey] = useState<'code' | 'link' | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [hourlyEnabled, setHourlyEnabled] = useState<boolean>(readHourlyEnabled);
  const [lastHourlyMs, setLastHourlyMs] = useState<number>(readHourlyLastMs);
  const [notifPerm, setNotifPerm] = useState<NotificationPermission | 'unsupported'>(() =>
    typeof window !== 'undefined' && 'Notification' in window ? Notification.permission : 'unsupported',
  );
  const lastSeqRef = useRef<number>(-1);
  const lastChangeLocalRef = useRef<number>(0);

  useEffect(() => {
    const t = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);

  useEffect(() => {
    const unsub = onAuthStateChanged(auth, (u) => {
      setUser(u);
      setAuthReady(true);
    });
    return unsub;
  }, []);

  useEffect(() => {
    if (!authReady || !user) {
      setSavedMonitors([]);
      return;
    }
    return subscribeUserMonitors(
      user.uid,
      (list) => setSavedMonitors(list),
      () => {},
    );
  }, [authReady, user]);

  useEffect(() => {
    lastSeqRef.current = -1;
    lastChangeLocalRef.current = 0;
    if (!activeWatchId || !isValidStreamId(activeWatchId)) {
      setRemote(null);
      setRemoteEpever(null);
      setWatchError(null);
      return;
    }
    setWatchError(null);
    const unsubBms = subscribeBmsStream(
      activeWatchId,
      (data) => {
        if (data) {
          const nowLocal = Date.now();
          if (data.seq > lastSeqRef.current || lastSeqRef.current < 0) {
            const firstSight = lastSeqRef.current < 0;
            lastSeqRef.current = data.seq;
            lastChangeLocalRef.current =
              firstSight && data.updatedAtMs > 0 && Math.abs(nowLocal - data.updatedAtMs) > 60000 && nowLocal > data.updatedAtMs
                ? data.updatedAtMs
                : nowLocal;
          }
        }
        setRemote(data);
      },
      (err) => setWatchError(err.message),
    );
    const unsubEpever = subscribeEpeverStream(
      activeWatchId,
      (data) => setRemoteEpever(data),
      () => {},
    );
    return () => {
      unsubBms();
      unsubEpever();
    };
  }, [activeWatchId]);

  const handleCopy = async (text: string, kind: 'code' | 'link') => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedKey(kind);
      window.setTimeout(() => setCopiedKey(null), 2000);
      onToast(kind === 'link' ? 'Watch link copied' : 'Pairing code copied', 'ok');
    } catch {
      onToast('Clipboard unavailable — copy manually', 'wn');
    }
  };

  const handleShare = async () => {
    const url = buildWatchUrl(hostStreamId);
    if (navigator.share) {
      try {
        await navigator.share({
          title: 'JK BMS Live Remote Monitor',
          text: `Watch my JK BMS live (Code: ${hostStreamId})`,
          url,
        });
        return;
      } catch {
        // User cancelled share sheet
      }
    }
    await handleCopy(url, 'link');
  };

  const handleWatchSubmit = () => {
    const cleaned = normalizeStreamId(watchInput);
    if (!isValidStreamId(cleaned)) {
      onToast('Enter a valid 16–64 character pairing code or watch link', 'wn');
      return;
    }
    setWatchInput(cleaned);
    setActiveWatchId(cleaned);
    onChangeWatchId(cleaned);
  };

  const handleSignIn = async () => {
    try {
      await signInWithPopup(auth, googleProvider);
      onToast('Signed in to save remote monitors', 'ok');
    } catch {
      onToast('Sign-in cancelled or blocked', 'wn');
    }
  };

  const handleBookmark = async () => {
    if (!user || !activeWatchId || !isValidStreamId(activeWatchId)) return;
    try {
      await saveUserMonitor(activeWatchId, remote?.deviceName || 'JK BMS');
      onToast('Saved to your account', 'ok');
    } catch {
      onToast('Could not save monitor', 'bd');
    }
  };

  const localRefMs = lastChangeLocalRef.current || remote?.updatedAtMs || 0;
  const ageSec = remote && localRefMs > 0 ? Math.max(0, Math.floor((nowMs - localRefMs) / 1000)) : -1;
  const isStale = remote ? ageSec > Math.max(20, hostIntervalSec * 6) : true;
  const parsedExtras = remote ? parseRemoteExtras(remote.extrasJson) : null;
  const packLowV = remote ? remote.uvp * remote.cellCount : 0;
  const packHighV = remote ? remote.ovp * remote.cellCount : 0;
  const vCurveLabel = remote && remote.ovp < 3.8 ? 'LFP curve' : 'NMC';
  const vPctPack = remote
    ? estimateSocPctFromCellV(remote.packV / Math.max(1, remote.cellCount), remote.uvp, remote.ovp)
    : 0;
  const vPctLow = remote ? estimateSocPctFromCellV(remote.lowV, remote.uvp, remote.ovp) : 0;
  const vPctHigh = remote ? estimateSocPctFromCellV(remote.highV, remote.uvp, remote.ovp) : 0;
  const vEstAh = remote ? (vPctLow / 100) * remote.capacityAh : 0;
  const remoteEqCyc = parsedExtras?.lf && remote ? parsedExtras.lf.ao / Math.max(1, remote.capacityAh) : 0;
  const remoteCycCount = remote ? Math.max(remote.cycles, Math.floor(remoteEqCyc)) : 0;
  const remoteRatedCyc = parsedExtras?.id?.rc || 6000;
  const remoteSoh = remote
    ? resolveSohPct({ p: 'R', soh: remote.sohPct }, [], remote.capacityAh, remoteCycCount, remoteRatedCyc)
    : { value: 100, source: 'Est' as const };
  const remoteIndBackup = remote
    ? computeIndependentBackup({
        lowCellV: remote.lowV,
        avgCellV: remote.cells?.length ? remote.cells.reduce((a, b) => a + b, 0) / remote.cells.length : remote.lowV,
        tempC: remote.temp1C,
        packV: remote.packV,
        currentA: remote.currentA,
        cellCount: remote.cellCount,
        capacityAh: remote.capacityAh,
        uvp: remote.uvp,
        ovp: remote.ovp,
        cellIrMohm: parsedExtras?.ir?.d ?? null,
        actual: parsedExtras?.act
          ? {
              remAh: parsedExtras.act.rem ?? null,
              capEstAh: parsedExtras.act.cap,
              lastCalLabel: parsedExtras.act.cal,
            }
          : null,
        lifetime: parsedExtras?.lf
          ? { dis: parsedExtras.lf.d, ahOut: parsedExtras.lf.ao, whOut: parsedExtras.lf.wo }
          : null,
      })
    : null;
  const avgCell = remote && remote.cells.length ? remote.cellSumV / remote.cells.length : 0;
  const minCell = remote ? Math.min(...remote.cells) - 0.005 : 0;
  const maxCell = remote ? Math.max(...remote.cells) + 0.005 : 0;
  const spanV = Math.max(0.001, maxCell - minCell);

  const buildRemoteHourlyBody = (): { title: string; body: string } | null => {
    if (!remote) return null;
    const nomV = nominalPackVoltage(remote.cellCount, remote.ovp);
    const storedKwh = (remote.remAh * nomV) / 1000;
    const lines = [
      `SOC: ${remote.socPct}% (${fmt(remote.remAh, 0)}/${fmt(remote.capacityAh, 0)} Ah · ${fmt(storedKwh, 2)} kWh)`,
      `Pack: ${fmt(remote.packV, 2)}V | ${signed(remote.currentA, 1)}A | ${signed(remote.powerW, 0)}W · ${remote.etaText}`,
      `SoH: ${remoteSoh.value}% (${remoteSoh.source}) · Cyc ${remoteCycCount}/${remoteRatedCyc} · V Est: ${fmt(vEstAh, 0)}Ah (${fmt(vPctLow, 0)}%)`,
      `Cells: ${fmt(remote.lowV, 3)}–${fmt(remote.highV, 3)}V (Δ${fmt(remote.spreadMv / 1000, 3)}V) · Hi C${remote.highIndex + 1}/Lo C${remote.lowIndex + 1}`,
      `Temps: T1 ${fmt(remote.temp1C, 1)}° / T2 ${fmt(remote.temp2C, 1)}° / MOS ${fmt(remote.tempMosC, 1)}°C · BAL ${remote.balanceActive ? `${fmt(Math.abs(remote.balanceA), 2)}A` : 'Idle'}`,
    ];
    if (parsedExtras?.u24 && parsedExtras.u24.p > 0) {
      lines.push(`24h: ${fmt(parsedExtras.u24.wo / 1000, 2)} kWh out / ${fmt(parsedExtras.u24.wi / 1000, 2)} kWh in`);
    }
    if (parsedExtras?.ir?.d) {
      lines.push(`IR: ${fmt(parsedExtras.ir.d, 2)} mΩ`);
    }
    if (remote.warningSummary) {
      lines.push(`Warnings: ${remote.warningSummary}`);
    }
    if (remoteEpever) {
      lines.push(
        `Inverter: PV ${fmtOpt(remoteEpever.pvPower, 0, 'W')} (${fmtOpt(remoteEpever.pvTodayKwh, 2, 'kWh')}) · Grid ${fmtOpt(remoteEpever.gridPower, 0, 'W')} · Load ${fmtOpt(remoteEpever.loadPower, 0, 'W')}`,
      );
    }
    return {
      title: `JK BMS Hourly · ${remote.socPct}% · ${fmt(remote.packV, 2)}V`,
      body: lines.join('\n'),
    };
  };

  const pushBrowserHourlyNotif = (manual = false) => {
    if (typeof window === 'undefined' || !('Notification' in window)) {
      if (manual) onToast('Browser notifications unavailable', 'wn');
      return;
    }
    if (Notification.permission !== 'granted') {
      if (manual) onToast('Allow notifications to receive 1h reports', 'wn');
      return;
    }
    const payload = buildRemoteHourlyBody();
    if (!payload) {
      if (manual) onToast('Waiting for remote BMS data first', 'wn');
      return;
    }
    try {
      new Notification(payload.title, {
        body: payload.body,
        tag: 'jk-bms-remote-hourly',
      });
      const ts = Date.now();
      setLastHourlyMs(ts);
      try {
        localStorage.setItem(HOURLY_LAST_KEY, String(ts));
      } catch {}
      if (manual) onToast('Hourly summary notification sent', 'ok');
    } catch {
      if (manual) onToast('Notification blocked by browser', 'wn');
    }
  };

  const handleToggleHourlyNotif = async () => {
    const next = !hourlyEnabled;
    if (next && typeof window !== 'undefined' && 'Notification' in window && Notification.permission === 'default') {
      try {
        const res = await Notification.requestPermission();
        setNotifPerm(res);
      } catch {}
    }
    setHourlyEnabled(next);
    try {
      localStorage.setItem(HOURLY_ENABLED_KEY, next ? '1' : '0');
    } catch {}
    if (next && lastHourlyMs === 0) {
      const ts = Date.now();
      setLastHourlyMs(ts);
      try {
        localStorage.setItem(HOURLY_LAST_KEY, String(ts));
      } catch {}
    }
    onToast(next ? 'Hourly remote notifications ON' : 'Hourly remote notifications OFF', 'ok');
  };

  useEffect(() => {
    if (!activeWatchId || !remote || !hourlyEnabled || notifPerm !== 'granted') return;
    if (lastHourlyMs === 0) {
      const ts = Date.now();
      setLastHourlyMs(ts);
      try {
        localStorage.setItem(HOURLY_LAST_KEY, String(ts));
      } catch {}
      return;
    }
    if (nowMs - lastHourlyMs >= HOURLY_NOTIF_INTERVAL_MS) {
      pushBrowserHourlyNotif(false);
    }
  }, [nowMs, activeWatchId, remote, hourlyEnabled, notifPerm, lastHourlyMs]);

  const hourlyNextMin =
    hourlyEnabled && lastHourlyMs > 0
      ? Math.max(0, Math.ceil((lastHourlyMs + HOURLY_NOTIF_INTERVAL_MS - nowMs) / 60000))
      : 60;

  return (
    <div className="space-y-3">
      {/* Compact Dual Control Header */}
      <div className="grid gap-3 md:grid-cols-2">
        {/* Host Panel */}
        <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3">
          <div className="mb-2 flex items-center justify-between gap-2">
            <span className="inline-flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wider text-[#f59e0b]">
              <Radio className="h-3.5 w-3.5" aria-hidden="true" />
              Host (Broadcast to Cloud)
            </span>
            <button
              type="button"
              onClick={() => onToggleHost(!hostEnabled)}
              className={`rounded-md px-3 py-1 text-xs font-bold cursor-pointer transition-colors ${
                hostEnabled
                  ? 'border border-[#10b981]/60 bg-[#10b981]/15 text-[#10b981]'
                  : 'bg-[#f59e0b] text-[#0a0b0e] hover:bg-[#fbbf24]'
              }`}
            >
              {hostEnabled ? 'Stop Hosting' : 'Start Hosting'}
            </button>
          </div>
          <p className="text-[11px] text-[#8a94a6]">
            {hasLocalReading
              ? hostEnabled
                ? `${hostStatus}${hostLastPushAt ? ` · ${Math.max(0, Math.floor((nowMs - hostLastPushAt) / 1000))}s ago` : ''}`
                : 'Ready to stream live Bluetooth readings to any phone.'
              : 'Connect a JK BMS here (or in the Android APK Host mode) to broadcast live data.'}
          </p>
          <div className="mt-2 flex flex-wrap items-center gap-1.5 text-[10.5px]">
            <span className="text-[#94a3b8]">Refresh:</span>
            {[2, 5, 10, 15, 30, 60, 120, 300].map((sec) => {
              const label = sec >= 60 ? `${sec / 60}m` : `${sec}s`;
              return (
                <button
                  key={sec}
                  type="button"
                  onClick={() => onChangeHostInterval(sec)}
                  className={`rounded border px-2 py-0.5 font-mono font-semibold cursor-pointer ${
                    hostIntervalSec === sec
                      ? 'border-[#f59e0b] bg-[#f59e0b]/20 text-[#fbbf24]'
                      : 'border-[#24344d] bg-[#162033] text-[#cbd5e1] hover:border-[#f59e0b]/50'
                  }`}
                >
                  {label}
                </button>
              );
            })}
          </div>
          {hostEnabled && (
            <div className="mt-2.5 space-y-2 rounded-lg border border-[#24344d] bg-[#191d26] p-2.5">
              <div className="flex items-center justify-between gap-2">
                <div className="min-w-0">
                  <div className="text-[10px] uppercase text-[#8a94a6]">Pairing Code</div>
                  <div className="truncate font-mono text-xs font-bold text-[#f3f4f6]">
                    {hostStreamId}
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => handleCopy(hostStreamId, 'code')}
                  className="inline-flex shrink-0 items-center gap-1 rounded border border-[#24344d] bg-[#0f172a] px-2 py-1 text-[11px] text-[#cbd5e1] cursor-pointer hover:border-[#f59e0b]"
                >
                  {copiedKey === 'code' ? <Check className="h-3 w-3 text-[#10b981]" /> : <Copy className="h-3 w-3" />}
                  Code
                </button>
              </div>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => handleCopy(buildWatchUrl(hostStreamId), 'link')}
                  className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-md border border-[#24344d] bg-[#0f172a] px-2.5 py-1.5 text-[11px] font-semibold text-[#f3f4f6] cursor-pointer hover:border-[#f59e0b]"
                >
                  <Link2 className="h-3.5 w-3.5 text-[#f59e0b]" />
                  Copy Watch Link
                </button>
                <button
                  type="button"
                  onClick={handleShare}
                  className="inline-flex items-center justify-center gap-1.5 rounded-md bg-[#f59e0b] px-3 py-1.5 text-[11px] font-bold text-[#0a0b0e] cursor-pointer hover:bg-[#fbbf24]"
                >
                  <Share2 className="h-3.5 w-3.5" />
                  Share
                </button>
              </div>
            </div>
          )}
        </section>

        {/* Viewer Input Panel */}
        <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3">
          <div className="mb-2 flex items-center justify-between gap-2">
            <span className="inline-flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wider text-[#38bdf8]">
              {remote && !isStale ? (
                <Wifi className="h-3.5 w-3.5 text-[#10b981]" />
              ) : (
                <WifiOff className="h-3.5 w-3.5 text-[#8a94a6]" />
              )}
              Watch Remote Battery
            </span>
            {authReady && (
              <button
                type="button"
                onClick={user ? () => signOut(auth) : handleSignIn}
                className="inline-flex items-center gap-1 rounded border border-[#24344d] bg-[#191d26] px-2 py-1 text-[10px] font-semibold text-[#cbd5e1] cursor-pointer hover:border-[#f59e0b]"
              >
                {user ? <LogOut className="h-3 w-3" /> : <LogIn className="h-3 w-3" />}
                {user ? 'Sign Out' : 'Sign In'}
              </button>
            )}
          </div>
          <div className="flex gap-2">
            <input
              type="text"
              value={watchInput}
              onChange={(e) => setWatchInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') handleWatchSubmit();
              }}
              placeholder="Paste pairing code (jk-...)"
              className="min-w-0 flex-1 rounded-md border border-[#24344d] bg-[#0a0b0e] px-2.5 py-1.5 font-mono text-xs text-[#f3f4f6] placeholder:text-[#64748b] focus:border-[#f59e0b] focus:outline-none"
            />
            <button
              type="button"
              onClick={handleWatchSubmit}
              className="shrink-0 rounded-md bg-[#38bdf8] px-3 py-1.5 text-xs font-bold text-[#0a0b0e] cursor-pointer hover:bg-[#7dd3fc]"
            >
              Watch
            </button>
          </div>
          <div className="mt-2 flex flex-wrap items-center justify-between gap-2 text-[10.5px] text-[#8a94a6]">
            <span>
              {activeWatchId
                ? remote
                  ? isStale
                    ? `STALE · last update ${ageSec}s ago (${remote.hostPlatform})`
                    : `LIVE · ${ageSec}s ago · ${remote.hostPlatform}`
                  : watchError
                    ? 'Unable to read stream'
                    : 'Waiting for Host phone to publish…'
                : 'Paste the pairing code from the phone connected to your JK BMS.'}
            </span>
            {user && activeWatchId && isValidStreamId(activeWatchId) && (
              <button
                type="button"
                onClick={handleBookmark}
                className="font-semibold text-[#f59e0b] cursor-pointer hover:underline"
              >
                Save bookmark
              </button>
            )}
          </div>
          <div className="mt-2 flex flex-wrap items-center justify-between gap-2 border-t border-[#24344d]/70 pt-2 text-[10.5px] text-[#8a94a6]">
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={handleToggleHourlyNotif}
                className={`inline-flex items-center gap-1 rounded border px-2 py-0.5 font-semibold cursor-pointer ${
                  hourlyEnabled && notifPerm === 'granted'
                    ? 'border-[#10b981]/60 bg-[#10b981]/15 text-[#10b981]'
                    : hourlyEnabled
                      ? 'border-[#f59e0b]/60 bg-[#f59e0b]/15 text-[#fbbf24]'
                      : 'border-[#24344d] bg-[#191d26] text-[#8a94a6]'
                }`}
              >
                {hourlyEnabled ? <Bell className="h-3 w-3" /> : <BellOff className="h-3 w-3" />}
                1h Alert {hourlyEnabled ? (notifPerm === 'granted' ? 'ON' : 'Allow') : 'OFF'}
              </button>
              {remote && (
                <button
                  type="button"
                  onClick={() => pushBrowserHourlyNotif(true)}
                  className="rounded border border-[#24344d] bg-[#191d26] px-2 py-0.5 font-semibold text-[#cbd5e1] cursor-pointer hover:border-[#38bdf8]"
                >
                  Send Now
                </button>
              )}
            </div>
            {hourlyEnabled && activeWatchId && remote && notifPerm === 'granted' && (
              <span className="font-mono text-[#38bdf8]">Next in {hourlyNextMin}m</span>
            )}
          </div>
          {user && savedMonitors.length > 0 && (
            <div className="mt-2 flex flex-wrap gap-1.5">
              {savedMonitors.map((m) => (
                <div
                  key={m.streamId}
                  className="inline-flex items-center gap-1 rounded border border-[#24344d] bg-[#191d26] px-2 py-0.5 text-[10.5px]"
                >
                  <button
                    type="button"
                    onClick={() => {
                      setWatchInput(m.streamId);
                      setActiveWatchId(m.streamId);
                      onChangeWatchId(m.streamId);
                    }}
                    className="font-semibold text-[#cbd5e1] cursor-pointer hover:text-[#f59e0b]"
                  >
                    {m.label}
                  </button>
                  <button
                    type="button"
                    aria-label="Remove bookmark"
                    onClick={() => deleteUserMonitor(m.streamId)}
                    className="text-[#64748b] cursor-pointer hover:text-[#f43f5e]"
                  >
                    <Trash2 className="h-3 w-3" />
                  </button>
                </div>
              ))}
            </div>
          )}
        </section>
      </div>

      {/* Live Remote Telemetry Cockpit */}
      {remote && (
        <div className="space-y-2.5">
          {remote.warningSummary && (
            <div
              className={`flex items-start gap-2 rounded-lg border px-3 py-2 text-xs ${
                remote.severity === 'CRITICAL'
                  ? 'border-[#f43f5e]/60 bg-[#231012] text-[#fca5a5]'
                  : 'border-[#fb923c]/60 bg-[#23180a] text-[#fdba74]'
              }`}
            >
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              <span className="font-medium">{remote.warningSummary}</span>
            </div>
          )}

          {/* Hero */}
          <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-3">
                <div>
                  <div className="text-[9px] font-bold uppercase tracking-wider text-[#8a94a6]">BMS SOC</div>
                  <div className="font-mono text-3xl font-bold leading-none text-[#f59e0b]">
                    {remote.socPct}%
                  </div>
                  <div className="mt-0.5 text-[10px] font-mono text-[#8a94a6]">
                    {fmt(remote.remAh, 0)}/{fmt(remote.nomAh, 0)} Ah
                  </div>
                </div>
                {remoteIndBackup && (
                  <div className="rounded-lg border border-[#38bdf8]/50 bg-[#070c16] px-2.5 py-1.5 font-mono">
                    <div className="text-[9px] font-bold uppercase tracking-wider text-[#38bdf8]">
                      Ind. Backup ({remoteIndBackup.energySource})
                    </div>
                    <div
                      className={`text-xl font-bold leading-tight ${
                        remoteIndBackup.backupHours !== null && remoteIndBackup.backupHours < 1
                          ? 'text-[#f43f5e]'
                          : remoteIndBackup.backupHours !== null && remoteIndBackup.backupHours < 3
                            ? 'text-[#fbbf24]'
                            : 'text-[#38bdf8]'
                      }`}
                    >
                      {remoteIndBackup.backupLabel}
                    </div>
                    <div className="text-[9.5px] text-[#94a3b8]">
                      {fmt(remoteIndBackup.socPct, 0)}% · {fmt(remoteIndBackup.usableAcKwh, 1)} kWh AC · {Math.round(remoteIndBackup.reservePctUsed)}% res ·{' '}
                      {remoteIndBackup.loadW > 1 ? `${fmt(remoteIndBackup.loadW, 0)}W ${remoteIndBackup.loadSource}` : 'No load'}
                    </div>
                  </div>
                )}
              </div>
              <div className="text-right font-mono">
                <div className="text-2xl font-bold text-[#f3f4f6]">{fmt(remote.packV, 2)} V</div>
                <div
                  className={`text-sm font-bold ${
                    remote.powerW > 5
                      ? 'text-[#10b981]'
                      : remote.powerW < -5
                        ? 'text-[#f43f5e]'
                        : 'text-[#cbd5e1]'
                  }`}
                >
                  {signed(remote.currentA, 1)} A · {signed(remote.powerW, 0)} W
                </div>
                <div className="text-[10.5px] text-[#8a94a6]">
                  {remote.deviceName} ·{' '}
                  <span className={isStale ? 'text-[#fb923c]' : 'text-[#10b981]'}>
                    {isStale ? `STALE ${ageSec}s` : `LIVE ${ageSec}s`}
                  </span>{' '}
                  · CHG {remote.chargeOn ? 'ON' : 'OFF'} / DSG {remote.dischargeOn ? 'ON' : 'OFF'}
                </div>
              </div>
            </div>

            {/* Volt % Bar */}
            <div className="mt-3">
              <div className="mb-1 flex items-center justify-between font-mono text-[10.5px]">
                <span className="text-[#8a94a6]">
                  Volt % ({vCurveLabel} · {fmt(packLowV, 1)}–{fmt(packHighV, 1)}V)
                </span>
                <span className="font-semibold text-[#38bdf8]">
                  Pack {fmt(vPctPack, 0)}% · Lo {fmt(vPctLow, 0)}% · Hi {fmt(vPctHigh, 0)}% (~
                  {fmt(vEstAh, 0)}Ah)
                </span>
              </div>
              <div className="h-1.5 w-full overflow-hidden rounded-full bg-[#252b37]">
                <div
                  className={`h-full rounded-full ${
                    vPctLow <= 15
                      ? 'bg-[#f43f5e]'
                      : vPctLow <= 25
                        ? 'bg-[#fb923c]'
                        : 'bg-[#38bdf8]'
                  }`}
                  style={{ width: `${Math.max(2, Math.min(100, vPctPack))}%` }}
                />
              </div>
            </div>
          </section>

          {/* Compact KPIs */}
          <div className="grid grid-cols-3 gap-1.5 sm:grid-cols-6">
            {[
              ['SPREAD', `${fmt(remote.spreadMv, 0)} mV`, remote.spreadMv >= 25 ? '#f43f5e' : '#10b981'],
              ['AVG CELL', `${fmt(avgCell, 3)} V`, '#f3f4f6'],
              ['HI / LO', `C${remote.highIndex + 1}/C${remote.lowIndex + 1}`, '#38bdf8'],
              ['TEMPS', `${fmt(remote.temp1C, 0)}/${fmt(remote.temp2C, 0)}°`, '#cbd5e1'],
              ['MOS', `${fmt(remote.tempMosC, 1)} °C`, '#f59e0b'],
              ['SOH / CYC', `${remoteSoh.value}% (${remoteSoh.source}) · ${remoteCycCount}`, remoteSoh.value < 80 ? '#f43f5e' : remoteSoh.value < 90 ? '#fbbf24' : '#f3f4f6'],
            ].map(([label, val, col]) => (
              <div
                key={label}
                className="rounded-lg border border-[#24344d] bg-[#0f172a] px-2.5 py-2"
              >
                <div className="text-[9.5px] uppercase text-[#8a94a6]">{label}</div>
                <div className="truncate font-mono text-xs font-bold" style={{ color: col }}>
                  {val}
                </div>
              </div>
            ))}
          </div>

          {/* Cell Matrix */}
          {(() => {
            const extras = parseRemoteExtras(remote.extrasJson);
            const cellIrArr = extras?.cellIr || [];
            const driftMap = extras?.dr || {};
            const half = Math.max(1, Math.ceil(remote.cells.length / 2));
            return (
              <>
                <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3">
                  <div className="mb-2 flex items-center justify-between text-[10.5px] font-bold uppercase tracking-wider text-[#f59e0b]">
                    <span>Cell Matrix ({remote.cells.length}S)</span>
                    <span className="font-mono font-normal text-[#8a94a6]">
                      {remote.balanceActive ? `BAL ${fmt(Math.abs(remote.balanceA), 2)} A` : 'BAL Idle'}
                      {extras?.ir?.d ? ` · IR ${fmt(extras.ir.d, 2)} mΩ` : extras?.ir?.s !== undefined ? ` · IR ${extras.ir.s}/3` : ''}
                    </span>
                  </div>
                  <div className="grid grid-cols-4 gap-1.5 sm:grid-cols-8">
                    {remote.cells.map((v, idx) => {
                      const devV = v - avgCell;
                      const pct = Math.max(6, Math.min(100, ((v - minCell) / spanV) * 100));
                      const isHi = idx === remote.highIndex;
                      const isLo = idx === remote.lowIndex;
                      const cTemp = idx < half ? remote.temp1C : remote.temp2C;
                      const cIr = cellIrArr[idx];
                      const dSec = driftMap[String(idx)] || 0;
                      return (
                        <div
                          key={idx}
                          className={`rounded-md border bg-[#191d26] p-1.5 font-mono ${
                            isHi
                              ? 'border-[#38bdf8]/70'
                              : isLo
                                ? 'border-[#fb923c]/70'
                                : 'border-[#24344d]'
                          }`}
                        >
                          <div className="flex justify-between text-[9px] text-[#8a94a6]">
                            <span className="font-bold text-[#cbd5e1]">C{idx + 1}</span>
                            <span>{isHi ? 'HI' : isLo ? 'LO' : ''}</span>
                          </div>
                          <div className="text-xs font-bold text-[#f3f4f6]">{fmt(v, 3)}</div>
                          <div className="my-0.5 h-1 w-full rounded bg-[#252b37]">
                            <div
                              className="h-full rounded bg-[#f59e0b]"
                              style={{ width: `${pct}%` }}
                            />
                          </div>
                          <div className="text-[9px] text-[#cbd5e1]">{signed(devV, 3)}V</div>
                          <div className="flex justify-between text-[8.5px] text-[#8a94a6]">
                            <span>{fmt(cTemp, 1)}°</span>
                            <span>{cIr && cIr > 0.02 ? `${fmt(cIr, 1)}mΩ` : ''}</span>
                          </div>
                          {dSec >= 1 && (
                            <div className="text-[8.5px] text-[#fbbf24]">D {formatDriftTime(dSec)}</div>
                          )}
                        </div>
                      );
                    })}
                  </div>
                </section>

                {/* Combined Energy, Independent ∫I·dt, Consumption Projections & Device Identity */}
                <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3">
                  <div className="mb-2 flex flex-wrap items-center justify-between gap-2 border-b border-[#24344d] pb-2">
                    <span className="text-[10.5px] font-bold uppercase tracking-wider text-[#f59e0b]">
                      Energy, Projections &amp; Device Identity
                    </span>
                    <span className="font-mono text-[10px] text-[#38bdf8]">
                      {extras ? extras.act?.cal || 'Synced' : 'Update host app for full stats'}
                    </span>
                  </div>
                  {(() => {
                    const dk = extras?.dk;
                    const act = extras?.act;
                    const lf = extras?.lf;
                    const dev = extras?.dev;
                    const id = extras?.id;
                    const u24 = extras?.u24;
                    const hrs = lf ? lf.c / 3600 : 0;
                    const kWhPerHr = lf && hrs > 0.05 ? lf.wo / 1000 / hrs : 0;
                    const ahPerHr = lf && hrs > 0.05 ? lf.ao / hrs : 0;
                    const kWh24 = u24 && u24.p > 0 ? u24.wo / 1000 : kWhPerHr * 24;
                    const ah24 = u24 && u24.p > 0 ? u24.ao : ahPerHr * 24;
                    const kDay = kWhPerHr * 24;
                    const aDay = ahPerHr * 24;
                    const kInDay = lf && hrs > 0.05 ? (lf.wi / 1000 / hrs) * 24 : 0;
                    const aInDay = lf && hrs > 0.05 ? (lf.ai / hrs) * 24 : 0;
                    const nomV = nominalPackVoltage(remote.cellCount, remote.ovp);
                    const storedKwh = (remote.remAh * nomV) / 1000;
                    const backupHrs = kDay > 0.05 ? storedKwh / (kDay / 24) : null;
                    const eqCycles = lf ? lf.ao / Math.max(1, remote.capacityAh) : 0;
                    const cycCount = Math.max(remote.cycles, Math.floor(eqCycles));
                    const ratedCycles = id?.rc || 6000;
                    const maker = [id?.br, id?.mo].filter(Boolean).join(' ') || '–';
                    const fmtH = (s: number) => (s >= 3600 ? `${Math.floor(s / 3600)}h` : `${Math.floor(s / 60)}m`);
                    const fmtDH = (s: number) => `${Math.floor(s / 86400)}d ${Math.floor((s % 86400) / 3600)}h`;
                    const row = (lbl: string, val: string, valCls = 'text-[#f3f4f6]') => (
                      <div className="flex items-baseline justify-between gap-2 border-b border-[#24344d]/60 py-1 text-[11px] last:border-b-0">
                        <span className="text-[#8a94a6]">{lbl}</span>
                        <span className={`font-mono text-right ${valCls}`}>{val}</span>
                      </div>
                    );
                    return (
                      <div className="grid gap-3 md:grid-cols-3">
                        <div>
                          <div className="mb-1 text-[9.5px] font-bold uppercase tracking-wider text-[#38bdf8]">
                            Energy &amp; Independent ∫I·dt
                          </div>
                          {row('Today Ah (in/out)', dk ? `${fmt(dk.ai, 1)} / ${fmt(dk.ao, 1)}` : '–')}
                          {row('Today kWh (in/out)', dk ? `${fmt(dk.wi / 1000, 2)} / ${fmt(dk.wo / 1000, 2)}` : '–')}
                          {row('Peak W', dk ? `${fmt(dk.pk, 0)}W` : '–')}
                          {row('∫I·dt SOC / Rem', act?.soc !== undefined ? `${fmt(act.soc, 1)}% (${fmt(act.rem ?? 0, 0)}/${fmt(act.cap, 0)}Ah)` : '–', 'text-[#f59e0b]')}
                          {row('Act In / Out (Ah)', act ? `${fmt(act.ai, 1)} / ${fmt(act.ao, 1)}` : '–', 'text-[#34d399]')}
                        </div>
                        <div>
                          <div className="mb-1 text-[9.5px] font-bold uppercase tracking-wider text-[#38bdf8]">
                            Projections
                          </div>
                          {row('Per day (avg)', lf ? `${fmt(kDay, 2)} kWh (${fmt(aDay, 1)}Ah)` : '–')}
                          {row('Per week', lf ? `${fmt(kDay * 7, 1)} kWh` : '–')}
                          {row('Per month (30d)', lf ? `${fmt(kDay * 30, 1)} kWh` : '–')}
                          {row('Avg load', lf && lf.d > 60 ? `${fmt(lf.wo / (lf.d / 3600), 0)}W` : '–')}
                          {row('Ind. backup', remoteIndBackup ? `${remoteIndBackup.backupLabel} (${remoteIndBackup.energySource})` : backupHrs ? `${fmt(backupHrs, 1)}h` : '–')}
                        </div>
                        <div>
                          <div className="mb-1 text-[9.5px] font-bold uppercase tracking-wider text-[#38bdf8]">
                            Identity
                          </div>
                          {row('BMS', dev?.nm || remote.deviceName)}
                          {row('HW / SW', dev ? `${dev.hw || '–'} / ${dev.sw || '–'}` : '–')}
                          {row('Cycles', `${cycCount}/${ratedCycles}`)}
                          {row('Uptime', fmtDH(remote.runtimeSec))}
                          {maker !== '–' && row('Cell ID', maker)}
                        </div>
                      </div>
                    );
                  })()}
                </section>
              </>
            );
          })()}
        </div>
      )}

      {/* Live Remote EPEVER Inverter Telemetry */}
      {remoteEpever && (() => {
        const epAge = Math.max(0, Math.floor((nowMs - remoteEpever.updatedAtMs) / 1000));
        const epStale = epAge > 25;
        const epSoc = remoteEpever.batterySocPct >= 0 && remoteEpever.batterySocPct <= 100 ? remoteEpever.batterySocPct : null;
        return (
          <div className="space-y-2.5 pt-2">
            <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3">
              <div className="mb-2 flex items-center justify-between gap-2">
                <span className="text-[11px] font-bold uppercase tracking-wider text-[#f59e0b]">
                  Remote EPEVER Inverter · {remoteEpever.profile}
                </span>
                <span className={`font-mono text-[10.5px] font-semibold ${epStale ? 'text-[#fb923c]' : 'text-[#10b981]'}`}>
                  {epStale ? `PAUSED ${epAge}s` : `LIVE ${epAge}s`}
                </span>
              </div>

              <div className="grid grid-cols-3 items-center gap-2 rounded-lg border border-[#24344d] bg-[#0a0b0e] p-3 text-center">
                <div className="col-start-2 rounded-lg border border-[#f59e0b]/50 bg-[#0f172a] p-2">
                  <div className="text-[9.5px] font-bold uppercase text-[#fbbf24]">PV Solar</div>
                  <div className="font-mono text-xs font-bold text-[#f3f4f6]">{fmtOpt(remoteEpever.pvPower, 0, ' W')}</div>
                  <div className="font-mono text-[9.5px] text-[#8a94a6]">
                    {fmtOpt(remoteEpever.pvVoltage, 1, 'V')} · {fmtOpt(remoteEpever.pvCurrent, 1, 'A')}
                  </div>
                </div>

                <div className="col-start-1 row-start-2 rounded-lg border border-[#38bdf8]/50 bg-[#0f172a] p-2">
                  <div className="text-[9.5px] font-bold uppercase text-[#38bdf8]">Utility / Grid</div>
                  <div className="font-mono text-xs font-bold text-[#f3f4f6]">{fmtOpt(remoteEpever.gridPower, 0, ' W')}</div>
                  <div className="font-mono text-[9.5px] text-[#8a94a6]">{fmtOpt(remoteEpever.gridVoltage, 1, 'V')}</div>
                </div>

                <div className="col-start-2 row-start-2 rounded-xl border border-[#f59e0b] bg-[#191d26] p-2.5">
                  <div className="text-[9.5px] font-bold uppercase text-[#fbbf24]">Inverter</div>
                  <div className="truncate text-[11px] font-bold text-[#f3f4f6]">{remoteEpever.chargingStage}</div>
                  <div className="font-mono text-[9.5px] text-[#8a94a6]">{fmtOpt(remoteEpever.inverterTempC, 0, '°C', -60)}</div>
                </div>

                <div className="col-start-3 row-start-2 rounded-lg border border-[#fb923c]/50 bg-[#0f172a] p-2">
                  <div className="text-[9.5px] font-bold uppercase text-[#fb923c]">AC Load</div>
                  <div className="font-mono text-xs font-bold text-[#f3f4f6]">{fmtOpt(remoteEpever.loadPower, 0, ' W')}</div>
                  <div className="font-mono text-[9.5px] text-[#8a94a6]">
                    {fmtOpt(remoteEpever.loadVoltage, 0, 'V')} · {fmtOpt(remoteEpever.loadCurrent, 1, 'A')}
                  </div>
                </div>

                <div className="col-start-2 row-start-3 rounded-lg border border-[#10b981]/50 bg-[#0f172a] p-2">
                  <div className="text-[9.5px] font-bold uppercase text-[#34d399]">
                    Battery{epSoc !== null ? ` ${epSoc}%` : ''}
                  </div>
                  <div className="font-mono text-xs font-bold text-[#f3f4f6]">{fmtOpt(remoteEpever.batteryVoltage, 2, ' V')}</div>
                  <div className="font-mono text-[9.5px] text-[#8a94a6]">
                    {fmtOpt(remoteEpever.batteryCurrent, 1, 'A', -1000)} · {fmtOpt(remoteEpever.batteryTempC, 0, '°C', -60)}
                  </div>
                </div>
              </div>
            </section>

            <div className="grid gap-2.5 md:grid-cols-2">
              <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3 text-xs">
                <div className="mb-2 flex justify-between">
                  <span className="text-[10.5px] font-bold uppercase tracking-wider text-[#f59e0b]">PV Solar Details</span>
                  <span className={`font-semibold ${epeverStatusClass(remoteEpever.pvStatus)}`}>{remoteEpever.pvStatus}</span>
                </div>
                <div className="space-y-1 font-mono text-[11px]">
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Power / V / A</span><span className="text-[#f3f4f6]">{fmtOpt(remoteEpever.pvPower, 0, 'W')} · {fmtOpt(remoteEpever.pvVoltage, 1, 'V')} · {fmtOpt(remoteEpever.pvCurrent, 2, 'A')}</span></div>
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Today / Total</span><span className="text-[#34d399]">{fmtOpt(remoteEpever.pvTodayKwh, 2, ' kWh')} / {fmtOpt(remoteEpever.pvTotalKwh, 1, ' kWh')}</span></div>
                </div>
              </div>

              <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3 text-xs">
                <div className="mb-2 flex justify-between">
                  <span className="text-[10.5px] font-bold uppercase tracking-wider text-[#f59e0b]">Utility / Grid Details</span>
                  <span className={`font-semibold ${epeverStatusClass(remoteEpever.gridStatus)}`}>{remoteEpever.gridStatus}</span>
                </div>
                <div className="space-y-1 font-mono text-[11px]">
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Power / V / A</span><span className="text-[#38bdf8]">{fmtOpt(remoteEpever.gridPower, 0, 'W')} · {fmtOpt(remoteEpever.gridVoltage, 1, 'V')} · {fmtOpt(remoteEpever.gridCurrent, 2, 'A')}</span></div>
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Total Energy</span><span className="text-[#38bdf8]">{fmtOpt(remoteEpever.gridTotalKwh, 1, ' kWh')}</span></div>
                </div>
              </div>

              <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3 text-xs">
                <div className="mb-2 flex justify-between">
                  <span className="text-[10.5px] font-bold uppercase tracking-wider text-[#f59e0b]">AC Load Details</span>
                  <span className={`font-semibold ${epeverStatusClass(remoteEpever.loadStatus)}`}>{remoteEpever.loadStatus}</span>
                </div>
                <div className="space-y-1 font-mono text-[11px]">
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Power / V / A</span><span className="text-[#fb923c]">{fmtOpt(remoteEpever.loadPower, 0, 'W')} · {fmtOpt(remoteEpever.loadVoltage, 1, 'V')} · {fmtOpt(remoteEpever.loadCurrent, 2, 'A')}</span></div>
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Today / Total</span><span className="text-[#fb923c]">{fmtOpt(remoteEpever.loadTodayKwh, 2, ' kWh')} / {fmtOpt(remoteEpever.loadTotalKwh, 1, ' kWh')}</span></div>
                </div>
              </div>

              <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-3 text-xs">
                <div className="mb-2 flex justify-between">
                  <span className="text-[10.5px] font-bold uppercase tracking-wider text-[#f59e0b]">Battery & Inverter Details</span>
                  <span className="font-semibold text-[#fbbf24]">{remoteEpever.chargingStage}</span>
                </div>
                <div className="space-y-1 font-mono text-[11px]">
                  <div className="flex justify-between"><span className="text-[#8a94a6]">SOC / V / A</span><span className="text-[#34d399]">{epSoc !== null ? `${epSoc}%` : '–'} · {fmtOpt(remoteEpever.batteryVoltage, 2, 'V')} · {fmtOpt(remoteEpever.batteryCurrent, 2, 'A', -1000)}</span></div>
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Power / Min-Max V</span><span className="text-[#f3f4f6]">{fmtOpt(remoteEpever.batteryPower, 1, 'W', -100000)} · {fmtOpt(remoteEpever.todayBatMinV, 2)}/{fmtOpt(remoteEpever.todayBatMaxV, 2, 'V')}</span></div>
                  <div className="flex justify-between"><span className="text-[#8a94a6]">Bat / Inv Temp</span><span className="text-[#f3f4f6]">{fmtOpt(remoteEpever.batteryTempC, 1, '°C', -60)} / {fmtOpt(remoteEpever.inverterTempC, 1, '°C', -60)}</span></div>
                </div>
              </div>
            </div>
          </div>
        );
      })()}
    </div>
  );
}
