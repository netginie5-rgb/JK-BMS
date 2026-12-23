import { useEffect, useRef, useState } from 'react';
import {
  Activity,
  Bell,
  Bluetooth,
  Clock,
  HeartPulse,
  Radio,
  Settings,
  Zap,
} from 'lucide-react';
import type { TabId } from './bms/types';
import { useBmsEngine } from './bms/useBmsEngine';
import { AlertsView } from './components/AlertsView';
import { AodOverlay } from './components/AodOverlay';
import { ConfirmDialog } from './components/ConfirmDialog';
import { EpeverView } from './components/EpeverView';
import { HealthView } from './components/HealthView';
import { HistoryView } from './components/HistoryView';
import { LiveView } from './components/LiveView';
import { OfflineBanner } from './components/OfflineBanner';
import { RemoteMonitorView } from './components/RemoteMonitorView';
import { SettingsView } from './components/SettingsView';
import { todayKey } from './bms/storage';
import {
  buildRemoteExtrasJson,
  buildStreamPayload,
  generateStreamId,
  isValidStreamId,
  normalizeStreamId,
  publishBmsStream,
  REMOTE_STORAGE_KEYS,
} from './lib/remoteSync';

const TABS: Array<{ id: TabId; label: string; icon: typeof Activity }> = [
  { id: 'live', label: 'Live', icon: Activity },
  { id: 'health', label: 'Health', icon: HeartPulse },
  { id: 'alerts', label: 'Alerts', icon: Bell },
  { id: 'history', label: 'History', icon: Clock },
  { id: 'epever', label: 'Inverter', icon: Zap },
  { id: 'remote', label: 'Remote', icon: Radio },
  { id: 'settings', label: 'Settings', icon: Settings },
];

export default function App() {
  const bms = useBmsEngine();
  const initialWatchFromUrl = (() => {
    try {
      const p = normalizeStreamId(new URLSearchParams(window.location.search).get('watch') || '');
      if (isValidStreamId(p)) {
        localStorage.setItem(REMOTE_STORAGE_KEYS.watchStreamId, p);
        return p;
      }
      const saved = normalizeStreamId(localStorage.getItem(REMOTE_STORAGE_KEYS.watchStreamId) || '');
      return isValidStreamId(saved) ? saved : '';
    } catch {
      return '';
    }
  })();

  const [activeTab, setActiveTab] = useState<TabId>(initialWatchFromUrl ? 'remote' : 'live');
  const [aodOpen, setAodOpen] = useState(false);
  const [confirmKind, setConfirmKind] = useState<'days' | 'log' | 'actual' | null>(null);

  const [hostStreamId, setHostStreamId] = useState<string>(() => {
    try {
      const existing = localStorage.getItem(REMOTE_STORAGE_KEYS.hostStreamId) || '';
      if (isValidStreamId(existing)) return existing;
      const fresh = generateStreamId();
      localStorage.setItem(REMOTE_STORAGE_KEYS.hostStreamId, fresh);
      return fresh;
    } catch {
      return generateStreamId();
    }
  });
  const [hostEnabled, setHostEnabled] = useState(false);
  const [hostIntervalSec, setHostIntervalSec] = useState<number>(() => {
    try {
      const n = Number(localStorage.getItem(REMOTE_STORAGE_KEYS.intervalSec) || '2');
      return [2, 5, 10, 15, 30, 60, 120, 300].includes(n) ? n : 2;
    } catch {
      return 2;
    }
  });
  const [hostStatus, setHostStatus] = useState('Idle');
  const [hostLastPushAt, setHostLastPushAt] = useState(0);
  const hostSeqRef = useRef<number>((() => {
    try {
      return Number(localStorage.getItem(REMOTE_STORAGE_KEYS.hostSeq) || '0') || 0;
    } catch {
      return 0;
    }
  })());
  const lastPushRef = useRef<number>(0);
  const lastPushedSigRef = useRef<string>('');

  const changeHostInterval = (sec: number) => {
    const safe = [2, 5, 10, 15, 30, 60, 120, 300].includes(sec) ? sec : 2;
    setHostIntervalSec(safe);
    lastPushRef.current = 0;
    try {
      localStorage.setItem(REMOTE_STORAGE_KEYS.intervalSec, String(safe));
    } catch {
      // Ignore
    }
    const label = safe >= 60 ? `${safe / 60}m` : `${safe}s`;
    bms.showToast(`Remote refresh set to ${label}`, 'ok');
  };

  const toggleHost = (enable: boolean) => {
    setHostEnabled(enable);
    if (enable) {
      let id = hostStreamId;
      if (!isValidStreamId(id)) {
        id = generateStreamId();
        setHostStreamId(id);
        try {
          localStorage.setItem(REMOTE_STORAGE_KEYS.hostStreamId, id);
        } catch {
          // Ignore
        }
      }
      lastPushRef.current = 0;
      lastPushedSigRef.current = '';
      setHostStatus('Publishing to cloud…');
      bms.showToast('Remote hosting enabled', 'ok');
    } else {
      setHostStatus('Stopped');
      bms.showToast('Remote hosting stopped', 'wn');
    }
  };

  useEffect(() => {
    if (!hostEnabled || !bms.lastReading) return;
    const now = Date.now();
    const intervalMs = hostIntervalSec * 1000;
    if (now - lastPushRef.current < intervalMs) return;
    const r = bms.lastReading;
    const sig = `${r.soc}|${r.pv.toFixed(2)}|${r.i.toFixed(1)}|${r.sp.toFixed(0)}|${bms.protection.severity}|${bms.connState}|${r.chg}|${r.dis}|${r.balActive}`;
    if (sig === lastPushedSigRef.current && now - lastPushRef.current < 10000) return;
    lastPushRef.current = now;
    const nextSeq = Math.max(hostSeqRef.current + 1, Math.floor(now / 1000));
    hostSeqRef.current = nextSeq;
    try {
      localStorage.setItem(REMOTE_STORAGE_KEYS.hostSeq, String(nextSeq));
    } catch {
      // Ignore
    }
    const extrasJson = buildRemoteExtrasJson({
      todayDay: bms.days[todayKey()],
      sessionAhIn: bms.sessionAhIn,
      sessionAhOut: bms.sessionAhOut,
      fullCycleDrawn: bms.fullCycleDrawn,
      usage24h: bms.usage24h,
      actual: bms.actual,
      lifetime: bms.lifetime,
      deviceInfo: bms.deviceInfo,
      identity: bms.identity,
      dcir: bms.dcir,
      irEvents: bms.irEvents,
      ir: bms.ir,
      cellDriftSec: bms.cellDriftSec,
    });
    const payload = buildStreamPayload(
      hostStreamId,
      nextSeq,
      bms.deviceName || 'JK BMS',
      r,
      bms.settings,
      bms.protection.warnings,
      bms.protection.severity,
      bms.eta,
      bms.connState,
      extrasJson,
    );
    publishBmsStream(payload)
      .then(() => {
        lastPushedSigRef.current = sig;
        setHostLastPushAt(Date.now());
        setHostStatus(`Live #${nextSeq}`);
      })
      .catch((err) => {
        const msg = err instanceof Error ? err.message : String(err);
        setHostStatus(msg.includes('permission') ? 'Rule/seq retry' : msg.includes('quota') ? 'Quota limit' : 'Sync retry queued');
      });
  }, [
    hostEnabled,
    hostStreamId,
    hostIntervalSec,
    bms.lastReading,
    bms.deviceName,
    bms.settings,
    bms.protection.warnings,
    bms.protection.severity,
    bms.eta,
    bms.connState,
    bms.days,
    bms.sessionAhIn,
    bms.sessionAhOut,
    bms.fullCycleDrawn,
    bms.usage24h,
    bms.actual,
    bms.lifetime,
    bms.deviceInfo,
    bms.identity,
    bms.dcir,
    bms.irEvents,
    bms.ir,
    bms.cellDriftSec,
  ]);

  const openAod = () => {
    setAodOpen(true);
    bms.keepAwake(true);
    try {
      document.documentElement.requestFullscreen?.().catch(() => {});
    } catch {
      // Ignore fullscreen denial
    }
  };

  const closeAod = () => {
    setAodOpen(false);
    if (!bms.keepAwakeOn) {
      bms.keepAwake(false);
    }
    try {
      if (document.fullscreenElement) document.exitFullscreen?.().catch(() => {});
    } catch {
      // Ignore
    }
  };

  const handleConfirm = () => {
    if (confirmKind === 'days') bms.clearDays();
    else if (confirmKind === 'log') bms.clearLog();
    else if (confirmKind === 'actual') bms.resetActual();
    setConfirmKind(null);
  };

  const connLabel =
    bms.connState === 'connected'
      ? bms.deviceName || 'Connected'
      : bms.connState === 'connecting'
        ? 'Connecting...'
        : bms.connState === 'retrying'
          ? 'Reconnecting...'
          : 'Connect BMS';

  const activeWarningCount = bms.protection.warnings.length;

  return (
    <div className="min-h-dvh bg-[#060a12] text-[#f8fafc]">
      {/* Top Bar: Clean 3-zone contract on desktop, compact bar on mobile */}
      <header className="sticky top-0 z-30 border-b border-[#24344d] bg-[#060a12]/95 backdrop-blur-md">
        <div className="mx-auto flex h-14 max-w-7xl items-center justify-between gap-4 px-4 sm:px-6 lg:h-16 lg:gap-8">
          <a
            href="#live"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('live');
            }}
            className="text-base font-bold tracking-tight text-[#f8fafc] whitespace-nowrap shrink-0 sm:text-lg"
          >
            JK BMS Monitor
          </a>

          <nav className="hidden items-center gap-6 lg:flex" aria-label="Primary">
            {TABS.map((tab) => {
              const isActive = activeTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => setActiveTab(tab.id)}
                  className={`relative py-2 text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                    isActive ? 'text-[#f8fafc]' : 'text-[#94a3b8] hover:text-[#f8fafc]'
                  }`}
                >
                  <span>
                    {tab.label}
                    {tab.id === 'alerts' && activeWarningCount > 0 ? ` (${activeWarningCount})` : ''}
                  </span>
                  {isActive && (
                    <span className="absolute inset-x-0 -bottom-[17px] h-0.5 bg-[#f59e0b]" />
                  )}
                </button>
              );
            })}
          </nav>

          <button
            type="button"
            onClick={bms.connectBms}
            disabled={bms.connState === 'connecting'}
            className={`inline-flex min-h-[40px] items-center justify-center gap-2 rounded-lg px-4 py-2 text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer sm:text-sm ${
              bms.connState === 'connected'
                ? 'border border-[#10b981]/50 bg-[#10b981]/15 text-[#34d399]'
                : 'bg-[#f59e0b] text-[#090d16] hover:bg-[#fbbf24]'
            }`}
          >
            <Bluetooth className="h-4 w-4 shrink-0" aria-hidden="true" />
            <span className="max-w-[120px] truncate">{connLabel}</span>
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto max-w-7xl px-4 pb-24 pt-5 sm:px-6 lg:pb-12 lg:pt-8">
        {activeTab === 'live' && (
          <LiveView
            reading={bms.lastReading}
            settings={bms.settings}
            identity={bms.identity}
            deviceInfo={bms.deviceInfo}
            days={bms.days}
            ir={bms.ir}
            capTests={bms.capTests}
            lifetime={bms.lifetime}
            actual={bms.actual}
            cellEvaluations={bms.cellEvaluations}
            cellDriftSec={bms.cellDriftSec}
            warnings={bms.protection.warnings}
            severity={bms.protection.severity}
            eta={bms.eta}
            usage24h={bms.usage24h}
            pwrHist={bms.pwrHist}
            sessionAhIn={bms.sessionAhIn}
            sessionAhOut={bms.sessionAhOut}
            dcir={bms.dcir}
            fullCycleDrawn={bms.fullCycleDrawn}
            connState={bms.connState}
            connMessage={bms.connMessage}
            bluetoothSupported={bms.bluetoothSupported}
            keepAwakeOn={bms.keepAwakeOn}
            onConnect={bms.connectBms}
            onToggleAwake={() => bms.keepAwake(!bms.keepAwakeOn)}
            onOpenAod={openAod}
            onAnchorActual={bms.anchorActual}
            onRequestResetActual={() => setConfirmKind('actual')}
            onGoAlerts={() => setActiveTab('alerts')}
            onResetDriftTimers={bms.resetCellDriftTimers}
          />
        )}

        {activeTab === 'health' && (
          <HealthView
            reading={bms.lastReading}
            settings={bms.settings}
            cellEvaluations={bms.cellEvaluations}
            ir={bms.ir}
            capTests={bms.capTests}
          />
        )}

        {activeTab === 'alerts' && (
          <AlertsView
            warnings={bms.protection.warnings}
            severity={bms.protection.severity}
            alertLog={bms.alertLog}
            notify={bms.notify}
            notifPerm={bms.notifPerm}
            hasReading={Boolean(bms.lastReading)}
            onEnableBrowserNotifications={bms.enableBrowserNotifications}
            onUpdateNotify={bms.updateNotify}
            onSendTestAlert={bms.sendTestAlert}
            onAcknowledge={bms.acknowledgeAlert}
            onClearHistory={bms.clearAlertLog}
          />
        )}

        {activeTab === 'history' && (
          <HistoryView
            days={bms.days}
            log={bms.log}
            onExportCsv={bms.exportCsv}
            onRequestClearDays={() => setConfirmKind('days')}
          />
        )}

        {activeTab === 'epever' && <EpeverView onToast={bms.showToast} />}

        {activeTab === 'remote' && (
          <RemoteMonitorView
            initialWatchId={initialWatchFromUrl}
            hostEnabled={hostEnabled}
            hostStreamId={hostStreamId}
            hostStatus={hostStatus}
            hostLastPushAt={hostLastPushAt}
            hostIntervalSec={hostIntervalSec}
            hasLocalReading={Boolean(bms.lastReading)}
            onToggleHost={toggleHost}
            onChangeHostInterval={changeHostInterval}
            onChangeWatchId={(id) => {
              try {
                localStorage.setItem(REMOTE_STORAGE_KEYS.watchStreamId, id);
              } catch {
                // Ignore
              }
            }}
            onToast={bms.showToast}
          />
        )}

        {activeTab === 'settings' && (
          <SettingsView
            settings={bms.settings}
            notify={bms.notify}
            identity={bms.identity}
            logCount={bms.log.length}
            irEvents={bms.irEvents}
            nextReportLabel={bms.nextReportLabel}
            reportStatus={bms.reportStatus}
            diagLines={bms.diagLines}
            rawHex={bms.rawHex}
            onUpdateSettings={bms.updateSettings}
            onUpdateNotify={bms.updateNotify}
            onUpdateIdentity={bms.updateIdentity}
            onSendTestAlert={bms.sendTestAlert}
            onSendReportNow={bms.sendReportNow}
            onExportJson={bms.exportJsonBackup}
            onImportJson={bms.importJsonBackup}
            onRequestClearLog={() => setConfirmKind('log')}
            onToast={bms.showToast}
          />
        )}
      </main>

      {/* Mobile Bottom Tab Navigation (Thumb zone, >=44px hit targets) */}
      <nav
        aria-label="Mobile navigation"
        className="fixed bottom-0 left-0 right-0 z-30 border-t border-[#24344d] bg-[#060a12]/95 pb-safe backdrop-blur-md lg:hidden"
      >
        <div className="grid grid-cols-7">
          {TABS.map((tab) => {
            const Icon = tab.icon;
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => setActiveTab(tab.id)}
                className={`relative flex min-h-[56px] flex-col items-center justify-center gap-0.5 px-0.5 text-[10px] font-medium tracking-tight transition-colors cursor-pointer ${
                  isActive ? 'text-[#f59e0b]' : 'text-[#94a3b8]'
                }`}
              >
                <Icon className="h-4.5 w-4.5" aria-hidden="true" />
                <span className="truncate max-w-full">
                  {tab.id === 'epever' ? 'Inverter' : tab.label}
                  {tab.id === 'alerts' && activeWarningCount > 0 ? `(${activeWarningCount})` : ''}
                </span>
              </button>
            );
          })}
        </div>
      </nav>

      {/* Toast Feedback */}
      {bms.toast && (
        <div
          role="status"
          className={`fixed right-4 top-18 z-50 rounded-lg border px-4 py-2.5 text-xs font-medium ${
            bms.toast.tone === 'bd'
              ? 'border-[#f43f5e]/50 bg-[#1e1012] text-[#f87171]'
              : bms.toast.tone === 'wn'
                ? 'border-[#f59e0b]/50 bg-[#1c160b] text-[#fbbf24]'
                : 'border-[#10b981]/50 bg-[#0d1c17] text-[#34d399]'
          }`}
        >
          {bms.toast.text}
        </div>
      )}

      <OfflineBanner />

      <AodOverlay
        open={aodOpen}
        reading={bms.lastReading}
        lastRxAt={bms.lastRxAt}
        severity={bms.protection.severity}
        eta={bms.eta}
        onClose={closeAod}
      />

      <ConfirmDialog
        open={confirmKind !== null}
        title={
          confirmKind === 'days'
            ? 'Clear daily energy log?'
            : confirmKind === 'log'
              ? 'Clear saved sample log?'
              : 'Reset independent charge counters?'
        }
        description="This permanently removes these locally stored records from this device."
        confirmLabel="Clear"
        destructive
        onConfirm={handleConfirm}
        onCancel={() => setConfirmKind(null)}
      />
    </div>
  );
}
