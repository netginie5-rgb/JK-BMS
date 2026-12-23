import { useState } from 'react';
import { computeIrDayMedian } from '../bms/protocol';
import type {
  BmsReading,
  BmsSettings,
  CapacityTestRecord,
  CellEvaluation,
  IrDayRecord,
} from '../bms/types';

interface HealthViewProps {
  reading: BmsReading | null;
  settings: BmsSettings;
  cellEvaluations: CellEvaluation[];
  ir: Record<string, IrDayRecord>;
  capTests: CapacityTestRecord[];
}

export function HealthView({
  reading,
  settings,
  cellEvaluations,
  ir,
  capTests,
}: HealthViewProps) {
  const [calcMode, setCalcMode] = useState<'ir' | 'wire'>('ir');
  const [v1, setV1] = useState('');
  const [v2, setV2] = useState('');
  const [i1, setI1] = useState('');
  const [i2, setI2] = useState('');
  const [vRest, setVRest] = useState('');
  const [vBal, setVBal] = useState('');
  const [iBal, setIBal] = useState('');
  const [calcResult, setCalcResult] = useState<string>(
    'Cell IR: R = (V1 − V2) ÷ (I2 − I1). Example: 3.320 V → 3.305 V at 5 A → 55 A gives 0.0003 Ω = 0.30 mΩ.',
  );

  const irDays = Object.keys(ir)
    .sort()
    .map((k) => {
      const vals = computeIrDayMedian(ir, k);
      if (!vals) return null;
      const mean = vals.reduce((a, b) => a + b, 0) / vals.length;
      return { key: k, vals, mean, steps: ir[k].s.length };
    })
    .filter((x): x is { key: string; vals: number[]; mean: number; steps: number } => Boolean(x));

  const latestIr = irDays.length ? irDays[irDays.length - 1] : null;
  const flaggedCount = cellEvaluations.filter((c) => c.lvl !== 'ok').length;
  const hasWireData = Boolean(reading && reading.wire.some((x) => x > 0));

  const calculateManualIr = () => {
    const a = Number(v1);
    const b = Number(v2);
    const c1 = i1 === '' ? 0 : Number(i1);
    const c2 = Number(i2);
    const diVal = c2 - c1;
    if (!Number.isFinite(a) || !Number.isFinite(b) || !Number.isFinite(c1) || !Number.isFinite(c2) || a <= 0 || b <= 0 || Math.abs(diVal) < 0.001) {
      setCalcResult('Enter valid V1, V2, and discharge currents I1, I2 with I2 ≠ I1 (example: 3.320, 3.305, 5, 55).');
      return;
    }
    const dv = a - b;
    const rOhm = Math.abs(dv / diVal);
    const rMohm = rOhm * 1000;
    const isPack = a > 6;
    const cells = Math.max(1, settings.n);
    setCalcResult(
      `R = (${a.toFixed(3)} − ${b.toFixed(3)}) ÷ (${c2.toFixed(1)} − ${c1.toFixed(1)})\n` +
        `ΔV = ${Math.abs(dv).toFixed(3)} V  |  ΔI = ${Math.abs(diVal).toFixed(1)} A\n` +
        `${isPack ? 'Pack IR' : 'Cell IR'} = ${rOhm.toFixed(5)} Ω = ${rMohm.toFixed(2)} mΩ` +
        (isPack ? `\nEst. per-cell IR (${cells}S) = ${(rMohm / cells).toFixed(2)} mΩ/cell` : ''),
    );
  };

  const calculateWireRes = () => {
    const vr = Number(vRest);
    const vb = Number(vBal);
    const ib = Number(iBal);
    if (!Number.isFinite(vr) || !Number.isFinite(vb) || !Number.isFinite(ib) || vr <= 0 || vb <= 0 || Math.abs(ib) < 0.01) {
      setCalcResult('Enter valid V rest, V balancing, and balance current I bal (example: 3.320, 3.280, 1.0).');
      return;
    }
    const dv = Math.abs(vr - vb);
    const rOhm = dv / Math.abs(ib);
    const rMohm = rOhm * 1000;
    setCalcResult(
      `R = (${vr.toFixed(3)} − ${vb.toFixed(3)}) ÷ ${Math.abs(ib).toFixed(2)}\n` +
        `Shift = ${(dv * 1000).toFixed(1)} mV  |  I balance = ${Math.abs(ib).toFixed(2)} A\n` +
        `Est. wire/lead R = ${rOhm.toFixed(4)} Ω = ${rMohm.toFixed(1)} mΩ\n` +
        `Estimate only (both leads & connectors in path; depends on balancer type).`,
    );
  };

  return (
    <div className="space-y-6">
      {/* Per-Cell Health Diagnosis */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">
            Per-cell health diagnosis ({settings.n} cells)
          </h2>
          <span className="text-xs text-[#94a3b8]">
            {!reading
              ? 'Waiting for live Bluetooth frame'
              : flaggedCount > 0
                ? `${flaggedCount} cell(s) flagged`
                : 'All cells healthy'}
          </span>
        </div>

        {!reading ? (
          <div className="rounded-lg border border-[#24344d] bg-[#070c16] p-6 text-center text-sm text-[#94a3b8]">
            Connect your JK BMS to evaluate cell drift, over/undervoltage margins, and internal resistance per cell.
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
            {cellEvaluations.map((c) => {
              const borderCls =
                c.lvl === 'bd'
                  ? 'border-[#f43f5e]/60 bg-[#f43f5e]/5'
                  : c.lvl === 'wn'
                    ? 'border-[#f59e0b]/55 bg-[#f59e0b]/5'
                    : 'border-[#24344d] bg-[#070c16]';
              const toneCls =
                c.lvl === 'bd'
                  ? 'text-[#f87171]'
                  : c.lvl === 'wn'
                    ? 'text-[#fbbf24]'
                    : 'text-[#34d399]';
              return (
                <div key={c.i} className={`rounded-lg border p-3.5 font-mono tabular-nums ${borderCls}`}>
                  <div className="flex items-center justify-between text-xs font-semibold">
                    <span className="text-[#f8fafc]">
                      Cell #{c.i + 1} {c.balRole ? `(${c.balRole})` : ''}
                    </span>
                    <span className={toneCls}>{c.label}</span>
                  </div>
                  <div className="mt-2 flex items-baseline justify-between text-xs text-[#cbd5e1]">
                    <span>
                      {c.v.toFixed(3)} V ({c.devMv >= 0 ? '+' : ''}
                      {(c.devMv / 1000).toFixed(3)} V)
                    </span>
                    <span>{c.cellIR ? `${c.cellIR.toFixed(2)} mΩ` : 'IR –'}</span>
                  </div>
                  <div className={`mt-1.5 font-sans text-xs ${c.reasons.length ? toneCls : 'text-[#94a3b8]'}`}>
                    {c.reasons.length ? c.reasons.join(', ') : 'Balanced and nominal'}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </section>

      {/* Live Cell IR Bar Chart */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">
            {latestIr ? `Cell IR — load step (${latestIr.key.slice(5)})` : 'Cell IR — load step (mΩ)'}
          </h2>
          <span className="text-xs text-[#94a3b8]">
            {latestIr
              ? `Avg ${latestIr.mean.toFixed(3)} mΩ · ${latestIr.steps} load steps · balancer off`
              : `Auto-captures load steps ≥ ${Math.max(20, settings.ir_step || 20)} A (skips balancing)`}
          </span>
        </div>

        {latestIr ? (
          (() => {
            const med = [...latestIr.vals].filter((v) => v > 0.02).sort((a, b) => a - b)[Math.floor(latestIr.vals.filter((v) => v > 0.02).length / 2)] || 0.1;
            const maxVal = Math.max(1, ...latestIr.vals);
            return (
              <>
                <div className="grid grid-cols-4 gap-2 sm:grid-cols-8 lg:grid-cols-16">
                  {latestIr.vals.map((rawVal, idx) => {
                    const val = Math.max(0, rawVal);
                    const ratio = val > 0.02 ? val / med : 0;
                    const pct = Math.max(8, Math.min(100, (val / maxVal) * 100));
                    const barCls =
                      ratio > 1.5 ? 'bg-[#f43f5e]' : ratio > 1.25 ? 'bg-[#f59e0b]' : 'bg-[#f59e0b]';
                    const txtCls =
                      ratio > 1.5 ? 'text-[#f87171]' : ratio > 1.25 ? 'text-[#fbbf24]' : 'text-[#34d399]';
                    return (
                      <div
                        key={idx}
                        className="flex flex-col items-center gap-1.5 rounded-lg border border-[#24344d] bg-[#070c16] p-2 font-mono tabular-nums"
                      >
                        <span className="text-[11px] font-semibold text-[#f8fafc]">{val > 0.02 ? val.toFixed(2) : '–'}</span>
                        <div className="flex h-24 w-full items-end overflow-hidden rounded bg-[#162033] p-0.5">
                          <div className={`w-full rounded-sm ${barCls}`} style={{ height: `${pct}%` }} />
                        </div>
                        <span className="text-[11px] text-[#94a3b8]">C{idx + 1}</span>
                        <span className={`text-[10px] font-semibold ${txtCls}`}>{ratio > 0 ? `${ratio.toFixed(1)}x` : '–'}</span>
                      </div>
                    );
                  })}
                </div>
                <p className="mt-3 text-xs text-[#94a3b8]">
                  Formula: <span className="font-mono text-[#cbd5e1]">R = (V1 − V2) ÷ (I2 − I1)</span>. Frames with active balancing are skipped so sense-lead drop does not skew cell IR.
                </p>
              </>
            );
          })()
        ) : (
          <p className="rounded-lg border border-[#24344d] bg-[#070c16] p-5 text-sm text-[#94a3b8]">
            Switch a load of at least {Math.max(20, settings.ir_step || 20)} A on or off while balancing is idle. Uses <span className="font-mono text-[#cbd5e1]">R = (V1 − V2) ÷ (I2 − I1)</span> in mΩ.
          </p>
        )}
      </section>

      {/* JK BMS Reported Cell Wire Resistance */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-3 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">JK BMS cell wire resistance</h2>
          <span className="text-xs text-[#94a3b8]">
            {hasWireData ? 'mΩ · reported by BMS (1 mΩ/LSB)' : 'Not reported (all 0 mΩ)'}
          </span>
        </div>
        {hasWireData && reading ? (
          <>
            <p className="mb-3 text-xs text-[#94a3b8]">
              Includes the balance sense lead and connector resistance measured by the JK BMS itself — separate from cell internal resistance above.
            </p>
            <div className="grid grid-cols-4 gap-2 sm:grid-cols-8">
              {reading.wire.map((w, idx) => (
                <div
                  key={idx}
                  className="rounded-lg border border-[#24344d] bg-[#070c16] px-2.5 py-2 font-mono tabular-nums"
                >
                  <div className="text-[10px] text-[#94a3b8]">C{idx + 1}</div>
                  <div className="text-xs font-semibold text-[#f8fafc]">{w} mΩ</div>
                </div>
              ))}
            </div>
          </>
        ) : (
          <p className="text-sm text-[#94a3b8]">
            Connect to a JK BMS that reports cell wire resistance registers (typically tens of mΩ per lead).
          </p>
        )}
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        {/* Capacity Tests */}
        <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
          <div className="mb-4 flex items-baseline justify-between gap-2">
            <h2 className="text-sm font-semibold text-[#f8fafc]">Capacity tests</h2>
            <span className="text-xs text-[#94a3b8]">{capTests.length} logged</span>
          </div>
          {capTests.length > 0 ? (
            <div className="overflow-x-auto">
              <table className="w-full text-left font-mono text-xs tabular-nums">
                <thead>
                  <tr className="border-b border-[#24344d] text-[#94a3b8]">
                    <th className="py-2 pr-3 font-medium">Date</th>
                    <th className="py-2 px-3 text-right font-medium">Ah</th>
                    <th className="py-2 px-3 text-right font-medium">SoH</th>
                    <th className="py-2 px-3 text-right font-medium">Avg A</th>
                    <th className="py-2 pl-3 text-right font-medium">°C</th>
                  </tr>
                </thead>
                <tbody>
                  {capTests
                    .slice(-10)
                    .reverse()
                    .map((t, i) => (
                      <tr key={i} className="border-b border-[#24344d]/60 last:border-b-0">
                        <td className="py-2 pr-3 text-[#cbd5e1]">{new Date(t.t).toISOString().slice(5, 10)}</td>
                        <td className="py-2 px-3 text-right text-[#f8fafc]">{t.ah.toFixed(1)}</td>
                        <td className="py-2 px-3 text-right text-[#f59e0b]">
                          {((t.ah / Math.max(1, settings.cap)) * 100).toFixed(0)}%
                        </td>
                        <td className="py-2 px-3 text-right text-[#cbd5e1]">{(-t.I).toFixed(1)}</td>
                        <td className="py-2 pl-3 text-right text-[#cbd5e1]">{t.T.toFixed(0)}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
            </div>
          ) : (
            <p className="text-sm text-[#94a3b8]">
              Automatically records a capacity test after a full charge discharged down to {(settings.uvp + 0.03).toFixed(2)} V per cell.
            </p>
          )}
        </section>

        {/* IR & Wire Resistance Calculator */}
        <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
          <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-sm font-semibold text-[#f8fafc]">IR &amp; wire resistance calculator</h2>
            <div className="flex gap-1.5">
              <button
                type="button"
                onClick={() => {
                  setCalcMode('ir');
                  setCalcResult('Cell IR: R = (V1 − V2) ÷ (I2 − I1). Example: 3.320 V → 3.305 V at 5 A → 55 A gives 0.0003 Ω = 0.30 mΩ.');
                }}
                className={`rounded-md border px-2.5 py-1 text-xs font-medium cursor-pointer ${
                  calcMode === 'ir'
                    ? 'border-[#f59e0b] bg-[#f59e0b]/15 text-[#fbbf24]'
                    : 'border-[#24344d] bg-[#070c16] text-[#94a3b8]'
                }`}
              >
                Cell IR (load step)
              </button>
              <button
                type="button"
                onClick={() => {
                  setCalcMode('wire');
                  setCalcResult('Wire R = (V rest − V bal) ÷ I bal. Example: 40 mV shift at 1 A = 0.040 Ω = 40 mΩ (estimate only).');
                }}
                className={`rounded-md border px-2.5 py-1 text-xs font-medium cursor-pointer ${
                  calcMode === 'wire'
                    ? 'border-[#f59e0b] bg-[#f59e0b]/15 text-[#fbbf24]'
                    : 'border-[#24344d] bg-[#070c16] text-[#94a3b8]'
                }`}
              >
                Wire R (balance)
              </button>
            </div>
          </div>

          {calcMode === 'ir' ? (
            <div className="grid grid-cols-2 gap-3">
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>V1 before (V)</span>
                <input
                  type="number"
                  step="0.001"
                  value={v1}
                  onChange={(e) => setV1(e.target.value)}
                  placeholder="3.320"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>V2 after (V)</span>
                <input
                  type="number"
                  step="0.001"
                  value={v2}
                  onChange={(e) => setV2(e.target.value)}
                  placeholder="3.305"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>I1 before (A)</span>
                <input
                  type="number"
                  step="0.1"
                  value={i1}
                  onChange={(e) => setI1(e.target.value)}
                  placeholder="5"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>I2 after (A)</span>
                <input
                  type="number"
                  step="0.1"
                  value={i2}
                  onChange={(e) => setI2(e.target.value)}
                  placeholder="55"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
            </div>
          ) : (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>V rest (V)</span>
                <input
                  type="number"
                  step="0.001"
                  value={vRest}
                  onChange={(e) => setVRest(e.target.value)}
                  placeholder="3.320"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>V balancing (V)</span>
                <input
                  type="number"
                  step="0.001"
                  value={vBal}
                  onChange={(e) => setVBal(e.target.value)}
                  placeholder="3.280"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
              <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
                <span>I balance (A)</span>
                <input
                  type="number"
                  step="0.05"
                  value={iBal}
                  onChange={(e) => setIBal(e.target.value)}
                  placeholder="1.0"
                  className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#070c16] px-3 font-mono text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b]"
                />
              </label>
            </div>
          )}
          <button
            type="button"
            onClick={calcMode === 'ir' ? calculateManualIr : calculateWireRes}
            className="mt-4 min-h-[42px] w-full rounded-lg bg-[#162033] border border-[#334155] px-4 py-2 text-sm font-medium text-[#f8fafc] transition-colors hover:border-[#f59e0b] cursor-pointer"
          >
            {calcMode === 'ir' ? 'Calculate Cell IR' : 'Estimate Wire Resistance'}
          </button>
          <pre className="mt-4 whitespace-pre-wrap rounded-lg border border-[#24344d] bg-[#070c16] p-3.5 font-mono text-xs leading-relaxed text-[#cbd5e1]">
            {calcResult}
          </pre>
        </section>
      </div>
    </div>
  );
}
