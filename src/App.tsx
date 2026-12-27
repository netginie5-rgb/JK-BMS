import { useState } from 'react';

const STREAM_REGEX = /^[a-zA-Z0-9_-]{16,64}$/;

function getWatchCode(): string | null {
  try {
    const raw = new URLSearchParams(window.location.search).get('watch')?.trim() ?? '';
    return STREAM_REGEX.test(raw) ? raw : null;
  } catch {
    return null;
  }
}

export default function App() {
  const watchCode = getWatchCode();
  const [copied, setCopied] = useState(false);

  const handleCopy = () => {
    if (!watchCode) return;
    navigator.clipboard?.writeText(watchCode).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    }).catch(() => {});
  };

  return (
    <main className="min-h-screen bg-[#060A12] text-[#F8FAFC] flex items-center justify-center p-6">
      <div className="w-full max-w-md rounded-2xl bg-[#0F172A] border border-[#24344D] p-7 space-y-5">
        <div className="flex items-center justify-between">
          <div>
            <p className="text-[11px] font-bold tracking-[0.2em] uppercase text-[#F59E0B]">
              Android Native · Kotlin
            </p>
            <h1 className="text-2xl font-bold tracking-tight mt-1 text-[#F8FAFC]">
              JK BMS Monitor
            </h1>
          </div>
          <span className="font-mono text-xs font-semibold text-[#38BDF8] bg-[#162033] border border-[#24344D] px-2.5 py-1 rounded-md">
            v3.28.0
          </span>
        </div>

        {watchCode && (
          <div className="rounded-xl bg-[#162033] border border-[#38BDF8]/50 p-4 space-y-3">
            <p className="text-xs font-semibold text-[#38BDF8]">
              Remote BMS Invite Ready
            </p>
            <a
              href={`jkbms://watch?code=${encodeURIComponent(watchCode)}`}
              className="block w-full text-center rounded-lg bg-[#F59E0B] text-[#090D16] font-bold text-sm py-2.5"
            >
              Open in JK BMS Android App
            </a>
            <button
              type="button"
              onClick={handleCopy}
              className="w-full rounded-lg border border-[#24344D] bg-[#0F172A] text-[#CBD5E1] font-mono text-xs py-2"
            >
              {copied ? 'Pairing Code Copied' : `Copy Code: ${watchCode}`}
            </button>
          </div>
        )}

        <p className="text-sm leading-relaxed text-[#CBD5E1]">
          The web dashboard has been removed. This project is maintained strictly as the
          native <strong className="text-[#F8FAFC]">Android (Kotlin &amp; Jetpack Compose)</strong>{' '}
          application for read-only JK BMS and EPEVER inverter monitoring.
        </p>

        <div className="rounded-xl bg-[#162033] border border-[#24344D] divide-y divide-[#24344D]/70 text-xs">
          <div className="flex items-center justify-between px-3.5 py-2.5">
            <span className="text-[#94A3B8]">Source Directory</span>
            <span className="font-mono text-[#F8FAFC]">android-app/</span>
          </div>
          <div className="flex items-center justify-between px-3.5 py-2.5">
            <span className="text-[#94A3B8]">Language &amp; UI</span>
            <span className="font-mono text-[#F59E0B]">Kotlin · Compose</span>
          </div>
          <div className="flex items-center justify-between px-3.5 py-2.5">
            <span className="text-[#94A3B8]">Remote Pairing</span>
            <span className="font-mono text-[#10B981]">QR · 6-Digit PIN · Deep Link</span>
          </div>
          <div className="flex items-center justify-between px-3.5 py-2.5">
            <span className="text-[#94A3B8]">Usage Tracking</span>
            <span className="font-mono text-[#38BDF8]">60m Load Records · Cells</span>
          </div>
        </div>

        <p className="text-[11px] text-[#94A3B8] text-center">
          Owner: Qaiser Niazi · netginie1@gmail.com
        </p>
      </div>
    </main>
  );
}
