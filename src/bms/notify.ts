import type { BmsReading, CellEvaluation, NotifySettings, Usage24h } from './types';

let lastWorkingRoute: string | null = null;

export function resetLastWorkingRoute(): void {
  lastWorkingRoute = null;
}

export function getBrowserNotificationPermission(): NotificationPermission | 'unsupported' {
  if (typeof window === 'undefined' || !('Notification' in window)) return 'unsupported';
  return Notification.permission;
}

export async function requestBrowserNotificationPermission(): Promise<NotificationPermission | 'unsupported'> {
  if (typeof window === 'undefined' || !('Notification' in window)) return 'unsupported';
  try {
    return await Notification.requestPermission();
  } catch {
    return Notification.permission;
  }
}

export function fireBrowserNotification(title: string, body: string, tag?: string): void {
  if (typeof window === 'undefined' || !('Notification' in window)) return;
  if (Notification.permission !== 'granted') return;
  try {
    new Notification(title, {
      body,
      tag: tag || 'jk-bms-alert',
      icon: '/pwa-192x192.png',
      badge: '/pwa-192x192.png',
    });
  } catch {
    // Fallback to service worker notification when available (required on some Android Chrome builds)
    if ('serviceWorker' in navigator) {
      navigator.serviceWorker.ready
        .then((reg) =>
          reg.showNotification(title, {
            body,
            tag: tag || 'jk-bms-alert',
            icon: '/pwa-192x192.png',
            badge: '/pwa-192x192.png',
          }),
        )
        .catch(() => {});
    }
  }
}

export function playAlertChime(critical: boolean): void {
  try {
    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return;
    const ctx = new AudioCtx();
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = critical ? 'sawtooth' : 'sine';
    osc.frequency.setValueAtTime(critical ? 880 : 620, ctx.currentTime);
    if (critical) {
      osc.frequency.setValueAtTime(660, ctx.currentTime + 0.14);
      osc.frequency.setValueAtTime(880, ctx.currentTime + 0.28);
    }
    gain.gain.setValueAtTime(0.001, ctx.currentTime);
    gain.gain.exponentialRampToValueAtTime(0.08, ctx.currentTime + 0.02);
    gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + (critical ? 0.45 : 0.22));
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start();
    osc.stop(ctx.currentTime + (critical ? 0.48 : 0.25));
  } catch {
    // Audio playback may be blocked prior to user gesture
  }
}

async function fetchWithTimeout(url: string, opts: RequestInit = {}, ms = 6500): Promise<Response> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), ms);
  try {
    return await fetch(url, { ...opts, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

interface ProxyRoute {
  id: string;
  label: string;
  run: () => Promise<string>;
}

function buildProxyRoutes(notify: NotifySettings, text: string): ProxyRoute[] {
  const tk = notify.tk.trim();
  const ci = notify.ci.trim();
  const q = encodeURIComponent;
  const tgGetUrl = `https://api.telegram.org/bot${tk}/sendMessage?chat_id=${q(ci)}&text=${q(text)}`;
  const customBase = notify.tg_proxy.trim().replace(/\/+$/, '');
  const preset = notify.proxy_preset || 'smart_pk';
  const routes: ProxyRoute[] = [];

  if (customBase && (preset === 'smart_pk' || preset === 'custom_cf')) {
    routes.push({
      id: 'cf_post',
      label: 'Custom CF Worker (POST)',
      run: async () => {
        const res = await fetchWithTimeout(`${customBase}/bot${tk}/sendMessage`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ chat_id: ci, text }),
        });
        const data = (await res.json().catch(() => ({}))) as {
          ok?: boolean;
          description?: string;
          result?: { message_id?: number };
        };
        if (!res.ok || data.ok === false) {
          throw new Error(`HTTP ${res.status}: ${data.description || 'Worker error'}`);
        }
        return `msg_id ${data.result?.message_id || 'OK'}`;
      },
    });
  }

  if (preset === 'corsproxy') {
    routes.push({
      id: 'corsproxy_get',
      label: 'Edge Relay (corsproxy.io)',
      run: async () => {
        const res = await fetchWithTimeout(`https://corsproxy.io/?url=${q(tgGetUrl)}`, { method: 'GET' });
        const data = (await res.json().catch(() => ({}))) as {
          ok?: boolean;
          description?: string;
          result?: { message_id?: number };
        };
        if (!res.ok || data.ok === false) {
          throw new Error(`HTTP ${res.status}: ${data.description || 'Relay blocked/failed'}`);
        }
        return `msg_id ${data.result?.message_id || 'OK'}`;
      },
    });
  }

  if (preset === 'allorigins') {
    routes.push({
      id: 'allorigins_get',
      label: 'Edge Relay (allorigins)',
      run: async () => {
        const res = await fetchWithTimeout(`https://api.allorigins.win/get?url=${q(tgGetUrl)}`, { method: 'GET' });
        const wrap = (await res.json().catch(() => ({}))) as { contents?: string };
        const data = wrap.contents
          ? (JSON.parse(wrap.contents) as { ok?: boolean; description?: string; result?: { message_id?: number } })
          : {};
        if (!res.ok || data.ok === false) {
          throw new Error(`HTTP ${res.status}: ${data.description || 'Relay failed'}`);
        }
        return `msg_id ${data.result?.message_id || 'OK'}`;
      },
    });
  }

  if (preset === 'smart_pk' || preset === 'direct') {
    routes.push({
      id: 'direct_post',
      label: 'Direct Telegram API',
      run: async () => {
        const res = await fetchWithTimeout(
          `https://api.telegram.org/bot${tk}/sendMessage`,
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ chat_id: ci, text }),
          },
          4500,
        );
        const data = (await res.json().catch(() => ({}))) as {
          ok?: boolean;
          description?: string;
          result?: { message_id?: number };
        };
        if (!res.ok || data.ok === false) {
          throw new Error(`HTTP ${res.status}: ${data.description || 'Direct blocked'}`);
        }
        return `msg_id ${data.result?.message_id || 'OK'}`;
      },
    });
  }

  if (lastWorkingRoute) {
    const idx = routes.findIndex((rt) => rt.id === lastWorkingRoute);
    if (idx > 0) {
      const [fav] = routes.splice(idx, 1);
      routes.unshift(fav);
    }
  }
  return routes;
}

export async function sendTelegramMessage(
  notify: NotifySettings,
  text: string,
  onDiag: (msg: string) => void,
): Promise<boolean> {
  if (!notify.tk.trim() || !notify.ci.trim()) {
    onDiag('Missing Telegram Bot Token or Chat ID.');
    throw new Error('Missing Telegram credentials');
  }
  const routes = buildProxyRoutes(notify, text);
  if (!routes.length) {
    onDiag('Enter your Cloudflare Worker URL or choose Auto routing.');
    throw new Error('No proxy route configured');
  }

  let lastErr: Error | null = null;
  for (const rt of routes) {
    try {
      const info = await rt.run();
      lastWorkingRoute = rt.id;
      onDiag(`Sent via ${rt.label} -> ${info}`);
      return true;
    } catch (err) {
      const e = err instanceof Error ? err : new Error(String(err));
      lastErr = e;
      onDiag(`${rt.label} failed (${e.name === 'AbortError' ? 'Timeout / blocked' : e.message})`);
    }
  }
  onDiag('All Telegram routes failed. Deploy the Cloudflare Worker proxy or enable WhatsApp failover.');
  throw lastErr || new Error('All proxy routes failed');
}

export async function sendExternalMessage(
  notify: NotifySettings,
  text: string,
  onDiag: (msg: string) => void,
): Promise<void> {
  const q = encodeURIComponent;
  const waOk = Boolean(notify.ph.trim() && notify.key.trim());
  const sendWa = () =>
    fetch(
      `https://api.callmebot.com/whatsapp.php?phone=${q(notify.ph.trim())}&text=${q(text)}&apikey=${q(notify.key.trim())}`,
      { mode: 'no-cors' },
    );

  if (notify.m === 'tg') {
    await sendTelegramMessage(notify, text, onDiag);
    return;
  }
  if (notify.m === 'wa') {
    if (!waOk) throw new Error('Missing WhatsApp phone/key');
    await sendWa();
    onDiag('Dispatched via WhatsApp (CallMeBot)');
    return;
  }
  if (notify.m === 'both') {
    try {
      await sendTelegramMessage(notify, text, onDiag);
    } catch (err) {
      if (waOk) {
        onDiag('Failing over to WhatsApp (CallMeBot)...');
        await sendWa();
        return;
      }
      throw err;
    }
    return;
  }
  throw new Error('External alerts disabled');
}

export function formatStatusReport(
  r: BmsReading,
  cells: CellEvaluation[],
  etaStr: string,
  usage24h: Usage24h,
  dcir: number | null,
  tag: string,
): string {
  const ts = new Date(r.t).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  const weak = cells
    .filter((c) => c.lvl !== 'ok')
    .map((c) => `C${c.i + 1}(${c.label})`)
    .join(',');
  const used24Line = usage24h.pts
    ? `\nUsed 24h: ${usage24h.whOut24.toFixed(0)} Wh (${(usage24h.whOut24 / 1000).toFixed(2)} kWh) | In: ${(usage24h.whIn24 / 1000).toFixed(2)} kWh`
    : '';
  return (
    `BMS ${tag} (${ts})\n` +
    `SOC: ${r.soc}% (${r.rem.toFixed(1)} Ah / ${((r.rem * r.pv) / 1000).toFixed(2)} kWh)\n` +
    `Pack: ${r.pv.toFixed(2)}V | ${r.i.toFixed(1)}A | ${(r.pv * r.i).toFixed(0)}W${used24Line}\n` +
    `Cells: ${r.lo.toFixed(3)}-${r.hi.toFixed(3)}V (Δ ${r.sp.toFixed(0)}mV)\n` +
    `Balancer: ${r.balActive ? `${Math.abs(r.bal).toFixed(2)}A C${r.hiI + 1}->C${r.loI + 1}` : 'Idle'}\n` +
    `Health: ${weak || 'All Healthy'} | ${etaStr}` +
    (dcir ? `\nIR: ${dcir.toFixed(2)} mΩ` : '')
  );
}
