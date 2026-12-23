import { Download, Trash2 } from 'lucide-react';
import type { DayRecord } from '../bms/types';

interface HistoryViewProps {
  days: Record<string, DayRecord>;
  log: number[][];
  onExportCsv: () => void;
  onRequestClearDays: () => void;
}

export function HistoryView({
  days,
  log,
  onExportCsv,
  onRequestClearDays,
}: HistoryViewProps) {
  const dayKeys = Object.keys(days).sort().reverse();

  return (
    <div className="space-y-6">
      <section className="rounded-xl border border-[#222d3d] bg-[#111720] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold text-[#e6ecf2]">Daily energy and IR history</h2>
            <p className="text-xs text-[#8b99ab]">{dayKeys.length} day record(s) saved locally</p>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onExportCsv}
              className="inline-flex min-h-[40px] items-center gap-1.5 rounded-lg border border-[#2f3e54] bg-[#161e29] px-3.5 py-2 text-xs font-medium text-[#e6ecf2] hover:border-[#14b8a6] whitespace-nowrap cursor-pointer"
            >
              <Download className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Export CSV</span>
            </button>
            <button
              type="button"
              onClick={onRequestClearDays}
              className="inline-flex min-h-[40px] items-center gap-1.5 rounded-lg border border-[#ef4444]/40 bg-[#ef4444]/10 px-3.5 py-2 text-xs font-medium text-[#f87171] hover:bg-[#ef4444]/20 whitespace-nowrap cursor-pointer"
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Clear days</span>
            </button>
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left font-mono text-xs tabular-nums">
            <thead>
              <tr className="border-b border-[#222d3d] text-[#8b99ab]">
                <th className="py-2.5 pr-3 font-medium">Date</th>
                <th className="py-2.5 px-3 text-right font-medium">Ah in/out</th>
                <th className="py-2.5 px-3 text-right font-medium">kWh in/out</th>
                <th className="py-2.5 px-3 text-right font-medium">Max Δ</th>
                <th className="py-2.5 px-3 text-right font-medium">Peak W</th>
                <th className="py-2.5 px-3 text-right font-medium">Max IR</th>
                <th className="py-2.5 pl-3 text-right font-medium">Max °C</th>
              </tr>
            </thead>
            <tbody>
              {dayKeys.length === 0 ? (
                <tr>
                  <td colSpan={7} className="py-8 text-center font-sans text-sm text-[#8b99ab]">
                    No daily records yet. Connect your JK BMS to start logging energy and cell spread.
                  </td>
                </tr>
              ) : (
                dayKeys.map((k) => {
                  const d = days[k];
                  return (
                    <tr key={k} className="border-b border-[#222d3d]/60 last:border-b-0">
                      <td className="py-2.5 pr-3 text-[#e6ecf2]">{k}</td>
                      <td className="py-2.5 px-3 text-right text-[#c6d0dc]">
                        {d.ai.toFixed(0)} / {d.ao.toFixed(0)}
                      </td>
                      <td className="py-2.5 px-3 text-right text-[#c6d0dc]">
                        {(d.wi / 1000).toFixed(2)} / {(d.wo / 1000).toFixed(2)}
                      </td>
                      <td className="py-2.5 px-3 text-right text-[#c6d0dc]">{d.sp.toFixed(0)} mV</td>
                      <td className="py-2.5 px-3 text-right text-[#c6d0dc]">{d.pk.toFixed(0)}</td>
                      <td className="py-2.5 px-3 text-right text-[#c6d0dc]">
                        {d.irMax ? `${d.irMax.toFixed(2)} mΩ` : '–'}
                      </td>
                      <td className="py-2.5 pl-3 text-right text-[#c6d0dc]">{d.tm.toFixed(0)}</td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </section>

      <section className="rounded-xl border border-[#222d3d] bg-[#111720] p-5 sm:p-6">
        <div className="mb-4 flex items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#e6ecf2]">Recent log samples</h2>
          <span className="font-mono text-xs text-[#8b99ab] tabular-nums">{log.length} samples</span>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left font-mono text-xs tabular-nums">
            <thead>
              <tr className="border-b border-[#222d3d] text-[#8b99ab]">
                <th className="py-2.5 pr-3 font-medium">Date</th>
                <th className="py-2.5 px-3 font-medium">Time</th>
                <th className="py-2.5 px-3 text-right font-medium">Pack V</th>
                <th className="py-2.5 px-3 text-right font-medium">Current</th>
                <th className="py-2.5 px-3 text-right font-medium">SOC</th>
                <th className="py-2.5 px-3 text-right font-medium">Rem Ah</th>
                <th className="py-2.5 pl-3 text-right font-medium">°C</th>
              </tr>
            </thead>
            <tbody>
              {log.length === 0 ? (
                <tr>
                  <td colSpan={7} className="py-8 text-center font-sans text-sm text-[#8b99ab]">
                    No samples captured yet. Live readings are saved automatically every 60 seconds.
                  </td>
                </tr>
              ) : (
                log
                  .slice(-40)
                  .reverse()
                  .map((row, idx) => {
                    const dt = new Date(row[0] * 1000);
                    return (
                      <tr key={`${row[0]}_${idx}`} className="border-b border-[#222d3d]/60 last:border-b-0">
                        <td className="py-2 pr-3 text-[#c6d0dc]">{dt.toISOString().slice(0, 10)}</td>
                        <td className="py-2 px-3 text-[#8b99ab]">{dt.toTimeString().slice(0, 8)}</td>
                        <td className="py-2 px-3 text-right text-[#e6ecf2]">{row[1]}</td>
                        <td className="py-2 px-3 text-right text-[#c6d0dc]">{row[2]} A</td>
                        <td className="py-2 px-3 text-right text-[#14b8a6]">{row[3]}%</td>
                        <td className="py-2 px-3 text-right text-[#c6d0dc]">{row[4]}</td>
                        <td className="py-2 pl-3 text-right text-[#c6d0dc]">{row[5]}</td>
                      </tr>
                    );
                  })
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
