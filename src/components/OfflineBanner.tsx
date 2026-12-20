import { WifiOff } from 'lucide-react';
import { useOnlineStatus } from '../hooks/useOnlineStatus';

export function OfflineBanner() {
  const isOnline = useOnlineStatus();
  if (isOnline) return null;

  return (
    <div
      role="status"
      className="fixed bottom-20 left-4 right-4 z-40 mx-auto flex max-w-md items-center justify-center gap-2 rounded-lg border border-[#f59e0b]/40 bg-[#1a150b] px-3.5 py-2 text-xs font-medium text-[#fbbf24] lg:bottom-4 lg:left-auto lg:right-4"
    >
      <WifiOff className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
      <span>Offline mode — Bluetooth and saved logs remain available.</span>
    </div>
  );
}
