import {
  AlertTriangle,
  Bell,
  BellOff,
  Check,
  CheckCircle2,
  Send,
  Trash2,
  Volume2,
  VolumeX,
  XCircle,
} from 'lucide-react';
import type { AlertLogEntry, NotifySettings, ProtectionWarning, Severity } from '../bms/types';

interface AlertsViewProps {
  warnings: ProtectionWarning[];
  severity: Severity;
  alertLog: AlertLogEntry[];
  notify: NotifySettings;
  notifPerm: NotificationPermission | 'unsupported';
  hasReading: boolean;
  onEnableBrowserNotifications: () => void;
  onUpdateNotify: (patch: Partial<NotifySettings>) => void;
  onSendTestAlert: () => void;
  onAcknowledge: (id: string) => void;
  onClearHistory: () => void;
}

export function AlertsView({
  warnings,
  severity,
  alertLog,
  notify,
  notifPerm,
  hasReading,
  onEnableBrowserNotifications,
  onUpdateNotify,
  onSendTestAlert,
  onAcknowledge,
  onClearHistory,
}: AlertsViewProps) {
  const permText =
    notifPerm === 'granted'
      ? 'Allowed by browser'
      : notifPerm === 'denied'
        ? 'Blocked in browser settings'
        : notifPerm === 'unsupported'
          ? 'Not supported in this browser'
          : 'Permission not requested yet';

  return (
    <div className="space-y-6">
      {/* Notification Controls */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h2 className="text-sm font-semibold text-[#f8fafc]">
              Battery protection notifications
            </h2>
            <p className="mt-1 text-xs text-[#94a3b8]">
              Device notification status: <span className="text-[#cbd5e1]">{permText}</span>
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            {notifPerm !== 'granted' && notifPerm !== 'unsupported' && (
              <button
                type="button"
                onClick={onEnableBrowserNotifications}
                className="inline-flex min-h-[42px] items-center justify-center gap-2 rounded-lg bg-[#f59e0b] px-4 py-2 text-xs font-semibold text-[#090d16] hover:bg-[#fbbf24] whitespace-nowrap cursor-pointer"
              >
                <Bell className="h-4 w-4" aria-hidden="true" />
                <span>Enable Notifications</span>
              </button>
            )}
            <button
              type="button"
              onClick={onSendTestAlert}
              className="inline-flex min-h-[42px] items-center justify-center gap-2 rounded-lg border border-[#334155] bg-[#162033] px-4 py-2 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] whitespace-nowrap cursor-pointer"
            >
              <Send className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Test Alert</span>
            </button>
          </div>
        </div>

        <div className="mt-5 grid gap-3 border-t border-[#24344d] pt-5 sm:grid-cols-2">
          <button
            type="button"
            onClick={() => onUpdateNotify({ browserNotify: !notify.browserNotify })}
            className="flex min-h-[56px] items-center justify-between gap-3 rounded-lg border border-[#24344d] bg-[#070c16] px-4 py-3 text-left transition-colors hover:border-[#334155] cursor-pointer"
          >
            <div className="flex items-center gap-3">
              {notify.browserNotify ? (
                <Bell className="h-4 w-4 text-[#f59e0b]" aria-hidden="true" />
              ) : (
                <BellOff className="h-4 w-4 text-[#94a3b8]" aria-hidden="true" />
              )}
              <div>
                <div className="text-sm font-medium text-[#f8fafc]">System push alerts</div>
                <div className="text-xs text-[#94a3b8]">Popup notifications for OVP, UVP, temp, and disconnect</div>
              </div>
            </div>
            <span className={`font-mono text-xs font-semibold ${notify.browserNotify ? 'text-[#34d399]' : 'text-[#94a3b8]'}`}>
              {notify.browserNotify ? 'ON' : 'OFF'}
            </span>
          </button>

          <button
            type="button"
            onClick={() => onUpdateNotify({ soundAlert: !notify.soundAlert })}
            className="flex min-h-[56px] items-center justify-between gap-3 rounded-lg border border-[#24344d] bg-[#070c16] px-4 py-3 text-left transition-colors hover:border-[#334155] cursor-pointer"
          >
            <div className="flex items-center gap-3">
              {notify.soundAlert ? (
                <Volume2 className="h-4 w-4 text-[#f59e0b]" aria-hidden="true" />
              ) : (
                <VolumeX className="h-4 w-4 text-[#94a3b8]" aria-hidden="true" />
              )}
              <div>
                <div className="text-sm font-medium text-[#f8fafc]">Audible warning chime</div>
                <div className="text-xs text-[#94a3b8]">Play tone when critical alarms or disconnects occur</div>
              </div>
            </div>
            <span className={`font-mono text-xs font-semibold ${notify.soundAlert ? 'text-[#34d399]' : 'text-[#94a3b8]'}`}>
              {notify.soundAlert ? 'ON' : 'OFF'}
            </span>
          </button>
        </div>
      </section>

      {/* Active Protection Warnings */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">Active protection warnings</h2>
          <span
            className={`text-xs font-semibold ${
              severity === 'bd'
                ? 'text-[#f87171]'
                : severity === 'wn'
                  ? 'text-[#fbbf24]'
                  : 'text-[#34d399]'
            }`}
          >
            {!hasReading ? 'Waiting for data' : warnings.length ? `${warnings.length} active` : 'All safe'}
          </span>
        </div>

        {!hasReading ? (
          <p className="text-sm text-[#94a3b8]">
            Connect your JK BMS to monitor all 16 hardware alarm registers plus custom OVP, UVP, drift, current, temperature, and low SOC checks.
          </p>
        ) : warnings.length === 0 ? (
          <div className="flex items-center gap-3 rounded-lg border border-[#10b981]/30 bg-[#10b981]/10 px-4 py-3 text-sm text-[#34d399]">
            <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden="true" />
            <span>No active battery protection warnings. All monitored thresholds are within safe limits.</span>
          </div>
        ) : (
          <div className="space-y-2.5">
            {warnings.map((w) => {
              const isCrit = w.severity === 'bd';
              return (
                <div
                  key={w.id}
                  className={`flex items-start gap-3 rounded-lg border px-4 py-3 ${
                    isCrit
                      ? 'border-[#f43f5e]/45 bg-[#f43f5e]/10'
                      : 'border-[#f59e0b]/45 bg-[#f59e0b]/10'
                  }`}
                >
                  {isCrit ? (
                    <XCircle className="mt-0.5 h-4 w-4 shrink-0 text-[#f87171]" aria-hidden="true" />
                  ) : (
                    <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-[#fbbf24]" aria-hidden="true" />
                  )}
                  <div className="min-w-0 flex-1">
                    <div className={`text-sm font-semibold ${isCrit ? 'text-[#f87171]' : 'text-[#fbbf24]'}`}>
                      {w.title}
                    </div>
                    <p className="mt-0.5 text-xs text-[#f8fafc]/85">{w.detail}</p>
                  </div>
                  <span className="font-mono text-[11px] text-[#94a3b8] shrink-0">{w.code}</span>
                </div>
              );
            })}
          </div>
        )}
      </section>

      {/* Alert History Log */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-[#f8fafc]">Notification history</h2>
            <p className="text-xs text-[#94a3b8]">{alertLog.length} recorded events</p>
          </div>
          {alertLog.length > 0 && (
            <button
              type="button"
              onClick={onClearHistory}
              className="inline-flex min-h-[38px] items-center gap-1.5 rounded-lg border border-[#24344d] bg-[#162033] px-3 py-1.5 text-xs font-medium text-[#cbd5e1] hover:border-[#f43f5e]/60 hover:text-[#f87171] cursor-pointer"
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Clear</span>
            </button>
          )}
        </div>

        {alertLog.length === 0 ? (
          <p className="text-sm text-[#94a3b8]">
            No alerts recorded yet. Trigger Test Alert above to verify notifications and sound.
          </p>
        ) : (
          <div className="divide-y divide-[#24344d]">
            {alertLog.map((entry) => (
              <div
                key={entry.id}
                className="flex flex-col gap-2 py-3 sm:flex-row sm:items-center sm:justify-between"
              >
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2 text-xs">
                    <span
                      className={`font-semibold ${
                        entry.severity === 'bd'
                          ? 'text-[#f87171]'
                          : entry.severity === 'wn'
                            ? 'text-[#fbbf24]'
                            : 'text-[#34d399]'
                      }`}
                    >
                      {entry.severity === 'bd' ? 'Critical' : entry.severity === 'wn' ? 'Warning' : 'Info'}
                    </span>
                    <span className="text-[#4f5d6e]" aria-hidden="true">·</span>
                    <span className="font-mono text-[#94a3b8] tabular-nums">
                      {new Date(entry.t).toLocaleString()}
                    </span>
                    {entry.acknowledged && (
                      <>
                        <span className="text-[#4f5d6e]" aria-hidden="true">·</span>
                        <span className="text-[#94a3b8]">Acknowledged</span>
                      </>
                    )}
                  </div>
                  <div className="mt-1 text-sm font-medium text-[#f8fafc]">{entry.title}</div>
                  <div className="mt-0.5 text-xs text-[#94a3b8]">{entry.detail}</div>
                </div>
                {!entry.acknowledged && (
                  <button
                    type="button"
                    onClick={() => onAcknowledge(entry.id)}
                    className="inline-flex min-h-[36px] shrink-0 items-center gap-1.5 self-start rounded-lg border border-[#24344d] bg-[#162033] px-3 py-1.5 text-xs font-medium text-[#cbd5e1] hover:border-[#f59e0b] hover:text-white sm:self-center cursor-pointer"
                  >
                    <Check className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>Acknowledge</span>
                  </button>
                )}
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
