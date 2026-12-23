import { useState } from 'react';
import {
  buildEpeverAllSettingsList,
  buildJkAllSettingsList,
  buildSettingsComparisons,
  CAPTURED_EPEVER,
  CAPTURED_JK_BMS,
  type AuditSeverity,
} from '../bms/settingsAudit';

type ViewMode = 'issues' | 'compare' | 'jk' | 'epever';

function toneClass(sev: AuditSeverity): string {
  if (sev === 'critical') return 'border-[#f43f5e]/50 bg-[#f43f5e]/10 text-[#f87171]';
  if (sev === 'warn') return 'border-[#f59e0b]/50 bg-[#f59e0b]/10 text-[#fbbf24]';
  return 'border-[#10b981]/40 bg-[#10b981]/10 text-[#34d399]';
}

export function SettingsComparePanel() {
  const [mode, setMode] = useState<ViewMode>('issues');

  const comparisons = buildSettingsComparisons(CAPTURED_JK_BMS, CAPTURED_EPEVER);
  const jkList = buildJkAllSettingsList(CAPTURED_JK_BMS);
  const epList = buildEpeverAllSettingsList(CAPTURED_EPEVER);

  const critCount = comparisons.filter((c) => c.status === 'critical').length;
  const warnCount = comparisons.filter((c) => c.status === 'warn').length;
  const okCount = comparisons.filter((c) => c.status === 'ok').length;

  const shownComparisons = mode === 'issues' ? comparisons.filter((c) => c.status !== 'ok') : comparisons;

  return (
    <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-4 sm:p-5">
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="text-xs font-bold uppercase tracking-wider text-[#fbbf24]">
            JK BMS vs EPEVER Settings Audit
          </h3>
          <p className="mt-0.5 text-[11px] text-[#94a3b8]">
            Read-only snapshot ({CAPTURED_EPEVER.model} · 16S LFP 300Ah):{' '}
            <span className="font-semibold text-[#f87171]">{critCount} critical</span> ·{' '}
            <span className="font-semibold text-[#fbbf24]">{warnCount} review</span> ·{' '}
            <span className="font-semibold text-[#34d399]">{okCount} matched</span>
          </p>
        </div>

        <div className="flex flex-wrap gap-1.5">
          {(
            [
              ['issues', `Issues (${critCount + warnCount})`],
              ['compare', `Compare (${comparisons.length})`],
              ['jk', `JK BMS (${jkList.length})`],
              ['epever', `EPEVER (${epList.length})`],
            ] as Array<[ViewMode, string]>
          ).map(([id, label]) => (
            <button
              key={id}
              type="button"
              onClick={() => setMode(id)}
              className={`rounded-md border px-2.5 py-1 text-[11px] font-semibold cursor-pointer ${
                mode === id
                  ? 'border-[#fbbf24] bg-[#fbbf24]/15 text-[#fbbf24]'
                  : 'border-[#24344d] bg-[#070c16] text-[#94a3b8] hover:text-[#f8fafc]'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
      </div>

      {(mode === 'issues' || mode === 'compare') && (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#24344d] text-[10px] uppercase tracking-wider text-[#94a3b8]">
                <th className="py-2 pr-2">Parameter</th>
                <th className="py-2 px-2">JK BMS</th>
                <th className="py-2 px-2">EPEVER</th>
                <th className="py-2 px-2">Diff</th>
                <th className="py-2 pl-2">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#24344d]/60 font-mono tabular-nums">
              {shownComparisons.map((c) => (
                <tr key={c.key} className="align-top">
                  <td className="py-2 pr-2 font-sans">
                    <div className="font-semibold text-[#f8fafc]">{c.parameter}</div>
                    <div className="mt-0.5 text-[11px] text-[#94a3b8]">{c.advice}</div>
                  </td>
                  <td className="py-2 px-2 text-[#cbd5e1] whitespace-nowrap">{c.jkValue}</td>
                  <td className="py-2 px-2 text-[#cbd5e1] whitespace-nowrap">{c.epeverValue}</td>
                  <td className="py-2 px-2 text-[#94a3b8] whitespace-nowrap">{c.diff}</td>
                  <td className="py-2 pl-2 whitespace-nowrap">
                    <span className={`inline-block rounded border px-1.5 py-0.5 font-sans text-[10px] font-bold uppercase ${toneClass(c.status)}`}>
                      {c.status}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {mode === 'jk' && (
        <div className="grid gap-1.5 sm:grid-cols-2">
          {jkList.map((item, i) => (
            <div
              key={i}
              className="flex items-baseline justify-between gap-2 rounded-lg border border-[#24344d] bg-[#070c16] px-3 py-1.5 text-xs"
            >
              <div className="min-w-0">
                <span className="mr-1.5 text-[10px] font-semibold uppercase text-[#64748b]">{item.group}</span>
                <span className="text-[#cbd5e1]">{item.label}</span>
              </div>
              <span className="shrink-0 font-mono text-[11px] font-semibold text-[#fbbf24] tabular-nums">{item.value}</span>
            </div>
          ))}
        </div>
      )}

      {mode === 'epever' && (
        <div className="grid gap-1.5 sm:grid-cols-2">
          {epList.map((item, i) => (
            <div
              key={i}
              className="flex items-baseline justify-between gap-2 rounded-lg border border-[#24344d] bg-[#070c16] px-3 py-1.5 text-xs"
            >
              <div className="min-w-0">
                <span className="mr-1.5 text-[10px] font-semibold uppercase text-[#64748b]">{item.group}</span>
                <span className="text-[#cbd5e1]">{item.label}</span>
              </div>
              <span className="shrink-0 font-mono text-[11px] font-semibold text-[#38bdf8] tabular-nums">{item.value}</span>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}
