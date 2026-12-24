export default function App() {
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
            v3.18.0
          </span>
        </div>

        <p className="text-sm leading-relaxed text-[#CBD5E1]">
          The web dashboard has been removed. This project is now maintained strictly as the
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
            <span className="text-[#94A3B8]">New Feature</span>
            <span className="font-mono text-[#10B981]">10% Usage Tab &amp; Alerts</span>
          </div>
          <div className="flex items-center justify-between px-3.5 py-2.5">
            <span className="text-[#94A3B8]">EPEVER WiFi</span>
            <span className="font-mono text-[#38BDF8]">Updated · Manual Fallback</span>
          </div>
        </div>

        <p className="text-[11px] text-[#94A3B8] text-center">
          Owner: Qaiser Niazi · netginie1@gmail.com
        </p>
      </div>
    </main>
  );
}
