import { useEffect, useState } from 'react';
import type { BmsReading, Severity } from '../bms/types';

interface AodOverlayProps {
  open: boolean;
  reading: BmsReading | null;
  lastRxAt: number;
  severity: Severity;
  eta: string;
  onClose: () => void;
}

const AOD_SHIFT_POINTS: ReadonlyArray<{ x: number; y: number }> = [
  { x: 0, y: 0 },
  { x: -24, y: -42 },
  { x: 26, y: -28 },
  { x: -28, y: 24 },
  { x: 24, y: 40 },
  { x: 0, y: -52 },
  { x: -20, y: -12 },
  { x: 28, y: 8 },
  { x: -16, y: 46 },
  { x: 18, y: -46 },
];

export function AodOverlay({ open, reading, lastRxAt, severity, eta, onClose }: AodOverlayProps) {
  const [clock, setClock] = useState('');
  const [phoneBat, setPhoneBat] = useState<{ label: string; low: boolean } | null>(null);
  const [shiftIdx, setShiftIdx] = useState(0);
  const [staleSeconds, setStaleSeconds] = useState(0);
  const offset = AOD_SHIFT_POINTS[shiftIdx % AOD_SHIFT_POINTS.length];

  useEffect(() => {
    if (!open) return;
    const updateClock = () => {
      setClock(new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }));
      if (lastRxAt > 0) {
        setStaleSeconds(Math.floor((Date.now() - lastRxAt) / 1000));
      } else {
        setStaleSeconds(0);
      }
    };
    updateClock();
    const clockTimer = window.setInterval(updateClock, 1000);
    const shiftTimer = window.setInterval(() => {
      setShiftIdx((prev) => (prev + 1) % AOD_SHIFT_POINTS.length);
    }, 10000);

    const nav = navigator as Navigator & {
      getBattery?: () => Promise<{
        level: number;
        charging: boolean;
        addEventListener: (ev: string, fn: () => void) => void;
      }>;
    };
    if (nav.getBattery) {
      nav
        .getBattery()
        .then((b) => {
          const sync = () =>
            setPhoneBat({
              label: `Phone ${Math.round(b.level * 100)}%${b.charging ? ' charging' : ''}`,
              low: b.level < 0.2 && !b.charging,
            });
          sync();
          b.addEventListener('levelchange', sync);
          b.addEventListener('chargingchange', sync);
        })
        .catch(() => {});
    }

    return () => {
      window.clearInterval(clockTimer);
      window.clearInterval(shiftTimer);
    };
  }, [open, lastRxAt]);

  if (!open) return null;

  const isStale = lastRxAt > 0 && staleSeconds > 15;
  const accent = isStale
    ? '#f43f5e'
    : severity === 'bd'
      ? '#f43f5e'
      : severity === 'wn'
        ? '#f59e0b'
        : '#f59e0b';

  const modeLabel = !reading
    ? 'Waiting for BMS data'
    : isStale
      ? `No data for ${staleSeconds} s`
      : `${reading.i > 0.5 ? 'Charging' : reading.i < -0.5 ? 'Discharging' : 'Idle'}${
          severity === 'ok' ? '' : severity === 'wn' ? ' · Watch' : ' · Alert'
        }`;

  return (
    <div
      onClick={onClose}
      className="fixed inset-0 z-50 flex flex-col items-center justify-center bg-black p-6 text-center select-none cursor-pointer"
      role="button"
      tabIndex={0}
      onKeyDown={(e) => {
        if (e.key === 'Escape' || e.key === 'Enter' || e.key === ' ') onClose();
      }}
      aria-label="Exit Always-On Display"
    >
      <div
        style={{ transform: `translate(${offset.x}px, ${offset.y}px)` }}
        className="transition-transform duration-1000 ease-in-out"
      >
        <div className="mb-5 flex items-center justify-center gap-5 font-mono text-lg text-[#7d8b9c] tabular-nums">
          <span>{clock || '--:--'}</span>
          {phoneBat && (
            <span className={phoneBat.low ? 'text-[#f59e0b]' : ''}>{phoneBat.label}</span>
          )}
        </div>

        <div
          className="font-mono font-bold leading-none tabular-nums"
          style={{ fontSize: 'min(26vw, 20vh)', color: accent }}
        >
          {reading ? `${reading.soc}%` : '--%'}
        </div>

        <div className="mt-3 text-lg font-medium" style={{ color: accent }}>
          {modeLabel}
        </div>

        {reading && (
          <>
            <div className="mt-5 font-mono text-2xl text-[#b6c2d0] tabular-nums">
              {reading.pv.toFixed(2)} V · {reading.i.toFixed(1)} A · {(reading.pv * reading.i).toFixed(0)} W
            </div>
            <div className="mt-3 font-mono text-sm text-[#7d8b9c] tabular-nums">
              High {reading.hi.toFixed(3)} V · Low {reading.lo.toFixed(3)} V · Balancer{' '}
              <span className={reading.balActive ? 'text-[#f59e0b]' : ''}>
                {reading.balActive ? 'ON' : 'OFF'}
              </span>{' '}
              · {Math.max(reading.t1, reading.t2).toFixed(0)} °C · {eta}
            </div>
          </>
        )}

        <p className="mt-8 text-xs text-[#4f5d6e]">Anti-burn-in shift every 10s · Tap anywhere to exit</p>
      </div>
    </div>
  );
}
