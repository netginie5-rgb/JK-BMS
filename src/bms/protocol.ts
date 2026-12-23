import {
  BMS_ERR_FLAGS,
  type BmsDeviceInfo,
  type BmsReading,
  type BmsSettings,
  type CellEvaluation,
  FRAME_OFFSETS,
  type IrDayRecord,
  type ProtectionWarning,
  type Severity,
  type TcapSample,
  type Usage24h,
} from './types';

function readVal(f: Uint8Array, offset: number, type: 'u8' | 'u16' | 's16' | 'u32' | 's32'): number {
  const dv = new DataView(f.buffer, f.byteOffset, f.byteLength);
  if (type === 'u16') return dv.getUint16(offset, true);
  if (type === 's16') return dv.getInt16(offset, true);
  if (type === 'u32') return dv.getUint32(offset, true);
  if (type === 's32') return dv.getInt32(offset, true);
  return f[offset] ?? 0;
}

function readAscii(f: Uint8Array, offset: number, len: number): string {
  let out = '';
  for (let i = offset; i < offset + len && i < f.length; i++) {
    const c = f[i];
    if (c === 0) break;
    if (c > 31 && c < 127) out += String.fromCharCode(c);
  }
  return out.trim();
}

/**
 * Strictly read-only JK BMS command builder.
 * Only 0x97 (device info query) and 0x96 (cell telemetry query) are ever sent.
 */
export function buildReadOnlyCommand(cmd: 0x96 | 0x97): Uint8Array {
  const b = new Uint8Array(20);
  b.set([0xaa, 0x55, 0x90, 0xeb, cmd, 0]);
  let sum = 0;
  for (let i = 0; i < 19; i++) sum += b[i];
  b[19] = sum & 0xff;
  return b;
}

export function parseDeviceInfoFrame(f: Uint8Array): BmsDeviceInfo {
  return {
    vendor: readAscii(f, 6, 16),
    hw: readAscii(f, 22, 8),
    sw: readAscii(f, 30, 8),
    pwron: readVal(f, 42, 'u32'),
    name: readAscii(f, 46, 16),
    made: readAscii(f, 78, 8),
    serial: readAscii(f, 86, 11),
  };
}

export function decodeTelemetryFrame(f: Uint8Array, settings: BmsSettings): BmsReading {
  const n = Math.max(1, Math.min(32, settings.n));
  const cells: number[] = [];
  for (let i = 0; i < n; i++) {
    cells.push(readVal(f, 6 + 2 * i, 'u16') / 1000);
  }
  const sum = cells.reduce((a, b) => a + b, 0);

  const candidates: Array<'32' | '24'> = settings.prof === 'auto' ? ['32', '24'] : [settings.prof];
  let best: { p: '32' | '24'; pv: number; err: number } | null = null;
  for (const p of candidates) {
    const o = FRAME_OFFSETS[p];
    const pv = readVal(f, o.pv, 'u32') / 1000;
    const err = Math.abs(pv - sum);
    if (!best || err < best.err) {
      best = { p, pv, err };
    }
  }
  const chosen = best!;
  const o = FRAME_OFFSETS[chosen.p];
  const sign = settings.flip === '1' ? -1 : 1;
  const cur = (readVal(f, o.cur, 's32') / 1000) * sign;
  const bal = readVal(f, o.bal, 's16') / 1000;
  const hi = Math.max(...cells);
  const lo = Math.min(...cells);
  const hiI = cells.indexOf(hi);
  const loI = cells.indexOf(lo);

  return {
    t: Date.now(),
    cells,
    sum,
    pv: chosen.pv,
    i: cur,
    soc: readVal(f, o.soc, 'u8'),
    rem: readVal(f, o.rem, 'u32') / 1000,
    nom: readVal(f, o.nom, 'u32') / 1000,
    t1: readVal(f, o.t1, 's16') / 10,
    t2: readVal(f, o.t2, 's16') / 10,
    tmos: readVal(f, o.tmos, 's16') / 10,
    bal,
    cyc: readVal(f, o.cyc, 'u32'),
    run: readVal(f, o.run, 'u32'),
    chg: f[o.mos] !== 0,
    dis: f[o.mos + 1] !== 0,
    balActive: Math.abs(bal) >= 0.05,
    tcap: readVal(f, o.tcap, 'u32') / 1000,
    soh: (() => {
      const raw = readVal(f, o.soh, 'u8');
      return chosen.p === '32' && raw >= 1 && raw <= 100 ? raw : 0;
    })(),
    err: readVal(f, o.err, 'u16'),
    wire: cells.map((_, idx) => readVal(f, o.wire + 2 * idx, 'u16')),
    hi,
    lo,
    hiI,
    loI,
    sp: (hi - lo) * 1000,
    bad: chosen.err > 0.5,
    p: chosen.p,
  };
}

export function lfpCellOcvToSoc(vCell: number): number {
  // EVE LF280K / LF304 300Ah prismatic LiFePO4 rested 25°C OCV-to-SOC table
  const pts: Array<[number, number]> = [
    [2.50, 0],
    [2.80, 2],
    [3.00, 10],
    [3.15, 14],
    [3.20, 20],
    [3.22, 30],
    [3.25, 40],
    [3.26, 50],
    [3.27, 60],
    [3.30, 70],
    [3.32, 80],
    [3.35, 90],
    [3.40, 99],
    [3.45, 100],
  ];
  if (vCell <= pts[0][0]) return 0;
  if (vCell >= pts[pts.length - 1][0]) return 100;
  for (let i = 1; i < pts.length; i++) {
    const [v0, s0] = pts[i - 1];
    const [v1, s1] = pts[i];
    if (vCell <= v1) return s0 + ((vCell - v0) / (v1 - v0)) * (s1 - s0);
  }
  return 50;
}

export function estimateSocPctFromCellV(vCell: number, uvp: number, ovp: number): number {
  if (ovp < 3.8) return lfpCellOcvToSoc(vCell);
  const span = Math.max(0.001, ovp - uvp);
  return Math.max(0, Math.min(100, ((vCell - uvp) / span) * 100));
}

function median(sorted: number[]): number {
  if (!sorted.length) return 0;
  const m = sorted.length >> 1;
  return sorted.length % 2 === 1 ? sorted[m] : (sorted[m - 1] + sorted[m]) / 2;
}

export function computeIrDayMedian(ir: Record<string, IrDayRecord>, key: string): number[] | null {
  const q = ir[key];
  if (!q || !q.s || q.s.length < 3) return null;
  const cols = q.s.reduce((m, row) => Math.max(m, row.length), 0);
  if (cols === 0) return null;
  const out = Array.from({ length: cols }, (_, j) => {
    const sorted = q.s
      .map((x) => x[j])
      .filter((v) => Number.isFinite(v) && v >= 0.02 && v <= 8.0)
      .sort((a, b) => a - b);
    return median(sorted);
  });
  return out.filter((v) => v > 0.02).length >= Math.max(1, Math.ceil(cols / 2)) ? out : null;
}

export function getLatestCellIR(ir: Record<string, IrDayRecord>): number[] | null {
  const ks = Object.keys(ir).sort().slice(-3);
  const stacked = ks.flatMap((k) => ir[k].s || []);
  if (stacked.length < 3) return null;
  const cols = stacked.reduce((m, row) => Math.max(m, row.length), 0);
  if (cols === 0) return null;
  const out = Array.from({ length: cols }, (_, j) => {
    const sorted = stacked
      .map((x) => x[j])
      .filter((v) => Number.isFinite(v) && v >= 0.02 && v <= 8.0)
      .sort((a, b) => a - b);
    return median(sorted);
  });
  return out.filter((v) => v > 0.02).length >= Math.max(1, Math.ceil(cols / 2)) ? out : null;
}

export function evaluateCells(
  r: BmsReading,
  settings: BmsSettings,
  ir: Record<string, IrDayRecord>,
  hiCounts: Record<number, number>,
  loCounts: Record<number, number>,
): CellEvaluation[] {
  const avg = r.sum / Math.max(1, r.cells.length);
  const irArr = getLatestCellIR(ir);
  const validIr = irArr ? irArr.filter((v) => v > 0.02).sort((a, b) => a - b) : [];
  const medIR = median(validIr);

  const ranks: number[] = [];
  [...r.cells.keys()]
    .sort((a, b) => r.cells[b] - r.cells[a])
    .forEach((cellIdx, pos) => {
      ranks[cellIdx] = pos + 1;
    });

  const totH = Object.values(hiCounts).reduce((a, b) => a + b, 0) || 1;
  const totL = Object.values(loCounts).reduce((a, b) => a + b, 0) || 1;

  return r.cells.map((v, i) => {
    const devMv = (v - avg) * 1000;
    const cellIR = irArr && irArr[i] > 0.02 ? irArr[i] : null;
    const irRatio = cellIR && medIR > 0 ? cellIR / medIR : 1;
    const reasons: string[] = [];
    let lvl: Severity = 'ok';
    let label = 'Healthy';

    if (v >= settings.ovp) {
      lvl = 'bd';
      label = 'Over V';
      reasons.push('At OVP');
    } else if (v >= settings.ovp - 0.003) {
      lvl = 'wn';
      label = 'Near limit';
      reasons.push('Near OVP');
    } else if (v <= settings.uvp + 0.015) {
      lvl = 'bd';
      label = 'Low V';
      reasons.push('Near UVP');
    } else if (Math.abs(devMv) >= settings.drift_crit) {
      lvl = 'bd';
      label = 'Imbalance';
      reasons.push(`${devMv >= 0 ? '+' : ''}${(devMv / 1000).toFixed(3)} V`);
    } else if (irRatio >= 1.5) {
      lvl = 'bd';
      label = 'High IR';
      reasons.push(`${irRatio.toFixed(1)}x IR`);
    } else if (Math.abs(devMv) >= settings.drift_warn) {
      lvl = 'wn';
      label = 'Drift';
      reasons.push(`${devMv >= 0 ? '+' : ''}${(devMv / 1000).toFixed(3)} V`);
    } else if (irRatio >= 1.25) {
      lvl = 'wn';
      label = 'Weak IR';
      reasons.push(`${irRatio.toFixed(1)}x IR`);
    } else if (v <= settings.uvp + 0.04) {
      lvl = 'wn';
      label = 'Low';
      reasons.push('Low V');
    }

    if (lvl === 'ok' && avg >= settings.ovp - 0.03) {
      label = r.i >= 3 ? 'Charging' : r.soc >= 90 ? 'Full' : 'Healthy';
    }

    let balRole: '' | 'BAL -' | 'BAL +' = '';
    if (r.balActive) {
      if (i === r.hiI) balRole = 'BAL -';
      else if (i === r.loI) balRole = 'BAL +';
    }

    return {
      i,
      v,
      devMv,
      neighborMv: i > 0 ? (v - r.cells[i - 1]) * 1000 : null,
      cellIR,
      irRatio,
      lvl,
      label,
      reasons,
      balRole,
      rank: ranks[i] || i + 1,
      hiPct: Math.round(((hiCounts[i] || 0) / totH) * 100),
      loPct: Math.round(((loCounts[i] || 0) / totL) * 100),
    };
  });
}

export function getActiveAlarms(errMask: number): string[] {
  return BMS_ERR_FLAGS.filter((_, idx) => (errMask & (1 << idx)) !== 0);
}

export function evaluateProtectionWarnings(
  r: BmsReading,
  settings: BmsSettings,
  cells: CellEvaluation[],
): { warnings: ProtectionWarning[]; severity: Severity } {
  const warnings: ProtectionWarning[] = [];
  const avg = r.sum / Math.max(1, r.cells.length);
  const ovM = (settings.ovp - r.hi) * 1000;
  const uvM = (r.lo - settings.uvp) * 1000;
  const tMax = Math.max(r.t1, r.t2, r.tmos || 0);

  // Hardware BMS alarm bits
  const activeAlarms = getActiveAlarms(r.err);
  activeAlarms.forEach((alarm, idx) => {
    warnings.push({
      id: `hw_${idx}`,
      code: 'BMS_ALARM',
      severity: 'bd',
      title: `BMS alarm: ${alarm}`,
      detail: 'Reported directly by the JK BMS protection register.',
    });
  });

  if (r.bad) {
    warnings.push({
      id: 'sum_mismatch',
      code: 'LAYOUT',
      severity: 'bd',
      title: 'Cell sum mismatch',
      detail: `Sum ${r.sum.toFixed(2)} V differs from pack ${r.pv.toFixed(2)} V. Check frame layout in Settings.`,
    });
  }

  if (ovM <= 0) {
    warnings.push({
      id: 'ovp_hit',
      code: 'OVP',
      severity: 'bd',
      title: 'Cell overvoltage limit reached',
      detail: `Cell C${r.hiI + 1} is at ${r.hi.toFixed(3)} V (limit ${settings.ovp.toFixed(3)} V).`,
    });
  } else if (ovM < 3) {
    warnings.push({
      id: 'ovp_near',
      code: 'OVP',
      severity: 'wn',
      title: `Overvoltage cutoff ${ovM.toFixed(0)} mV away`,
      detail: `Highest cell C${r.hiI + 1} is ${r.hi.toFixed(3)} V.`,
    });
  }

  if (uvM <= 0) {
    warnings.push({
      id: 'uvp_hit',
      code: 'UVP',
      severity: 'bd',
      title: 'Cell undervoltage limit reached',
      detail: `Cell C${r.loI + 1} is at ${r.lo.toFixed(3)} V (limit ${settings.uvp.toFixed(3)} V).`,
    });
  } else if (uvM < 40) {
    warnings.push({
      id: 'uvp_near',
      code: 'UVP',
      severity: 'wn',
      title: `Undervoltage cutoff ${uvM.toFixed(0)} mV away`,
      detail: `Lowest cell C${r.loI + 1} is ${r.lo.toFixed(3)} V.`,
    });
  }

  if (tMax >= settings.high_temp) {
    warnings.push({
      id: 'temp_high',
      code: 'TEMP',
      severity: 'bd',
      title: `High temperature ${tMax.toFixed(1)} °C`,
      detail: `T1 ${r.t1.toFixed(1)} °C · T2 ${r.t2.toFixed(1)} °C · MOS ${r.tmos.toFixed(1)} °C (limit ${settings.high_temp} °C).`,
    });
  } else if (tMax >= settings.high_temp - 8) {
    warnings.push({
      id: 'temp_watch',
      code: 'TEMP',
      severity: 'wn',
      title: `Elevated temperature ${tMax.toFixed(1)} °C`,
      detail: `Approaching configured alert threshold of ${settings.high_temp} °C.`,
    });
  }

  if (r.i > settings.max_chg_a) {
    warnings.push({
      id: 'chg_oc',
      code: 'CHG_I',
      severity: 'bd',
      title: `Charge current above limit`,
      detail: `${r.i.toFixed(1)} A exceeds configured max ${settings.max_chg_a.toFixed(0)} A.`,
    });
  }

  if (r.i < -settings.max_dsg_a) {
    warnings.push({
      id: 'dsg_oc',
      code: 'DSG_I',
      severity: 'bd',
      title: `Discharge current above limit`,
      detail: `${(-r.i).toFixed(1)} A exceeds configured max ${settings.max_dsg_a.toFixed(0)} A.`,
    });
  }

  if (r.sp >= settings.drift_crit) {
    warnings.push({
      id: 'drift_crit',
      code: 'DRIFT',
      severity: 'bd',
      title: `High cell imbalance (${(r.sp / 1000).toFixed(3)} V)`,
      detail: `Spread between C${r.hiI + 1} (${r.hi.toFixed(3)} V) and C${r.loI + 1} (${r.lo.toFixed(3)} V).`,
    });
  } else if (r.sp >= settings.drift_warn) {
    warnings.push({
      id: 'drift_warn',
      code: 'DRIFT',
      severity: 'wn',
      title: `Cell drift detected (${(r.sp / 1000).toFixed(3)} V)`,
      detail: `Above watch threshold of ${(settings.drift_warn / 1000).toFixed(3)} V.`,
    });
  }

  if (r.soc <= settings.low_soc) {
    warnings.push({
      id: 'soc_low',
      code: 'SOC',
      severity: 'bd',
      title: `Low battery charge (${r.soc}%)`,
      detail: `${r.rem.toFixed(1)} Ah remaining (alert threshold ${settings.low_soc}%).`,
    });
  }

  if (avg >= settings.ovp - 0.03 && Math.abs(r.i) < 3 && r.soc < 90) {
    warnings.push({
      id: 'soc_top_mismatch',
      code: 'CAL',
      severity: 'wn',
      title: 'Possible SOC calibration drift',
      detail: `Cells sit near full-charge voltage (${avg.toFixed(3)} V) at low current while BMS reads ${r.soc}%.`,
    });
  }

  const badCells = cells.filter((c) => c.lvl === 'bd').length;
  const weakCells = cells.filter((c) => c.lvl === 'wn').length;
  if (badCells > 0) {
    warnings.push({
      id: 'cells_bad',
      code: 'CELL',
      severity: 'bd',
      title: `${badCells} cell(s) need attention`,
      detail: cells
        .filter((c) => c.lvl === 'bd')
        .map((c) => `C${c.i + 1} (${c.label})`)
        .join(', '),
    });
  }

  const hasCrit = warnings.some((w) => w.severity === 'bd');
  const hasWarn = warnings.some((w) => w.severity === 'wn') || weakCells > 0;
  const severity: Severity = hasCrit ? 'bd' : hasWarn ? 'wn' : 'ok';
  return { warnings, severity };
}

export function nominalPackVoltage(cellCount: number, ovp: number): number {
  return Math.max(1, cellCount) * (ovp >= 3.8 ? 3.7 : 3.2);
}

function formatEtaDuration(hours: number): string {
  const totalMin = Math.round(Math.max(0, hours) * 60);
  if (totalMin < 1) return '<1m';
  if (totalMin < 60) return `${totalMin}m`;
  if (totalMin < 1440) return `${Math.floor(totalMin / 60)}h ${totalMin % 60}m`;
  return `${Math.floor(totalMin / 1440)}d ${Math.floor((totalMin % 1440) / 60)}h`;
}

export function computeEtaText(
  r: BmsReading,
  cap: number,
  reservePct = 5,
  currentOverrideA?: number,
): string {
  const { remAh, capAh } = resolveRingAh(r, cap);
  const effI =
    currentOverrideA !== undefined && Number.isFinite(currentOverrideA) ? currentOverrideA : r.i;
  const safeReserve = Math.max(0, Math.min(20, reservePct));
  if (effI < -0.5) {
    const usable = remAh - capAh * (safeReserve / 100);
    if (usable <= 0.1) return `Low (≤${safeReserve}%)`;
    return `${formatEtaDuration(usable / -effI)} to ${safeReserve}%`;
  }
  if (effI > 0.5) {
    const need = capAh - remAh;
    if (need <= 0.1 || r.soc >= 100) return 'Full';
    // Account for 99% LiFePO4 Coulombic charging efficiency
    return `${formatEtaDuration(need / (effI * 0.99))} to 100%`;
  }
  return 'Standby';
}

export interface IndependentBackup {
  socPct: number;
  usableAh: number;
  usableKwh: number;
  usableDcKwh: number;
  usableAcKwh: number;
  reservePctUsed: number;
  sagCompV: number;
  peukertFactor: number;
  capAh: number;
  loadA: number;
  loadW: number;
  loadSource: 'Live' | 'Avg' | 'Idle';
  energySource: '∫I·dt' | 'Cell V';
  backupHours: number | null;
  backupLabel: string;
}

export function computeIndependentBackup(params: {
  lowCellV: number;
  avgCellV?: number;
  tempC?: number;
  packV: number;
  currentA: number;
  cellCount: number;
  capacityAh: number;
  uvp: number;
  ovp: number;
  cellIrMohm?: number | null;
  actual?: { remAh: number | null; capEstAh: number | null; lastCalLabel?: string; peukert?: number } | null;
  lifetime?: { dis: number; ahOut: number; whOut: number } | null;
  reservePct?: number;
  invEff?: number;
}): IndependentBackup {
  const {
    lowCellV,
    avgCellV,
    tempC,
    packV,
    currentA,
    cellCount,
    capacityAh,
    uvp,
    ovp,
    cellIrMohm,
    actual,
    lifetime,
    reservePct = 5,
    invEff = 0.92,
  } = params;
  const capAh = Math.max(1, actual?.capEstAh && actual.capEstAh > 1 ? actual.capEstAh : capacityAh);
  const calLbl = actual?.lastCalLabel || '';
  const isAnchoredInd =
    actual !== null &&
    actual !== undefined &&
    actual.remAh !== null &&
    (calLbl.startsWith('Manual') || calLbl.startsWith('Anchored'));

  // Measured cell DCIR (clamped 0.15–4.0 mΩ), fallback 0.55 mΩ (300Ah prismatic LFP + busbar)
  const rCellMohm =
    typeof cellIrMohm === 'number' && Number.isFinite(cellIrMohm) && cellIrMohm >= 0.15
      ? Math.min(4.0, cellIrMohm)
      : 0.55;
  const rCellOhm = rCellMohm / 1000;
  const sagCompV = currentA < -1 ? Math.min(0.06, Math.abs(currentA) * rCellOhm) : 0;

  let indRemAh: number;
  let socPct: number;
  let energySource: '∫I·dt' | 'Cell V';
  if (isAnchoredInd && actual?.remAh !== null && actual?.remAh !== undefined) {
    indRemAh = Math.max(0, Math.min(capAh, actual.remAh));
    socPct = Math.max(0, Math.min(100, (indRemAh / capAh) * 100));
    energySource = '∫I·dt';
  } else {
    // Weighted cell voltage (70% lowest limiting cell + 30% pack average) + IR-based sag comp
    const effCellV = avgCellV && avgCellV > 1 ? lowCellV * 0.7 + avgCellV * 0.3 : lowCellV;
    socPct = Math.max(0, Math.min(100, estimateSocPctFromCellV(effCellV + sagCompV, uvp, ovp)));
    indRemAh = (socPct / 100) * capAh;
    energySource = 'Cell V';
  }

  // Temperature derating referenced to 25°C (IEC / EVE datasheet: 0.5%/°C, clamped 0.75–1.02)
  const tempDerate =
    typeof tempC === 'number' && Number.isFinite(tempC)
      ? Math.max(0.75, Math.min(1.02, 1 - 0.005 * (25 - tempC)))
      : 1.0;

  const baseReserve = Math.max(0, Math.min(20, reservePct));
  const disLoadForFloor = currentA < -0.5 ? -currentA : 0;
  const uvpFloorPct =
    ovp < 3.8
      ? Math.min(25, Math.max(0, lfpCellOcvToSoc(uvp + Math.min(0.06, disLoadForFloor * rCellOhm))))
      : 0;
  const reservePctUsed = Math.max(baseReserve, uvpFloorPct);

  const usableAh = Math.max(0, (indRemAh - capAh * (reservePctUsed / 100)) * tempDerate);
  const nomV = nominalPackVoltage(cellCount, ovp);
  const safeInvEff = Math.max(0.75, Math.min(1.0, invEff));
  const usableDcKwh = (usableAh * nomV) / 1000;
  const usableAcKwh = usableDcKwh * safeInvEff;

  let loadA = 0;
  let loadW = 0;
  let loadSource: 'Live' | 'Avg' | 'Idle' = 'Idle';
  const disHrs = (lifetime?.dis || 0) / 3600;
  if (currentA < -0.5) {
    loadA = -currentA;
    loadW = Math.abs(packV * currentA);
    loadSource = 'Live';
  } else if (lifetime && lifetime.dis > 60 && lifetime.ahOut > 0.01 && disHrs > 0) {
    loadA = lifetime.ahOut / disHrs;
    loadW = lifetime.whOut / disHrs;
    loadSource = 'Avg';
  }

  let backupHours: number | null = null;
  let backupLabel = '–';
  let peukertFactor = 1.0;
  if (loadA > 0.1) {
    if (usableAh <= 0.1) {
      backupHours = 0;
      backupLabel = 'Low';
    } else {
      // Peukert rate correction relative to C/20 reference rate (k = 1.02 typical for prismatic LFP)
      const k = actual?.peukert && actual.peukert >= 1.0 && actual.peukert <= 1.25 ? actual.peukert : 1.02;
      const refA = Math.max(1, capAh / 20);
      peukertFactor = Math.pow(Math.max(0.5, loadA / refA), k - 1);
      const effectiveA = loadA * peukertFactor;
      // currentA is DC battery current measured by JK BMS (inverter losses already included in loadA)
      backupHours = usableAh / effectiveA;
      backupLabel = formatEtaDuration(backupHours);
    }
  }

  return {
    socPct,
    usableAh,
    usableKwh: usableAcKwh,
    usableDcKwh,
    usableAcKwh,
    reservePctUsed,
    sagCompV,
    peukertFactor,
    capAh,
    loadA,
    loadW,
    loadSource,
    energySource,
    backupHours,
    backupLabel,
  };
}

export function computeUsage24h(
  tcapHist: TcapSample[],
  log: number[][],
  last: BmsReading | null,
): Usage24h {
  const cut = Date.now() - 86400000;
  if (tcapHist.length >= 2 && last && last.tcap > 0 && last.tcap < 1e7) {
    const recent = tcapHist.filter((x) => x.t >= cut);
    if (recent.length >= 2) {
      const oldest = recent[0];
      const spanH = (last.t - oldest.t) / 3600000;
      const dAh = last.tcap - oldest.tcap;
      if (spanH >= 18 && dAh >= 0) {
        const avgV = (last.pv + oldest.pv) / 2;
        return {
          whOut24: dAh * avgV,
          whIn24: 0,
          ahOut24: dAh,
          ahIn24: 0,
          pts: recent.length,
          src: 'bms_tcap',
          spanH,
        };
      }
    }
  }

  let whOut24 = 0;
  let whIn24 = 0;
  let ahOut24 = 0;
  let ahIn24 = 0;
  let pts = 0;
  for (let i = 1; i < log.length; i++) {
    const a = log[i - 1];
    const b = log[i];
    const t0 = a[0] * 1000;
    const t1 = b[0] * 1000;
    if (t1 < cut) continue;
    const s = Math.max(t0, cut);
    if (t1 <= s) continue;
    const h = Math.min((t1 - s) / 3600000, 0.25);
    const avgV = ((+a[1] || 0) + (+b[1] || 0)) / 2;
    const avgI = ((+a[2] || 0) + (+b[2] || 0)) / 2;
    if (avgI < -0.15) {
      const ah = -avgI * h;
      ahOut24 += ah;
      whOut24 += ah * avgV;
    } else if (avgI > 0.15) {
      const ah = avgI * h;
      ahIn24 += ah;
      whIn24 += ah * avgV;
    }
    pts++;
  }
  return { whOut24, whIn24, ahOut24, ahIn24, pts, src: 'log' };
}

export function formatHexPreview(frame: Uint8Array): string {
  return [...frame].map((b) => b.toString(16).padStart(2, '0')).join(' ');
}

export function resolveSohPct(
  r: { p: '32' | '24' | 'R'; soh: number },
  capTests: Array<{ ah: number }>,
  capacityAh: number,
  cycCount: number,
  ratedCycles: number,
): { value: number; source: 'Measured' | 'BMS' | 'Est' } {
  const cap = Math.max(1, capacityAh);
  const latest = capTests.length ? capTests[capTests.length - 1] : null;
  if (latest && latest.ah > 0) {
    const rawPct = (latest.ah / cap) * 100;
    if (rawPct >= 65 && rawPct <= 110) {
      return { value: Math.max(1, Math.min(100, Math.round(rawPct))), source: 'Measured' };
    }
  }
  const rated = Math.max(500, ratedCycles);
  const est = Math.max(50, Math.min(100, 100 - (cycCount / rated) * 20));
  if ((r.p === '32' || r.p === 'R') && r.soh >= 50 && r.soh <= 100 && Math.abs(r.soh - est) <= 15) {
    return { value: r.soh, source: 'BMS' };
  }
  return { value: Math.round(est), source: 'Est' };
}

export function resolveRingAh(
  r: BmsReading,
  capacityAh: number,
): { remAh: number; capAh: number } {
  const capAh = capacityAh > 1 ? capacityAh : Math.max(1, r.nom);
  const nomMatches = r.nom > 1 && Math.abs(r.nom - capAh) <= capAh * 0.05;
  const remAh = nomMatches
    ? Math.max(0, Math.min(capAh, r.rem))
    : (Math.max(0, Math.min(100, r.soc)) / 100) * capAh;
  return { remAh, capAh };
}

export function formatDriftTime(sec: number): string {
  const total = Math.max(0, Math.floor(sec));
  if (total < 60) return `${total}s`;
  if (total < 3600) return `${Math.floor(total / 60)}m ${total % 60}s`;
  if (total < 86400) return `${Math.floor(total / 3600)}h ${Math.floor((total % 3600) / 60)}m`;
  return `${Math.floor(total / 86400)}d ${Math.floor((total % 86400) / 3600)}h`;
}
