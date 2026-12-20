export function readJson<T>(key: string): T | null {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

export function writeJson(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Ignore storage quota errors silently
  }
}

export function todayKey(): string {
  return new Date().toISOString().slice(0, 10);
}

export function formatDateTimeCsv(tsSec: number): string {
  const d = new Date(tsSec * 1000);
  const date = d.toISOString().slice(0, 10);
  const time = d.toTimeString().slice(0, 8);
  return `${date},${time}`;
}
