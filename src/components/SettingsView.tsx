import { useRef, useState } from 'react';
import { Copy, Download, Smartphone, Upload } from 'lucide-react';
import {
  ANDROID_MANIFEST_SNIPPET,
  type BatteryIdentity,
  type BmsSettings,
  CF_WORKER_CODE,
  CHEM_PRESETS,
  type FrameLayout,
  type NotifyMode,
  type NotifySettings,
  type ProxyPreset,
} from '../bms/types';
import { PWAInstallButton } from './PWAInstallButton';

interface SettingsViewProps {
  settings: BmsSettings;
  notify: NotifySettings;
  identity: BatteryIdentity;
  logCount: number;
  irEvents: number;
  nextReportLabel: string;
  reportStatus: string;
  diagLines: string[];
  rawHex: string;
  onUpdateSettings: (patch: Partial<BmsSettings>) => void;
  onUpdateNotify: (patch: Partial<NotifySettings>) => void;
  onUpdateIdentity: (patch: Partial<BatteryIdentity>) => void;
  onSendTestAlert: () => void;
  onSendReportNow: () => void;
  onExportJson: () => void;
  onImportJson: (file: File) => void;
  onRequestClearLog: () => void;
  onToast: (text: string, tone?: 'ok' | 'wn' | 'bd') => void;
}

const inputCls =
  'min-h-[42px] w-full rounded-lg border border-[#24344d] bg-[#070c16] px-3 text-sm text-[#f8fafc] outline-none focus:border-[#f59e0b] tabular-nums';

export function SettingsView({
  settings,
  notify,
  identity,
  logCount,
  irEvents,
  nextReportLabel,
  reportStatus,
  diagLines,
  rawHex,
  onUpdateSettings,
  onUpdateNotify,
  onUpdateIdentity,
  onSendTestAlert,
  onSendReportNow,
  onExportJson,
  onImportJson,
  onRequestClearLog,
  onToast,
}: SettingsViewProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [presetKey, setPresetKey] = useState('custom');

  const copyText = async (content: string, label: string) => {
    try {
      await navigator.clipboard.writeText(content);
      onToast(`${label} copied to clipboard`, 'ok');
    } catch {
      onToast(`Unable to copy ${label}. Select and copy manually.`, 'wn');
    }
  };

  return (
    <div className="space-y-6">
      {/* Install App & Android APK Packaging */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
          <div className="max-w-2xl">
            <div className="flex items-center gap-2 text-xs text-[#f59e0b]">
              <Smartphone className="h-4 w-4" aria-hidden="true" />
              <span>Phone, laptop, and Android APK packaging</span>
            </div>
            <h2 className="mt-2 text-base font-semibold text-[#f8fafc]">
              Install as an app or package as an Android APK
            </h2>
            <p className="mt-1.5 text-sm leading-relaxed text-[#94a3b8]">
              This app is configured as an offline-ready Progressive Web App. Install it directly onto Android, iOS, Windows, or macOS from your browser, or wrap the published HTTPS URL into a signed Android APK using PWABuilder or Capacitor.
            </p>
          </div>
          <PWAInstallButton />
        </div>

        <div className="mt-5 grid gap-5 border-t border-[#24344d] pt-5 lg:grid-cols-2">
          <div className="space-y-2.5 text-sm text-[#cbd5e1]">
            <h3 className="text-xs font-semibold text-[#f8fafc]">Option 1: Quick APK via PWABuilder</h3>
            <ol className="space-y-1.5 text-xs leading-relaxed text-[#94a3b8]">
              <li>1. Publish or host this web app on an HTTPS URL.</li>
              <li>2. Open <span className="font-mono text-[#cbd5e1]">pwabuilder.com</span> and paste your HTTPS URL.</li>
              <li>3. Verify the manifest and service worker checks pass, then choose Package for Stores → Android (Trusted Web Activity) to download your signed <span className="font-mono text-[#cbd5e1]">.apk</span>.</li>
            </ol>
            <h3 className="pt-2 text-xs font-semibold text-[#f8fafc]">Option 2: Standalone APK via Capacitor</h3>
            <ol className="space-y-1.5 text-xs leading-relaxed text-[#94a3b8]">
              <li>1. Build locally: <span className="font-mono text-[#cbd5e1]">npm run build</span></li>
              <li>2. Add Android: <span className="font-mono text-[#cbd5e1]">npm i @capacitor/core @capacitor/cli @capacitor/android && npx cap add android</span></li>
              <li>3. Copy the permissions below into <span className="font-mono text-[#cbd5e1]">android/app/src/main/AndroidManifest.xml</span> and build the APK in Android Studio.</li>
            </ol>
          </div>

          <div>
            <div className="mb-2 flex items-center justify-between">
              <span className="text-xs font-medium text-[#94a3b8]">AndroidManifest.xml permissions</span>
              <button
                type="button"
                onClick={() => copyText(ANDROID_MANIFEST_SNIPPET, 'Android permissions')}
                className="inline-flex min-h-[34px] items-center gap-1.5 rounded-md border border-[#24344d] bg-[#162033] px-2.5 py-1 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] cursor-pointer"
              >
                <Copy className="h-3 w-3" aria-hidden="true" />
                <span>Copy</span>
              </button>
            </div>
            <pre className="max-h-48 overflow-auto whitespace-pre rounded-lg border border-[#24344d] bg-[#070c16] p-3 font-mono text-[11px] leading-relaxed text-[#cbd5e1]">
              {ANDROID_MANIFEST_SNIPPET}
            </pre>
          </div>
        </div>
      </section>

      {/* Battery Identity */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">Battery identity</h2>
          <span className="text-xs text-[#94a3b8]">Stored locally; JK BMS does not broadcast cell brand</span>
        </div>
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-5">
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Cell maker</span>
            <input
              list="cell-brands"
              value={identity.brand}
              onChange={(e) => onUpdateIdentity({ brand: e.target.value })}
              placeholder="EVE"
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Cell model</span>
            <input
              value={identity.model}
              onChange={(e) => onUpdateIdentity({ model: e.target.value })}
              placeholder="LF304"
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Batch / serial</span>
            <input
              value={identity.batch}
              onChange={(e) => onUpdateIdentity({ batch: e.target.value })}
              placeholder="Optional"
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Installed on</span>
            <input
              type="date"
              value={identity.date}
              onChange={(e) => onUpdateIdentity({ date: e.target.value })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Rated cycle life</span>
            <input
              type="number"
              min={500}
              step={100}
              value={identity.cycles}
              onChange={(e) => onUpdateIdentity({ cycles: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
        </div>
        <datalist id="cell-brands">
          <option value="EVE" />
          <option value="CATL" />
          <option value="Lishen" />
          <option value="REPT" />
          <option value="Gotion" />
          <option value="Hithium" />
          <option value="CALB" />
          <option value="BYD" />
          <option value="Sunwoda" />
          <option value="Great Power" />
          <option value="Grade A (unbranded)" />
        </datalist>
      </section>

      {/* Battery & Health Thresholds */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">Battery and warning thresholds</h2>
          <span className="text-xs text-[#94a3b8]">Read-only alert reference; auto-saved</span>
        </div>
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Chemistry preset</span>
            <select
              value={presetKey}
              onChange={(e) => {
                const k = e.target.value;
                setPresetKey(k);
                const p = CHEM_PRESETS[k];
                if (p) onUpdateSettings({ n: p.n, ovp: p.ovp, uvp: p.uvp });
              }}
              className={inputCls}
            >
              <option value="custom">Custom</option>
              {Object.entries(CHEM_PRESETS).map(([k, p]) => (
                <option key={k} value={k}>
                  {p.label}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Cells in series (S)</span>
            <input
              type="number"
              min={1}
              max={32}
              value={settings.n}
              onChange={(e) => onUpdateSettings({ n: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Capacity (Ah)</span>
            <input
              type="number"
              value={settings.cap}
              onChange={(e) => onUpdateSettings({ cap: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Frame layout</span>
            <select
              value={settings.prof}
              onChange={(e) => onUpdateSettings({ prof: e.target.value as FrameLayout })}
              className={inputCls}
            >
              <option value="auto">Auto detect</option>
              <option value="32">32S frame</option>
              <option value="24">24S frame</option>
            </select>
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Cell OVP limit (V)</span>
            <input
              type="number"
              step="0.001"
              value={settings.ovp}
              onChange={(e) => onUpdateSettings({ ovp: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Cell UVP limit (V)</span>
            <input
              type="number"
              step="0.001"
              value={settings.uvp}
              onChange={(e) => onUpdateSettings({ uvp: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Current direction</span>
            <select
              value={settings.flip}
              onChange={(e) => onUpdateSettings({ flip: e.target.value as '0' | '1' })}
              className={inputCls}
            >
              <option value="0">Normal (+Chg / -Dis)</option>
              <option value="1">Flip polarity (+/-)</option>
            </select>
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>IR step threshold (A)</span>
            <input
              type="number"
              min={20}
              max={200}
              value={settings.ir_step}
              onChange={(e) => onUpdateSettings({ ir_step: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Drift watch (mV)</span>
            <input
              type="number"
              min={5}
              max={200}
              value={settings.drift_warn}
              onChange={(e) => onUpdateSettings({ drift_warn: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Drift alert (mV)</span>
            <input
              type="number"
              min={15}
              max={500}
              value={settings.drift_crit}
              onChange={(e) => onUpdateSettings({ drift_crit: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Low SOC alert (%)</span>
            <input
              type="number"
              min={1}
              max={50}
              value={settings.low_soc}
              onChange={(e) => onUpdateSettings({ low_soc: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>High temp alert (°C)</span>
            <input
              type="number"
              min={25}
              max={85}
              value={settings.high_temp}
              onChange={(e) => onUpdateSettings({ high_temp: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
        </div>
      </section>

      {/* Telegram & WhatsApp Remote Alert Routing */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">Remote alerts (Telegram and WhatsApp)</h2>
          <span className="font-mono text-xs text-[#94a3b8] tabular-nums">{nextReportLabel}</span>
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Send via</span>
            <select
              value={notify.m}
              onChange={(e) => onUpdateNotify({ m: e.target.value as NotifyMode })}
              className={inputCls}
            >
              <option value="tg">Telegram Bot (Proxy Router)</option>
              <option value="both">Telegram + WhatsApp Failover</option>
              <option value="wa">WhatsApp Only (CallMeBot)</option>
              <option value="none">Off</option>
            </select>
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Report interval (minutes)</span>
            <input
              type="number"
              min={1}
              value={notify.iv}
              onChange={(e) => onUpdateNotify({ iv: Number(e.target.value) })}
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Background sleep guard</span>
            <select
              value={notify.bg}
              onChange={(e) => onUpdateNotify({ bg: e.target.value as '0' | '1' })}
              className={inputCls}
            >
              <option value="1">Audio loop + Wake Lock</option>
              <option value="0">Wake Lock only</option>
            </select>
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Telegram Bot Token</span>
            <input
              type="password"
              value={notify.tk}
              onChange={(e) => onUpdateNotify({ tk: e.target.value.trim() })}
              placeholder="123456:ABCdef..."
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Telegram Chat ID</span>
            <input
              value={notify.ci}
              onChange={(e) => onUpdateNotify({ ci: e.target.value.trim() })}
              placeholder="-100... or 123456789"
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>Proxy strategy</span>
            <select
              value={notify.proxy_preset}
              onChange={(e) => onUpdateNotify({ proxy_preset: e.target.value as ProxyPreset })}
              className={inputCls}
            >
              <option value="smart_pk">Auto: Custom Worker then direct</option>
              <option value="custom_cf">Custom Cloudflare Worker URL</option>
              <option value="corsproxy">Public relay corsproxy.io</option>
              <option value="allorigins">Public relay allorigins</option>
              <option value="direct">Direct (VPN / unblocked ISP)</option>
            </select>
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8] sm:col-span-2 lg:col-span-1">
            <span>Custom Cloudflare Worker URL</span>
            <input
              value={notify.tg_proxy}
              onChange={(e) => onUpdateNotify({ tg_proxy: e.target.value })}
              placeholder="https://your-worker.workers.dev"
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>WhatsApp phone (+cc...)</span>
            <input
              value={notify.ph}
              onChange={(e) => onUpdateNotify({ ph: e.target.value.trim() })}
              placeholder="+923001234567"
              className={inputCls}
            />
          </label>
          <label className="flex flex-col gap-1.5 text-xs text-[#94a3b8]">
            <span>CallMeBot API key</span>
            <input
              type="password"
              value={notify.key}
              onChange={(e) => onUpdateNotify({ key: e.target.value.trim() })}
              className={inputCls}
            />
          </label>
        </div>

        <div className="mt-4 flex flex-wrap items-center gap-2.5">
          <button
            type="button"
            onClick={onSendTestAlert}
            className="min-h-[42px] rounded-lg bg-[#f59e0b] px-4 py-2 text-xs font-semibold text-[#090d16] hover:bg-[#fbbf24] cursor-pointer"
          >
            Test Telegram & Proxy
          </button>
          <button
            type="button"
            onClick={onSendReportNow}
            className="min-h-[42px] rounded-lg border border-[#334155] bg-[#162033] px-4 py-2 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] cursor-pointer"
          >
            Send status now
          </button>
          <button
            type="button"
            onClick={() => copyText(CF_WORKER_CODE, 'Cloudflare Worker code')}
            className="inline-flex min-h-[42px] items-center gap-1.5 rounded-lg border border-[#24344d] bg-[#162033] px-4 py-2 text-xs font-medium text-[#cbd5e1] hover:border-[#f59e0b] cursor-pointer"
          >
            <Copy className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Copy CF Worker code</span>
          </button>
          <span className="font-mono text-xs text-[#94a3b8]">{reportStatus}</span>
        </div>

        <pre className="mt-4 max-h-40 overflow-auto whitespace-pre-wrap rounded-lg border border-[#24344d] bg-[#070c16] p-3 font-mono text-[11px] leading-relaxed text-[#cbd5e1]">
          {diagLines.join('\n')}
        </pre>
      </section>

      {/* Backup & Raw Hex Frame */}
      <section className="rounded-xl border border-[#24344d] bg-[#0f172a] p-5 sm:p-6">
        <div className="mb-4 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-sm font-semibold text-[#f8fafc]">Backup and raw frame capture</h2>
          <span className="font-mono text-xs text-[#94a3b8] tabular-nums">
            {logCount} pts · {irEvents} IR steps
          </span>
        </div>

        <div className="flex flex-wrap gap-2.5">
          <button
            type="button"
            onClick={onExportJson}
            className="inline-flex min-h-[42px] items-center gap-2 rounded-lg border border-[#334155] bg-[#162033] px-4 py-2 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] cursor-pointer"
          >
            <Download className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Export JSON backup</span>
          </button>
          <button
            type="button"
            onClick={() => fileInputRef.current?.click()}
            className="inline-flex min-h-[42px] items-center gap-2 rounded-lg border border-[#334155] bg-[#162033] px-4 py-2 text-xs font-medium text-[#f8fafc] hover:border-[#f59e0b] cursor-pointer"
          >
            <Upload className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Import JSON backup</span>
          </button>
          <button
            type="button"
            onClick={onRequestClearLog}
            className="min-h-[42px] rounded-lg border border-[#f43f5e]/40 bg-[#f43f5e]/10 px-4 py-2 text-xs font-medium text-[#f87171] hover:bg-[#f43f5e]/20 cursor-pointer"
          >
            Clear sample log
          </button>
          <input
            ref={fileInputRef}
            type="file"
            accept=".json"
            hidden
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) onImportJson(f);
              e.target.value = '';
            }}
          />
        </div>

        <pre className="mt-4 max-h-40 overflow-auto whitespace-pre-wrap break-all rounded-lg border border-[#24344d] bg-[#070c16] p-3 font-mono text-[11px] leading-relaxed text-[#94a3b8]">
          {rawHex}
        </pre>
      </section>
    </div>
  );
}
