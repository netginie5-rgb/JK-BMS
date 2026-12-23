import {
  AlertTriangle,
  Bluetooth,
  CheckCircle2,
  Eye,
  Lock,
  ShieldAlert,
  Sun,
  XCircle,
} from 'lucide-react';
import {
  computeIndependentBackup,
  computeIrDayMedian,
  formatDriftTime,
  getActiveAlarms,
  getLatestCellIR,
  nominalPackVoltage,
  resolveRingAh,
  resolveSohPct,
} from '../bms/protocol';
import { todayKey } from '../bms/storage';
import type {
  ActualEngineState,
  BatteryIdentity,
  BmsDeviceInfo,
  BmsReading,
  BmsSettings,
  CapacityTestRecord,
  CellEvaluation,
  ConnState,
  DayRecord,
  IrDayRecord,
  LifetimeStats,
  ProtectionWarning,
  Severity,
  Usage24h,
} from '../bms/types';
import { PowerChart } from './PowerChart';
import { PWAInstallButton } from './PWAInstallButton';

interface LiveViewProps {
  reading: BmsReading | null;
  settings: BmsSettings;
  identity: BatteryIdentity;
  deviceInfo: BmsDeviceInfo | null;
  days: Record<string, DayRecord>;
  ir: Record<string, IrDayRecord>;
  capTests: CapacityTestRecord[];
  lifetime: LifetimeStats;
  actual: ActualEngineState;
  cellEvaluations: CellEvaluation[];
  cellDriftSec?: Record<number, number>;
  warnings: ProtectionWarning[];
  severity: Severity;
  eta: string;
  usage24h: Usage24h;
  pwrHist: number[];
  sessionAhIn: number;
  sessionAhOut: number;
  dcir: number | null;
  fullCycleDrawn: number | null;
  connState: ConnState;
  connMessage: string;
  bluetoothSupported: boolean;
  keepAwakeOn: boolean;
  onConnect: () => void;
  onToggleAwake: () => void;
  onOpenAod: () => void;
  onAnchorActual: (pct: 0 | 100) => void;
  onRequestResetActual: () => void;
  onGoAlerts: () => void;
  onResetDriftTimers?: () => void;
}

function formatHours(sec: number): string {
  return sec >= 3600 ? `${Math.floor(sec / 3600).toLocaleString()} h` : `${Math.floor(sec / 60)} min`;
}

function formatDaysHours(sec: number): string {
  return `${Math.floor(sec / 86400)} d ${Math.floor((sec % 86400) / 3600)} h`;
}

function sevText(sev: Severity): { label: string; color: string; bg: string } {
  if (sev === 'bd') return { label: 'Alert', color: 'text-[#f87171]', bg: 'border-[#f43f5e]/40 bg-[#f43f5e]/10' };
  if (sev === 'wn') return { label: 'Watch', color: 'text-[#fbbf24]', bg: 'border-[#f59e0b]/40 bg-[#f59e0b]/10' };
  return { label: 'Healthy', color: 'text-[#34d399]', bg: 'border-[#10b981]/30 bg-[#10b981]/10' };
}

function KeyValueRow({
  label,
  value,
  tone,
}: {
  label: string;
  value: string;
  tone?: 'ok' | 'wn' | 'bd';
}) {
  const cls =
    tone === 'bd'
      ? 'text-[#f87171]'
      : tone === 'wn'
        ? 'text-[#fbbf24]'
        : tone === 'ok'
          ? 'text-[#34d399]'
          : 'text-[#f8fafc]';
  return (
    <div className="flex items-baseline justify-between gap-4 border-b border-[#24344d]/70 py-2.5 text-sm last:border-b-0">
      <span className="text-[#94a3b8]">{label}</span>
      <span className={`font-mono text-right tabular-nums ${cls}`}>{value}</span>
    </div>
  );
}

export function LiveView(props: LiveViewProps) {
  const {
    reading: r,
    settings: S,
    identity: ID,
    deviceInfo: info,
    days,
    ir,
    capTests,
    lifetime,
    actual,
    cellEvaluations,
    cellDriftSec = {},
    warnings,
    severity,
    eta,
    usage24h,
    pwrHist,
    sessionAhIn,
    sessionAhOut,
    dcir,
    fullCycleDrawn,
    connState,
    connMessage,
    bluetoothSupported,
    keepAwakeOn,
    onConnect,
    onToggleAwake,
    onOpenAod,
    onAnchorActual,
    onRequestResetActual,
    onGoAlerts,
    onResetDriftTimers,
  } = props;

  // Clean ready / disconnected state (zero mock data)
  if (!r) {
    const packOvp = (S.ovp * S.n).toFixed(2);
    const packUvp = (S.uvp * S.n).toFixed(2);
    const todayRec = days[todayKey()];
    return (
      <div className="space-y-6">
        <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-6 sm:p-8">
          <div className="flex flex-col gap-6 lg:flex-row lg:items-center lg:justify-between">
            <div className="max-w-2xl">
              <div className="flex items-center gap-2 text-xs text-[#94a3b8]">
                <Lock className="h-3.5 w-3.5 text-[#f59e0b]" aria-hidden="true" />
                <span>Read-only Bluetooth telemetry</span>
                <span aria-hidden="true">·</span>
                <span>{S.n}S LiFePO4</span>
                <span aria-hidden="true">·</span>
                <span>{S.cap} Ah</span>
              </div>
              <h1 className="mt-3 text-2xl font-semibold tracking-tight text-[#f8fafc] text-balance sm:text-3xl">
                Connect your JK BMS to inspect live cell health
              </h1>
              <p className="mt-2.5 text-sm leading-relaxed text-[#94a3b8]">
                {connMessage} Only read queries (0x97 device info and 0x96 cell telemetry) are ever sent to your battery management system. No pack parameters or MOS switches are modified.
              </p>
              {!bluetoothSupported && (
                <p className="mt-3 rounded-lg border border-[#f59e0b]/40 bg-[#f59e0b]/10 px-3.5 py-2.5 text-xs text-[#fbbf24]">
                  Web Bluetooth is unavailable in this browser. Open this app in Chrome or Edge on Android, Windows, or macOS to connect directly to a JK BMS.
                </p>
              )}
            </div>

            <div className="flex flex-wrap items-center gap-3 shrink-0">
              <button
                type="button"
                onClick={onConnect}
                disabled={connState === 'connecting'}
                className="inline-flex min-h-[44px] items-center justify-center gap-2 rounded-lg bg-[#f59e0b] px-5 py-2.5 text-sm font-semibold text-[#090d16] transition-colors hover:bg-[#fbbf24] disabled:opacity-60 whitespace-nowrap cursor-pointer"
              >
                <Bluetooth className="h-4 w-4" aria-hidden="true" />
                <span>{connState === 'connecting' ? 'Connecting...' : 'Connect BMS'}</span>
              </button>
              <PWAInstallButton />
            </div>
          </div>

          <div className="mt-6 grid grid-cols-2 gap-4 border-t border-[#24344d] pt-6 sm:grid-cols-4">
            <div>
              <div className="text-xs text-[#94a3b8]">Pack configuration</div>
              <div className="mt-1 font-mono text-lg font-semibold text-[#f8fafc] tabular-nums">
                {S.n}S · {S.cap} Ah
              </div>
            </div>
            <div>
              <div className="text-xs text-[#94a3b8]">OVP / UVP limits</div>
              <div className="mt-1 font-mono text-lg font-semibold text-[#f8fafc] tabular-nums">
                {packOvp} / {packUvp} V
              </div>
            </div>
            <div>
              <div className="text-xs text-[#94a3b8]">Cell drift alert</div>
              <div className="mt-1 font-mono text-lg font-semibold text-[#f8fafc] tabular-nums">
                {(S.drift_warn / 1000).toFixed(3)} / {(S.drift_crit / 1000).toFixed(3)} V
              </div>
            </div>
            <div>
              <div className="text-xs text-[#94a3b8]">Today logged</div>
              <div className="mt-1 font-mono text-lg font-semibold text-[#f8fafc] tabular-nums">
                {todayRec ? `${(todayRec.wo / 1000).toFixed(2)} kWh` : '0.00 kWh'}
              </div>
            </div>
          </div>
        </section>

        <section className="grid gap-6 lg:grid-cols-2">
          <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-6">
            <h2 className="text-sm font-semibold text-[#f8fafc]">Quick connection checklist</h2>
            <ol className="mt-4 space-y-3 text-sm text-[#94a3b8]">
              <li>1. Close the official JK BMS app so it releases the Bluetooth GATT connection.</li>
              <li>2. Enable Bluetooth (and Location on older Android phones) before tapping Connect BMS.</li>
              <li>3. Select your JK BMS unit from the browser picker. Live frames arrive within 1–2 seconds.</li>
              <li>4. Turn on browser notifications under the Alerts tab for instant OVP, UVP, and temperature warnings.</li>
            </ol>
          </div>

          <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-6">
            <h2 className="text-sm font-semibold text-[#f8fafc]">Configured protection limits</h2>
            <div className="mt-2">
              <KeyValueRow label="Cell OVP / OVPR" value={`${S.ovp.toFixed(3)} V / ${S.ovpr.toFixed(3)} V`} />
              <KeyValueRow label="Cell UVP / UVPR" value={`${S.uvp.toFixed(3)} V / ${S.uvpr.toFixed(3)} V`} />
              <KeyValueRow label="Low SOC warning" value={`${S.low_soc}%`} />
              <KeyValueRow label="High temperature alert" value={`${S.high_temp} °C`} />
              <KeyValueRow label="Max charge / discharge current" value={`${S.max_chg_a.toFixed(0)} A / ${S.max_dsg_a.toFixed(0)} A`} />
            </div>
          </div>
        </section>
      </div>
    );
  }

  // Live telemetry mode
  const avg = r.sum / Math.max(1, r.cells.length);
  const ovM = (S.ovp - r.hi) * 1000;
  const uvM = (r.lo - S.uvp) * 1000;
  const { remAh: ringRemAh, capAh: ringCapAh } = resolveRingAh(r, S.cap);
  const irKeys = Object.keys(ir).sort().filter((k) => computeIrDayMedian(ir, k));
  const meanIrOf = (k: string) => {
    const arr = computeIrDayMedian(ir, k);
    return arr ? arr.reduce((a, b) => a + b, 0) / arr.length : 0;
  };
  const irNow = irKeys.length ? meanIrOf(irKeys[irKeys.length - 1]) : dcir;
  const irChg = irKeys.length > 1 ? (meanIrOf(irKeys[irKeys.length - 1]) / meanIrOf(irKeys[0]) - 1) * 100 : null;
  const irSamples = Object.keys(ir)
    .sort()
    .slice(-3)
    .reduce((acc, k) => acc + (ir[k].s?.length || 0), 0);

  const indBackup = computeIndependentBackup({
    lowCellV: r.lo,
    avgCellV: r.cells.length ? r.sum / r.cells.length : r.lo,
    tempC: r.t1,
    packV: r.pv,
    currentA: r.i,
    cellCount: S.n,
    capacityAh: S.cap,
    uvp: S.uvp,
    ovp: S.ovp,
    cellIrMohm: irNow,
    actual,
    lifetime,
  });
  const indStroke =
    indBackup.backupHours !== null && indBackup.backupHours < 1
      ? '#f43f5e'
      : indBackup.backupHours !== null && indBackup.backupHours < 3
        ? '#f59e0b'
        : '#38bdf8';
  const tMax = Math.max(r.t1, r.t2, r.tmos || 0);
  const pwr = r.pv * r.i;
  const stateLabel = r.i > 0.5 ? 'Charging' : r.i < -0.5 ? 'Discharging' : 'Idle';
  const dk = days[todayKey()] || { ai: 0, ao: 0, wi: 0, wo: 0, pk: 0, n: 0, sp: 0, hi: 0, lo: 0, tm: 0, jump: 0, irMax: 0 };

  const badCells = cellEvaluations.filter((c) => c.lvl === 'bd').length;
  const weakCells = cellEvaluations.filter((c) => c.lvl === 'wn').length;
  const mnV = Math.min(...r.cells) - 0.006;
  const mxV = Math.max(...r.cells) + 0.006;
  const spanV = Math.max(0.001, mxV - mnV);
  const signedV = (mv: number) => `${mv >= 0 ? '+' : ''}${(mv / 1000).toFixed(3)} V`;
  const activeAlarms = getActiveAlarms(r.err);

  const sevMeta = sevText(severity);
  const ringStroke = severity === 'bd' ? '#f43f5e' : severity === 'wn' ? '#f59e0b' : '#f59e0b';
  const circumference = 2 * Math.PI * 52;
  const dash = Math.max(0, Math.min(100, r.soc)) / 100 * circumference;
  const indDash = (Math.max(0, Math.min(100, indBackup.socPct)) / 100) * circumference;

  // Consumption calculations
  const hrs = lifetime.conn / 3600;
  const kWhPerHr = hrs > 0.05 ? lifetime.whOut / 1000 / hrs : 0;
  const ahPerHr = hrs > 0.05 ? lifetime.ahOut / hrs : 0;
  const kWh24 = usage24h.pts ? usage24h.whOut24 / 1000 : kWhPerHr * 24;
  const ah24 = usage24h.pts ? usage24h.ahOut24 : ahPerHr * 24;
  const kDay = kWhPerHr * 24;
  const aDay = ahPerHr * 24;
  const kInDay = hrs > 0.05 ? (lifetime.whIn / 1000 / hrs) * 24 : 0;
  const aInDay = hrs > 0.05 ? (lifetime.ahIn / hrs) * 24 : 0;
  const nomPackV = nominalPackVoltage(S.n, S.ovp);
  const storedKwh = (ringRemAh * nomPackV) / 1000;
  const backupHrs = kDay > 0.05 ? storedKwh / (kDay / 24) : null;
  const fmtE = (k: number, a: number) => `${k >= 100 ? k.toFixed(1) : k.toFixed(2)} kWh (${a.toFixed(a >= 100 ? 0 : 1)} Ah)`;

  // Limits calculations
  const chgPct = r.i > 0 ? Math.min(150, (r.i / Math.max(1, S.max_chg_a)) * 100) : 0;
  const dsgPct = r.i < 0 ? Math.min(150, (-r.i / Math.max(1, S.max_dsg_a)) * 100) : 0;
  const limitNotes: string[] = [];
  if (S.bal_delta <= 0.01) limitNotes.push(`Tight ${(S.bal_delta * 1000).toFixed(0)} mV balance delta may cycle balancer near full charge.`);
  if (S.top_bal < 3.4) limitNotes.push(`Top balance starts at ${S.top_bal.toFixed(2)} V (below ${(S.soc100 || 3.4).toFixed(2)} V SOC-100%).`);
  if (S.uvp > 3.0) limitNotes.push(`Conservative ${S.uvp.toFixed(2)} V UVP keeps reserve capacity in cells.`);
  if (r.hi >= S.ovp - 0.02) limitNotes.push('Approaching cell OVP cutoff.');
  if (r.lo <= S.uvp + 0.02) limitNotes.push('Approaching cell UVP cutoff.');

  // Identity & cycles
  const ageDays = ID.date ? Math.max(0, Math.floor((Date.now() - new Date(ID.date).getTime()) / 864e5)) : null;
  const eqCycles = lifetime.ahOut / Math.max(1, S.cap);
  const cycCount = Math.max(r.cyc, Math.floor(eqCycles));
  const ratedCycles = ID.cycles || 6000;
  const sohInfo = resolveSohPct(r, capTests, S.cap, cycCount, ratedCycles);
  const maker = [ID.brand, ID.model].filter(Boolean).join(' ') || 'Not set (edit in Settings)';

  // Power summary
  const mxC = Math.max(0, ...pwrHist);
  const mxD = Math.min(0, ...pwrHist);
  const avgP = pwrHist.length ? pwrHist.reduce((a, b) => a + b, 0) / pwrHist.length : 0;
  const half = Math.max(1, Math.floor(pwrHist.length / 2));
  const prevAvgP = pwrHist.slice(0, half).reduce((a, b) => a + b, 0) / half;
  const pwrTrend = avgP > prevAvgP + 15 ? 'Rising' : avgP < prevAvgP - 15 ? 'Falling' : 'Steady';

  const latestIrArr = getLatestCellIR(ir);

  return (
    <div className="space-y-6">
      {connState !== 'connected' && (
        <div
          role="status"
          className="flex flex-col gap-3 rounded-xl border border-[#f59e0b]/40 bg-[#1a150b] px-4 py-3 sm:flex-row sm:items-center sm:justify-between"
        >
          <div className="text-sm text-[#fbbf24]">
            <span className="font-semibold">
              {connState === 'retrying'
                ? 'Reconnecting to BMS…'
                : 'Showing last saved reading'}
            </span>
            <span className="ml-2 text-xs text-[#f8fafc]/80">
              {r.t ? `Saved ${new Date(r.t).toLocaleString()} · ` : ''}
              Browsers close Bluetooth whenever a page refreshes.
            </span>
          </div>
          <button
            type="button"
            onClick={onConnect}
            disabled={connState === 'connecting'}
            className="inline-flex min-h-[38px] shrink-0 items-center justify-center gap-2 rounded-lg bg-[#f59e0b] px-4 py-1.5 text-xs font-semibold text-[#090d16] hover:bg-[#fbbf24] disabled:opacity-60 whitespace-nowrap cursor-pointer"
          >
            <Bluetooth className="h-3.5 w-3.5" aria-hidden="true" />
            <span>{connState === 'connecting' ? 'Connecting...' : 'Reconnect BMS'}</span>
          </button>
        </div>
      )}

      {/* Hero Telemetry Panel */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="flex flex-col gap-6 md:flex-row md:items-center">
          <div className="flex items-center justify-center gap-4 shrink-0 self-center md:self-auto">
            <div className="flex flex-col items-center">
              <div className="relative flex h-32 w-32 items-center justify-center">
                <svg viewBox="0 0 120 120" className="h-full w-full -rotate-90">
                  <circle cx="60" cy="60" r="52" fill="none" stroke="#1e2736" strokeWidth="9" />
                  <circle
                    cx="60"
                    cy="60"
                    r="52"
                    fill="none"
                    stroke={ringStroke}
                    strokeWidth="9"
                    strokeLinecap="round"
                    strokeDasharray={`${dash} ${circumference}`}
                  />
                </svg>
                <div className="absolute inset-0 flex flex-col items-center justify-center text-center">
                  <span className="font-mono text-3xl font-bold leading-none text-[#f8fafc] tabular-nums">
                    {r.soc}%
                  </span>
                  <span className="mt-1 font-mono text-[11px] text-[#94a3b8] tabular-nums">
                    {ringRemAh.toFixed(0)}/{ringCapAh.toFixed(0)} Ah
                  </span>
                </div>
              </div>
              <span className="mt-1.5 font-mono text-[10px] font-semibold uppercase tracking-wider text-[#94a3b8]">
                BMS SOC
              </span>
            </div>

            <div className="flex flex-col items-center">
              <div className="relative flex h-32 w-32 items-center justify-center">
                <svg viewBox="0 0 120 120" className="h-full w-full -rotate-90">
                  <circle cx="60" cy="60" r="52" fill="none" stroke="#1e2736" strokeWidth="9" />
                  <circle
                    cx="60"
                    cy="60"
                    r="52"
                    fill="none"
                    stroke={indStroke}
                    strokeWidth="9"
                    strokeLinecap="round"
                    strokeDasharray={`${indDash} ${circumference}`}
                  />
                </svg>
                <div className="absolute inset-0 flex flex-col items-center justify-center text-center px-2">
                  <span className="font-mono text-[9px] font-bold uppercase tracking-wider text-[#94a3b8]">
                    BACKUP
                  </span>
                  <span
                    className={`font-mono font-bold leading-tight tabular-nums ${
                      indBackup.backupLabel.length > 5 ? 'text-lg' : 'text-xl'
                    }`}
                    style={{ color: indStroke }}
                  >
                    {indBackup.backupLabel}
                  </span>
                  <span className="font-mono text-[10px] text-[#cbd5e1] tabular-nums">
                    {indBackup.socPct.toFixed(0)}% · {indBackup.energySource}
                  </span>
                  <span className="font-mono text-[9.5px] text-[#94a3b8] tabular-nums">
                    {indBackup.loadW > 1 ? `${indBackup.loadW.toFixed(0)}W ${indBackup.loadSource}` : 'No load'}
                  </span>
                </div>
              </div>
              <span className="mt-1.5 font-mono text-[10px] font-semibold uppercase tracking-wider text-[#38bdf8]">
                Ind. {indBackup.usableAcKwh.toFixed(1)} kWh AC · {Math.round(indBackup.reservePctUsed)}% res
              </span>
            </div>
          </div>

          <div className="flex-1 min-w-0">
            <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs">
              <span className={`inline-flex items-center gap-1.5 font-semibold ${sevMeta.color}`}>
                {severity === 'bd' ? (
                  <XCircle className="h-3.5 w-3.5" aria-hidden="true" />
                ) : severity === 'wn' ? (
                  <AlertTriangle className="h-3.5 w-3.5" aria-hidden="true" />
                ) : (
                  <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                )}
                {sevMeta.label}
              </span>
              <span className="text-[#4f5d6e]" aria-hidden="true">·</span>
              <span className="text-[#cbd5e1]">{stateLabel}</span>
              <span className="text-[#4f5d6e]" aria-hidden="true">·</span>
              <span className="text-[#94a3b8]">{eta}</span>
              <span className="text-[#4f5d6e]" aria-hidden="true">·</span>
              <span className="font-mono text-[#94a3b8] tabular-nums">{storedKwh.toFixed(2)} kWh stored</span>
            </div>

            <div className="mt-2 flex flex-wrap items-baseline gap-x-4 gap-y-1">
              <span className="font-mono text-4xl font-bold tracking-tight text-[#f8fafc] tabular-nums">
                {r.pv.toFixed(2)}
                <span className="ml-1.5 text-sm font-medium text-[#94a3b8]">V</span>
              </span>
              <span className="font-mono text-2xl font-semibold text-[#cbd5e1] tabular-nums">
                {r.i >= 0 ? '+' : ''}
                {r.i.toFixed(1)}
                <span className="ml-1 text-xs font-medium text-[#94a3b8]">A</span>
              </span>
              <span
                className={`font-mono text-2xl font-semibold tabular-nums ${
                  pwr > 5 ? 'text-[#34d399]' : pwr < -5 ? 'text-[#f87171]' : 'text-[#94a3b8]'
                }`}
              >
                {pwr >= 0 ? '+' : ''}
                {pwr.toFixed(0)}
                <span className="ml-1 text-xs font-medium text-[#94a3b8]">W</span>
              </span>
            </div>

            <div className="mt-3 flex flex-wrap items-center gap-x-5 gap-y-1.5 text-xs text-[#94a3b8]">
              <span>
                Charge MOS:{' '}
                <strong className={r.chg ? 'text-[#34d399]' : 'text-[#f87171]'}>
                  {r.chg ? 'ON' : 'OFF'}
                </strong>
              </span>
              <span>
                Discharge MOS:{' '}
                <strong className={r.dis ? 'text-[#34d399]' : 'text-[#f87171]'}>
                  {r.dis ? 'ON' : 'OFF'}
                </strong>
              </span>
              <span>
                Balancer:{' '}
                <strong className={r.balActive ? 'text-[#f59e0b]' : 'text-[#cbd5e1]'}>
                  {r.balActive ? `${Math.abs(r.bal).toFixed(2)} A (C${r.hiI + 1}→C${r.loI + 1})` : 'Idle'}
                </strong>
              </span>
              <span>
                Layout: <strong className="font-mono text-[#cbd5e1]">{r.p}S</strong>
              </span>
            </div>
          </div>

          <div className="flex flex-wrap gap-2 md:flex-col md:shrink-0">
            <button
              type="button"
              onClick={onToggleAwake}
              className={`inline-flex min-h-[42px] items-center justify-center gap-2 rounded-lg border px-3.5 py-2 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
                keepAwakeOn
                  ? 'border-[#f59e0b] bg-[#f59e0b]/15 text-[#fbbf24]'
                  : 'border-[#24344d] bg-[#162033] text-[#cbd5e1] hover:border-[#334155]'
              }`}
            >
              <Sun className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Keep Awake: {keepAwakeOn ? 'On' : 'Off'}</span>
            </button>
            <button
              type="button"
              onClick={onOpenAod}
              className="inline-flex min-h-[42px] items-center justify-center gap-2 rounded-lg border border-[#24344d] bg-[#162033] px-3.5 py-2 text-xs font-medium text-[#cbd5e1] transition-colors hover:border-[#334155] hover:text-white whitespace-nowrap cursor-pointer"
            >
              <Eye className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Always-On View</span>
            </button>
          </div>
        </div>

        {/* Active Warnings Strip */}
        {warnings.length > 0 && (
          <div
            className={`mt-5 flex flex-col gap-3 rounded-lg border px-4 py-3 sm:flex-row sm:items-center sm:justify-between ${sevMeta.bg}`}
          >
            <div className="flex items-start gap-2.5 text-sm">
              <ShieldAlert className={`mt-0.5 h-4 w-4 shrink-0 ${sevMeta.color}`} aria-hidden="true" />
              <div className={sevMeta.color}>
                <span className="font-semibold">
                  {warnings.length} active warning{warnings.length === 1 ? '' : 's'}:{' '}
                </span>
                <span className="text-[#f8fafc]/90">
                  {warnings.slice(0, 3).map((w) => w.title).join(' · ')}
                  {warnings.length > 3 ? ` · +${warnings.length - 3} more` : ''}
                </span>
              </div>
            </div>
            <button
              type="button"
              onClick={onGoAlerts}
              className="min-h-[38px] shrink-0 rounded-md border border-current/30 px-3 py-1.5 text-xs font-medium text-[#f8fafc] hover:bg-white/5 whitespace-nowrap cursor-pointer"
            >
              Inspect alerts
            </button>
          </div>
        )}
      </section>

      {/* Primary Health Metrics Row */}
      <section className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-5">
        <MetricTile
          label="Cell spread"
          value={`${(r.sp / 1000).toFixed(3)} V`}
          sub={`avg ${avg.toFixed(3)} V`}
          tone={r.sp >= S.drift_crit ? 'bd' : r.sp >= S.drift_warn ? 'wn' : 'ok'}
        />
        <MetricTile
          label="Margin to OVP"
          value={`${ovM.toFixed(0)} mV`}
          sub={`cutoff ${S.ovp.toFixed(3)} V`}
          tone={ovM <= 0 ? 'bd' : ovM < 3 ? 'wn' : 'ok'}
        />
        <MetricTile
          label="Margin to UVP"
          value={`${uvM.toFixed(0)} mV`}
          sub={`cutoff ${S.uvp.toFixed(3)} V`}
          tone={uvM <= 0 ? 'bd' : uvM < 40 ? 'wn' : 'ok'}
        />
        <MetricTile
          label="Max temperature"
          value={`${tMax.toFixed(1)} °C`}
          sub={`T1 ${r.t1.toFixed(1)} / T2 ${r.t2.toFixed(1)} / M ${r.tmos.toFixed(1)}`}
          tone={tMax >= S.high_temp ? 'bd' : tMax >= S.high_temp - 10 ? 'wn' : 'ok'}
        />
        <MetricTile
          label="Cells healthy"
          value={`${r.cells.length - weakCells - badCells}/${r.cells.length}`}
          sub={`${weakCells} watch · ${badCells} alert`}
          tone={badCells > 0 ? 'bd' : weakCells > 0 ? 'wn' : 'ok'}
        />
        <MetricTile
          label={`Capacity (SoH · ${sohInfo.source})`}
          value={`${sohInfo.value}%`}
          sub={
            sohInfo.source === 'Measured'
              ? 'From full discharge run'
              : sohInfo.source === 'BMS'
                ? 'Reported by JK BMS'
                : `Est. from ${cycCount}/${ratedCycles} cyc`
          }
          tone={sohInfo.value < 80 ? 'bd' : sohInfo.value < 90 ? 'wn' : 'ok'}
        />
        <MetricTile
          label="Cell IR (DCIR)"
          value={irNow ? `${irNow.toFixed(2)} mΩ` : '–'}
          sub={
            irChg !== null
              ? `${irChg >= 0 ? '+' : ''}${irChg.toFixed(0)}% drift · ${irSamples} steps`
              : `${irSamples}/3 load steps`
          }
          tone={irChg !== null ? (irChg > 50 ? 'bd' : irChg > 20 ? 'wn' : 'ok') : undefined}
        />
        <MetricTile
          label="Ind. Backup"
          value={indBackup.backupLabel}
          sub={`${indBackup.usableAh.toFixed(0)} Ah · ${indBackup.usableKwh.toFixed(2)} kWh (${indBackup.energySource})`}
          tone={
            indBackup.backupHours !== null && indBackup.backupHours < 1
              ? 'bd'
              : indBackup.backupHours !== null && indBackup.backupHours < 3
                ? 'wn'
                : 'ok'
          }
        />
        <MetricTile
          label="Used (24h)"
          value={
            (usage24h.pts ? usage24h.whOut24 : dk.wo) >= 1000
              ? `${((usage24h.pts ? usage24h.whOut24 : dk.wo) / 1000).toFixed(2)} kWh`
              : `${(usage24h.pts ? usage24h.whOut24 : dk.wo).toFixed(0)} Wh`
          }
          sub={
            usage24h.src === 'bms_tcap' && usage24h.spanH
              ? `${usage24h.ahOut24.toFixed(1)} Ah (${usage24h.spanH.toFixed(1)}h)`
              : usage24h.pts
                ? `${usage24h.ahOut24.toFixed(0)} Ah · in ${(usage24h.whIn24 / 1000).toFixed(2)} kWh`
                : 'From today log'
          }
        />
        <MetricTile
          label="Cycle count"
          value={`${cycCount}`}
          sub={`of ${ratedCycles} rated`}
        />
      </section>

      {/* Cell Voltage Map */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-[#f8fafc]">
              Cell map ({r.cells.length}S)
            </h2>
            <p className="text-xs text-[#94a3b8]">
              Drift in V vs average &amp; previous · probe temp T1 (1–{Math.max(1, Math.ceil(r.cells.length / 2))}) / T2 ({Math.min(r.cells.length, Math.ceil(r.cells.length / 2) + 1)}–{r.cells.length}) · ▼ discharging · ▲ receiving
              {latestIrArr ? ' · median IR shown' : ' · IR requires 3 load steps'}
            </p>
          </div>
          {onResetDriftTimers && Object.values(cellDriftSec).some((v) => v >= 1) && (
            <button
              type="button"
              onClick={onResetDriftTimers}
              className="rounded-md border border-[#24344d] bg-[#162033] px-2.5 py-1 text-xs font-medium text-[#cbd5e1] hover:border-[#f59e0b]/60 hover:text-white cursor-pointer"
            >
              Reset drift timers
            </button>
          )}
        </div>

        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4 lg:grid-cols-8">
          {cellEvaluations.map((c) => {
            const pct = Math.max(6, Math.min(100, ((c.v - mnV) / spanV) * 100));
            const halfCells = Math.max(1, Math.ceil(r.cells.length / 2));
            const isProbe1 = c.i < halfCells;
            const cellTemp = isProbe1 ? r.t1 : r.t2;
            const probeTag = isProbe1 ? 'T1' : 'T2';
            const tempCls =
              cellTemp >= S.high_temp
                ? 'text-[#f87171]'
                : cellTemp >= S.high_temp - 8
                  ? 'text-[#fbbf24]'
                  : 'text-[#cbd5e1]';
            const driftSec = cellDriftSec[c.i] || 0;
            const isDriftingNow = Math.abs(c.devMv) >= S.drift_warn;
            const driftTimeCls = isDriftingNow
              ? Math.abs(c.devMv) >= S.drift_crit
                ? 'text-[#f87171] font-semibold'
                : 'text-[#fbbf24] font-semibold'
              : driftSec >= 1
                ? 'text-[#cbd5e1]'
                : 'text-[#94a3b8]';
            const borderCls =
              c.lvl === 'bd'
                ? 'border-[#f43f5e]/60'
                : c.lvl === 'wn'
                  ? 'border-[#f59e0b]/55'
                  : c.balRole
                    ? 'border-[#f59e0b]/70'
                    : 'border-[#24344d]';
            const barCls =
              c.lvl === 'bd'
                ? 'bg-[#f43f5e]'
                : c.lvl === 'wn'
                  ? 'bg-[#f59e0b]'
                  : 'bg-[#f59e0b]';
            const labelCls =
              c.lvl === 'bd'
                ? 'text-[#f87171]'
                : c.lvl === 'wn'
                  ? 'text-[#fbbf24]'
                  : 'text-[#34d399]';

            return (
              <div
                key={c.i}
                className={`rounded-lg border ${borderCls} bg-[#070c16] p-3 font-mono tabular-nums`}
              >
                <div className="flex items-center justify-between text-xs">
                  <span className="font-semibold text-[#f8fafc]">C{c.i + 1}</span>
                  <span className="text-[#94a3b8]">
                    #{c.rank}
                    {c.balRole === 'BAL -' && <span className="ml-1 text-[#38bdf8]">▼</span>}
                    {c.balRole === 'BAL +' && <span className="ml-1 text-[#34d399]">▲</span>}
                  </span>
                </div>
                <div className="mt-1.5 text-lg font-semibold text-[#f8fafc]">
                  {c.v.toFixed(3)}
                </div>
                <div className="mt-1.5 h-1.5 overflow-hidden rounded-full bg-[#1d2633]">
                  <div className={`h-full rounded-full ${barCls}`} style={{ width: `${pct}%` }} />
                </div>
                <div className="mt-2 space-y-0.5 text-[11px] text-[#94a3b8]">
                  <div className="flex justify-between">
                    <span>avg</span>
                    <span className="text-[#cbd5e1]">{signedV(c.devMv)}</span>
                  </div>
                  <div className="flex justify-between">
                    <span>prev</span>
                    <span className="text-[#cbd5e1]">{c.neighborMv === null ? '–' : signedV(c.neighborMv)}</span>
                  </div>
                  <div className="flex justify-between">
                    <span>{probeTag}</span>
                    <span className={tempCls}>{cellTemp.toFixed(1)} °C</span>
                  </div>
                  <div className="flex justify-between">
                    <span>drift</span>
                    <span className={driftTimeCls}>{formatDriftTime(driftSec)}</span>
                  </div>
                  <div className="flex justify-between">
                    <span>mΩ</span>
                    <span className="text-[#cbd5e1]">{c.cellIR ? c.cellIR.toFixed(2) : '–'}</span>
                  </div>
                  <div className="flex justify-between">
                    <span>hi/lo</span>
                    <span className="text-[#cbd5e1]">{c.hiPct}/{c.loPct}%</span>
                  </div>
                </div>
                <div className={`mt-2 border-t border-[#1e2836] pt-1.5 text-[11px] font-medium ${labelCls}`}>
                  {c.label}
                </div>
              </div>
            );
          })}
        </div>
      </section>

      {/* Power Trend Chart */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">Power trend</h2>
          <p className="font-mono text-xs text-[#94a3b8] tabular-nums">
            Trend {pwrTrend} · Peak charge +{Math.round(mxC)} W · Peak discharge {Math.round(mxD)} W · Avg {avgP >= 0 ? '+' : ''}
            {Math.round(avgP)} W
          </p>
        </div>
        <PowerChart history={pwrHist} />
      </section>

      {/* Streamlined Energy, Projections & Device Identity */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2 border-b border-[#24344d] pb-3">
          <h2 className="text-sm font-semibold text-[#f8fafc]">
            Energy, Projections &amp; Identity
          </h2>
          <span className="font-mono text-xs text-[#f59e0b]">{actual.lastCalLabel}</span>
        </div>

        <div className="grid gap-6 lg:grid-cols-3">
          <div>
            <h3 className="mb-1.5 text-[11px] font-bold uppercase tracking-wider text-[#38bdf8]">
              Energy &amp; Independent ∫I·dt
            </h3>
            <KeyValueRow label="Today Ah (in / out)" value={`${dk.ai.toFixed(1)} / ${dk.ao.toFixed(1)} Ah`} />
            <KeyValueRow label="Today kWh (in / out)" value={`${(dk.wi / 1000).toFixed(2)} / ${(dk.wo / 1000).toFixed(2)} kWh`} />
            <KeyValueRow label="Peak power today" value={`${dk.pk.toFixed(0)} W`} />
            <KeyValueRow
              label="∫I·dt SOC / Rem"
              value={`${actual.socPct !== null ? `${actual.socPct.toFixed(1)}%` : '–'} (${actual.remAh !== null ? actual.remAh.toFixed(0) : '–'}/${(actual.capEstAh || S.cap).toFixed(0)} Ah)`}
            />
            <KeyValueRow
              label="Actual in / out"
              value={`${actual.ahIn.toFixed(1)} / ${actual.ahOut.toFixed(1)} Ah`}
              tone="ok"
            />
            <div className="mt-3 flex flex-wrap gap-2">
              <button
                type="button"
                onClick={() => onAnchorActual(100)}
                className="min-h-[34px] rounded-lg border border-[#24344d] bg-[#162033] px-2.5 py-1 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] cursor-pointer"
              >
                Anchor 100%
              </button>
              <button
                type="button"
                onClick={() => onAnchorActual(0)}
                className="min-h-[34px] rounded-lg border border-[#24344d] bg-[#162033] px-2.5 py-1 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] cursor-pointer"
              >
                Anchor 0%
              </button>
              <button
                type="button"
                onClick={onRequestResetActual}
                className="min-h-[34px] rounded-lg border border-[#f43f5e]/40 bg-[#f43f5e]/10 px-2.5 py-1 text-xs font-medium text-[#f87171] hover:bg-[#f43f5e]/20 cursor-pointer"
              >
                Reset
              </button>
            </div>
          </div>

          <div>
            <h3 className="mb-1.5 text-[11px] font-bold uppercase tracking-wider text-[#38bdf8]">
              Projections
            </h3>
            <KeyValueRow label="Per day (avg)" value={fmtE(kDay, aDay)} />
            <KeyValueRow label="Per week" value={`${(kDay * 7).toFixed(1)} kWh`} />
            <KeyValueRow label="Per month (30d)" value={`${(kDay * 30).toFixed(1)} kWh`} />
            <KeyValueRow label="Avg discharge load" value={lifetime.dis > 60 ? `${(lifetime.whOut / (lifetime.dis / 3600)).toFixed(0)} W` : '–'} />
            <KeyValueRow label="Ind. backup" value={`${indBackup.backupLabel} (${indBackup.energySource})`} />
          </div>

          <div>
            <h3 className="mb-1.5 text-[11px] font-bold uppercase tracking-wider text-[#38bdf8]">
              Identity
            </h3>
            <KeyValueRow label="BMS" value={info?.name || '–'} />
            <KeyValueRow label="HW / SW" value={info ? `${info.hw || '–'} / ${info.sw || '–'}` : '–'} />
            <KeyValueRow label="Cycles" value={`${cycCount} / ${ratedCycles}`} />
            <KeyValueRow label="Uptime" value={formatDaysHours(r.run)} />
            {(ID.brand || ID.model) && <KeyValueRow label="Cell ID" value={maker} />}
          </div>
        </div>
      </section>

      {/* Read-Only BMS Limits & Safety Cautions */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-2 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">BMS limits and safety cautions</h2>
          <span className="text-xs text-[#94a3b8]">{S.n}S LFP · {S.cap} Ah · {S.can_proto}</span>
        </div>
        <div className="grid gap-x-8 md:grid-cols-2">
          <div>
            <KeyValueRow
              label="Full pack OVP / RCV / SOC-100%"
              value={`${(S.ovp * S.n).toFixed(2)} / ${(S.rcv * S.n).toFixed(2)} / ${(S.soc100 * S.n).toFixed(2)} V`}
            />
            <KeyValueRow
              label="Cell OVP / RCV / OVPR"
              value={`${S.ovp.toFixed(3)} / ${S.rcv.toFixed(3)} / ${S.ovpr.toFixed(3)} V`}
            />
            <KeyValueRow
              label="Float / re-bulk (RFV)"
              value={`${S.rfv.toFixed(3)} V (${(S.rfv * S.n).toFixed(2)} V) · ${S.rcv_h}h`}
            />
            <KeyValueRow
              label="Cell UVP / UVPR / Power-off"
              value={`${S.uvp.toFixed(3)} / ${S.uvpr.toFixed(3)} / ${S.pwroff.toFixed(2)} V`}
            />
          </div>
          <div>
            <KeyValueRow
              label="Charge current vs limit"
              value={`${r.i > 0 ? r.i.toFixed(1) : '0.0'} / ${S.max_chg_a.toFixed(0)} A (${chgPct.toFixed(0)}%)`}
              tone={chgPct >= 100 ? 'bd' : chgPct >= 80 ? 'wn' : 'ok'}
            />
            <KeyValueRow
              label="Discharge current vs limit"
              value={`${r.i < 0 ? (-r.i).toFixed(1) : '0.0'} / ${S.max_dsg_a.toFixed(0)} A (${dsgPct.toFixed(0)}%)`}
              tone={dsgPct >= 100 ? 'bd' : dsgPct >= 80 ? 'wn' : 'ok'}
            />
            <KeyValueRow
              label="Balancer config"
              value={`Δ ${S.bal_delta.toFixed(3)} V · Top ${S.top_bal.toFixed(2)} V · Max ${S.bal_max_a} A`}
            />
            <KeyValueRow
              label="Temp cutoffs (Chg / Dsg / MOS)"
              value={`${S.chg_otp}°C (${S.chg_utp}..${S.chg_otp}) / ${S.dsg_otp}°C / ${S.cmos_otp}°C`}
            />
            <KeyValueRow
              label="Short circuit protection"
              value={`${S.scp_us} µs delay · ${S.scpr_s} s recovery`}
            />
          </div>
        </div>
        {limitNotes.length > 0 && (
          <p className="mt-4 rounded-lg border border-[#f59e0b]/35 bg-[#f59e0b]/10 px-3.5 py-2.5 text-xs text-[#fbbf24]">
            {limitNotes.join(' ')}
          </p>
        )}
      </section>

      {/* Complete Read-Only BMS Register Dump */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-2 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">All read-only BMS readings</h2>
          <span className="text-xs text-[#94a3b8]">Direct telemetry from 300-byte frame</span>
        </div>
        <div className="grid gap-x-8 md:grid-cols-2">
          <div>
            <KeyValueRow label="Pack voltage / cell sum" value={`${r.pv.toFixed(2)} / ${r.sum.toFixed(2)} V`} />
            <KeyValueRow label="Average cell / spread" value={`${avg.toFixed(3)} V / ${(r.sp / 1000).toFixed(3)} V`} />
            <KeyValueRow label="Highest / lowest cell" value={`C${r.hiI + 1} ${r.hi.toFixed(3)} / C${r.loI + 1} ${r.lo.toFixed(3)} V`} />
            <KeyValueRow label="Current / power" value={`${r.i.toFixed(2)} A / ${pwr.toFixed(0)} W`} />
            <KeyValueRow label="Charge / discharge switch" value={`${r.chg ? 'ON' : 'OFF'} / ${r.dis ? 'ON' : 'OFF'}`} />
            <KeyValueRow label="Balancer current" value={r.balActive ? `${Math.abs(r.bal).toFixed(2)} A` : 'Idle'} />
          </div>
          <div>
            <KeyValueRow label="Temperature T1 / T2 / MOS" value={`${r.t1.toFixed(1)} / ${r.t2.toFixed(1)} / ${r.tmos.toFixed(1)} °C`} />
            <KeyValueRow label="Charge level" value={`${r.soc}% (${r.rem.toFixed(1)} of ${r.nom.toFixed(0)} Ah)`} />
            <KeyValueRow label="Cycles / BMS runtime" value={`${r.cyc} / ${formatDaysHours(r.run)}`} />
            <KeyValueRow
              label="State of health (BMS)"
              value={
                r.soh >= 1 && r.soh <= 100
                  ? `${r.soh}%${sohInfo.source === 'Est' ? ` (using ${sohInfo.value}% est)` : ''}`
                  : `– (using ${sohInfo.value}% ${sohInfo.source.toLowerCase()})`
              }
            />
            <KeyValueRow
              label="Lifetime throughput (BMS)"
              value={
                r.tcap > 0 && r.tcap < 1e7
                  ? r.tcap >= 1000
                    ? `${(r.tcap / 1000).toFixed(1)} kAh`
                    : `${r.tcap.toFixed(0)} Ah`
                  : '–'
              }
            />
            <KeyValueRow
              label="Hardware alarms"
              value={activeAlarms.length ? activeAlarms.join(', ') : 'None'}
              tone={activeAlarms.length ? 'bd' : 'ok'}
            />
          </div>
        </div>
        <div className="mt-3 border-t border-[#24344d]/70 pt-3 text-xs text-[#94a3b8]">
          <span>BMS cell wire resistance (mΩ, from JK BMS): </span>
          <span className="font-mono text-[#cbd5e1] tabular-nums">
            {r.wire.some((x) => x > 0) ? r.wire.map((x, idx) => `C${idx + 1} ${x}`).join(' · ') : 'all 0'}
          </span>
        </div>
      </section>
    </div>
  );
}

function MetricTile({
  label,
  value,
  sub,
  tone,
}: {
  label: string;
  value: string;
  sub: string;
  tone?: 'ok' | 'wn' | 'bd';
}) {
  const valColor =
    tone === 'bd'
      ? 'text-[#f87171]'
      : tone === 'wn'
        ? 'text-[#fbbf24]'
        : tone === 'ok'
          ? 'text-[#34d399]'
          : 'text-[#f8fafc]';
  return (
    <div className="rounded-xl border border-[#24344d] bg-[#0f172a] p-4">
      <div className="text-xs text-[#94a3b8]">{label}</div>
      <div className={`mt-1.5 font-mono text-xl font-semibold tabular-nums ${valColor}`}>{value}</div>
      <div className="mt-1 truncate text-[11px] text-[#94a3b8]">{sub}</div>
    </div>
  );
}
