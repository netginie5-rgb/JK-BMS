export type EpeverTransport = 'wifi' | 'ble';
export type EpeverProfilePref = 'auto' | 'upower' | 'tracer';
export type EpeverWireProto = 'auto' | 'rtu_tcp' | 'modbus_tcp';

export interface EpeverRegisterBatch {
  startAddr: number;
  qty: number;
}

export interface EpeverReading {
  timestampMs: number;
  // PV Solar
  pvVoltage: number | null;
  pvCurrent: number | null;
  pvPower: number | null;
  pvTodayKwh: number | null;
  pvTotalKwh: number | null;
  pvStatus: string;
  // Utility / Grid
  gridVoltage: number | null;
  gridCurrent: number | null;
  gridPower: number | null;
  gridTotalKwh: number | null;
  gridStatus: string;
  // AC Load
  loadVoltage: number | null;
  loadCurrent: number | null;
  loadPower: number | null;
  loadTodayKwh: number | null;
  loadTotalKwh: number | null;
  loadStatus: string;
  // Battery & Inverter
  batteryVoltage: number | null;
  batteryCurrent: number | null;
  batteryPower: number | null;
  batterySocPct: number | null;
  batteryTempC: number | null;
  inverterTempC: number | null;
  todayBatMaxV: number | null;
  todayBatMinV: number | null;
  chargingStage: string;
  // Internal metadata
  profile: string;
  slaveId: number;
  transport: string;
  wireProto: string;
  rawHex: string;
}

export type ModbusParseResult =
  | { kind: 'ok'; slaveId: number; registers: number[]; consumed: number; raw: Uint8Array }
  | { kind: 'exception'; slaveId: number; code: number; consumed: number }
  | { kind: 'deviceId'; slaveId: number; model: string; firmware: string; consumed: number; raw: Uint8Array }
  | { kind: 'incomplete' };

export const EPEVER_STORAGE_KEY = 'jk_epever_cfg_v1';

export const CANDIDATE_SLAVES = [1, 10, 4, 3, 2, 5, 6, 7, 8, 9];

/** Magic 4-byte wake/init command for EPEVER WiFi 2.4G RJ45-D adapters */
export const WIFI_WAKE_MAGIC = new Uint8Array(new ArrayBuffer(4));
WIFI_WAKE_MAGIC.set([0x20, 0x02, 0x00, 0x00]);

export const UPOWER_BATCHES: EpeverRegisterBatch[] = [
  { startAddr: 0x3500, qty: 4 }, // Utility V, A, P_L, P_H
  { startAddr: 0x350f, qty: 4 }, // Utility Total kWh (L/H), State, Bat Temp
  { startAddr: 0x3521, qty: 4 }, // Load V, A, P_L, P_H
  { startAddr: 0x3530, qty: 4 }, // Load Total kWh (L/H), reserved, Heatsink Temp
  { startAddr: 0x3549, qty: 4 }, // PV V, A, P_L, P_H
  { startAddr: 0x3557, qty: 2 }, // PV Total kWh (L/H)
  { startAddr: 0x3580, qty: 7 }, // Bat V, A, ..., SOC @ 0x3586
  { startAddr: 0x3100, qty: 4 }, // Fallback PV V, A, P
  { startAddr: 0x311a, qty: 1 }, // Fallback SOC %
  { startAddr: 0x3201, qty: 1 }, // Charging stage
  { startAddr: 0x3300, qty: 6 }, // Max/Min Bat V today + Consumed today
  { startAddr: 0x330c, qty: 2 }, // Today PV kWh
  { startAddr: 0x331a, qty: 1 }, // Real-time Bat V fallback
];

export const TRACER_BATCHES: EpeverRegisterBatch[] = [
  { startAddr: 0x3100, qty: 8 },
  { startAddr: 0x310c, qty: 6 },
  { startAddr: 0x311a, qty: 1 },
  { startAddr: 0x3201, qty: 1 },
  { startAddr: 0x3300, qty: 6 },
  { startAddr: 0x330a, qty: 4 },
  { startAddr: 0x3312, qty: 2 },
  { startAddr: 0x331a, qty: 1 },
];

export function probeBatchesFor(profile: 'upower' | 'tracer'): EpeverRegisterBatch[] {
  if (profile === 'upower') {
    return [
      { startAddr: 0x3500, qty: 2 },
      { startAddr: 0x3549, qty: 2 },
      { startAddr: 0x3580, qty: 2 },
      { startAddr: 0x3000, qty: 1 },
    ];
  }
  return [
    { startAddr: 0x3100, qty: 2 },
    { startAddr: 0x331a, qty: 1 },
    { startAddr: 0x3000, qty: 1 },
  ];
}

export function inferProfileFromModel(model: string): 'upower' | 'tracer' | null {
  const m = model.toUpperCase();
  if (
    m.includes('UP') ||
    m.includes('HP') ||
    m.includes('UPOWER') ||
    m.includes('UC') ||
    m.includes('UCP') ||
    m.includes('UNICORN')
  ) {
    return 'upower';
  }
  if (
    m.includes('TRACER') ||
    m.includes('TRIRON') ||
    m.includes('XTRA') ||
    m.includes('IPOWER') ||
    m.includes('LS') ||
    m.includes('VS')
  ) {
    return 'tracer';
  }
  return null;
}

/** Strictly READ-ONLY Modbus-RTU 0x2B/0x0E Read Device Identification */
export function buildReadDeviceIdRtu(slaveId: number): Uint8Array<ArrayBuffer> {
  const out = new Uint8Array(new ArrayBuffer(7));
  out[0] = slaveId & 0xff;
  out[1] = 0x2b;
  out[2] = 0x0e;
  out[3] = 0x01;
  out[4] = 0x00;
  const crc = crc16Modbus(out, 5);
  out[5] = crc & 0xff;
  out[6] = (crc >>> 8) & 0xff;
  return out;
}

/** Strictly READ-ONLY Modbus-TCP 0x2B/0x0E Read Device Identification */
export function buildReadDeviceIdTcp(txId: number, slaveId: number): Uint8Array<ArrayBuffer> {
  const out = new Uint8Array(new ArrayBuffer(11));
  out[0] = (txId >>> 8) & 0xff;
  out[1] = txId & 0xff;
  out[2] = 0;
  out[3] = 0;
  out[4] = 0;
  out[5] = 5;
  out[6] = slaveId & 0xff;
  out[7] = 0x2b;
  out[8] = 0x0e;
  out[9] = 0x01;
  out[10] = 0x00;
  return out;
}

export function crc16Modbus(bytes: Uint8Array, length = bytes.length): number {
  let crc = 0xffff;
  for (let i = 0; i < length; i++) {
    crc ^= bytes[i] & 0xff;
    for (let b = 0; b < 8; b++) {
      crc = (crc & 1) !== 0 ? (crc >>> 1) ^ 0xa001 : crc >>> 1;
    }
  }
  return crc & 0xffff;
}

/** Strictly READ-ONLY Modbus-RTU 0x04 frame */
export function buildReadInputRegistersRtu(
  slaveId: number,
  startAddr: number,
  qty: number,
): Uint8Array<ArrayBuffer> {
  const safeQty = Math.max(1, Math.min(16, qty));
  const out = new Uint8Array(new ArrayBuffer(8));
  out[0] = slaveId & 0xff;
  out[1] = 0x04;
  out[2] = (startAddr >>> 8) & 0xff;
  out[3] = startAddr & 0xff;
  out[4] = (safeQty >>> 8) & 0xff;
  out[5] = safeQty & 0xff;
  const crc = crc16Modbus(out, 6);
  out[6] = crc & 0xff;
  out[7] = (crc >>> 8) & 0xff;
  return out;
}

/** Strictly READ-ONLY Modbus-TCP 0x04 frame (MBAP + PDU) */
export function buildReadInputRegistersTcp(
  txId: number,
  slaveId: number,
  startAddr: number,
  qty: number,
): Uint8Array<ArrayBuffer> {
  const safeQty = Math.max(1, Math.min(16, qty));
  const out = new Uint8Array(new ArrayBuffer(12));
  out[0] = (txId >>> 8) & 0xff;
  out[1] = txId & 0xff;
  out[2] = 0;
  out[3] = 0;
  out[4] = 0;
  out[5] = 6;
  out[6] = slaveId & 0xff;
  out[7] = 0x04;
  out[8] = (startAddr >>> 8) & 0xff;
  out[9] = startAddr & 0xff;
  out[10] = (safeQty >>> 8) & 0xff;
  out[11] = safeQty & 0xff;
  return out;
}

function parseDeviceIdObjects(frame: Uint8Array, countIdx: number): { model: string; firmware: string } {
  if (countIdx >= frame.length) return { model: '', firmware: '' };
  const count = frame[countIdx] & 0xff;
  let pos = countIdx + 1;
  let model = '';
  let firmware = '';
  const dec = new TextDecoder('ascii');
  for (let i = 0; i < count; i++) {
    if (pos + 2 > frame.length) break;
    const objId = frame[pos] & 0xff;
    const len = frame[pos + 1] & 0xff;
    pos += 2;
    if (pos + len > frame.length) break;
    const text = dec.decode(frame.slice(pos, pos + len)).trim();
    pos += len;
    if (objId === 0x01) model = text;
    if (objId === 0x02) firmware = text;
  }
  return { model, firmware };
}

export function parseRtuResponse(buf: number[], expectedSlave?: number): ModbusParseResult {
  while (buf.length >= 5) {
    const slave = buf[0] & 0xff;
    const fc = buf[1] & 0xff;
    if (expectedSlave !== undefined && slave !== expectedSlave) {
      buf.shift();
      continue;
    }
    if (fc === 0x84 || fc === 0xab) {
      const frame = new Uint8Array(buf.slice(0, 5));
      const gotCrc = (frame[3] & 0xff) | ((frame[4] & 0xff) << 8);
      if (gotCrc === crc16Modbus(frame, 3)) {
        buf.splice(0, 5);
        return { kind: 'exception', slaveId: slave, code: frame[2] & 0xff, consumed: 5 };
      }
      buf.shift();
      continue;
    }
    if (fc === 0x2b && buf.length >= 10 && (buf[2] & 0xff) === 0x0e) {
      const count = buf[7] & 0xff;
      if (count <= 16) {
        let pos = 8;
        let complete = true;
        for (let i = 0; i < count; i++) {
          if (pos + 2 > buf.length) {
            complete = false;
            break;
          }
          pos += 2 + (buf[pos + 1] & 0xff);
          if (pos > buf.length) {
            complete = false;
            break;
          }
        }
        if (!complete || pos + 2 > buf.length) return { kind: 'incomplete' };
        const totalLen = pos + 2;
        const frame = new Uint8Array(buf.slice(0, totalLen));
        const gotCrc = (frame[totalLen - 2] & 0xff) | ((frame[totalLen - 1] & 0xff) << 8);
        if (gotCrc === crc16Modbus(frame, totalLen - 2)) {
          const { model, firmware } = parseDeviceIdObjects(frame, 7);
          buf.splice(0, totalLen);
          return { kind: 'deviceId', slaveId: slave, model, firmware, consumed: totalLen, raw: frame };
        }
        buf.shift();
        continue;
      }
    }
    if (fc !== 0x04) {
      buf.shift();
      continue;
    }
    const byteCount = buf[2] & 0xff;
    if (byteCount <= 0 || byteCount > 64 || byteCount % 2 !== 0) {
      buf.shift();
      continue;
    }
    const totalLen = 5 + byteCount;
    if (buf.length < totalLen) return { kind: 'incomplete' };
    const frame = new Uint8Array(buf.slice(0, totalLen));
    const gotCrc = (frame[totalLen - 2] & 0xff) | ((frame[totalLen - 1] & 0xff) << 8);
    if (gotCrc !== crc16Modbus(frame, totalLen - 2)) {
      buf.shift();
      continue;
    }
    const registers: number[] = [];
    for (let i = 0; i < byteCount / 2; i++) {
      registers.push(((frame[3 + i * 2] & 0xff) << 8) | (frame[4 + i * 2] & 0xff));
    }
    buf.splice(0, totalLen);
    return { kind: 'ok', slaveId: slave, registers, consumed: totalLen, raw: frame };
  }
  return { kind: 'incomplete' };
}

export function parseTcpResponse(buf: number[]): ModbusParseResult {
  while (buf.length >= 9) {
    const protoId = ((buf[2] & 0xff) << 8) | (buf[3] & 0xff);
    const mbapLen = ((buf[4] & 0xff) << 8) | (buf[5] & 0xff);
    if (protoId !== 0 || mbapLen < 3 || mbapLen > 128) {
      buf.shift();
      continue;
    }
    const totalLen = 6 + mbapLen;
    if (buf.length < totalLen) return { kind: 'incomplete' };
    const frame = new Uint8Array(buf.slice(0, totalLen));
    const slave = frame[6] & 0xff;
    const fc = frame[7] & 0xff;
    if ((fc === 0x84 || fc === 0xab) && totalLen >= 9) {
      buf.splice(0, totalLen);
      return { kind: 'exception', slaveId: slave, code: frame[8] & 0xff, consumed: totalLen };
    }
    if (fc === 0x2b && totalLen >= 14 && (frame[8] & 0xff) === 0x0e) {
      const { model, firmware } = parseDeviceIdObjects(frame, 13);
      buf.splice(0, totalLen);
      return { kind: 'deviceId', slaveId: slave, model, firmware, consumed: totalLen, raw: frame };
    }
    if (fc !== 0x04) {
      buf.splice(0, totalLen);
      continue;
    }
    const byteCount = frame[8] & 0xff;
    if (byteCount <= 0 || byteCount % 2 !== 0 || totalLen < 9 + byteCount) {
      buf.splice(0, totalLen);
      continue;
    }
    const registers: number[] = [];
    for (let i = 0; i < byteCount / 2; i++) {
      registers.push(((frame[9 + i * 2] & 0xff) << 8) | (frame[10 + i * 2] & 0xff));
    }
    buf.splice(0, totalLen);
    return { kind: 'ok', slaveId: slave, registers, consumed: totalLen, raw: frame };
  }
  return { kind: 'incomplete' };
}

function u16(map: Map<number, number>, addr: number): number | null {
  const v = map.get(addr);
  return v === undefined ? null : v & 0xffff;
}

function s16(map: Map<number, number>, addr: number): number | null {
  const v = map.get(addr);
  if (v === undefined) return null;
  return (v & 0x8000) !== 0 ? v - 0x10000 : v;
}

function u32Lwf(map: Map<number, number>, lowAddr: number): number | null {
  const lo = map.get(lowAddr);
  const hi = map.get(lowAddr + 1);
  if (lo === undefined || hi === undefined) return null;
  return (((hi & 0xffff) << 16) | (lo & 0xffff)) >>> 0;
}

function decodeStage(statusReg: number | null, batPower: number | null): string {
  if (statusReg !== null) {
    const bits = (statusReg >>> 2) & 0x03;
    if (bits === 1) return 'Float';
    if (bits === 2) return 'Boost';
    if (bits === 3) return 'Equalize';
    if ((statusReg & 0x01) !== 0) return 'Running';
  }
  if (batPower !== null) {
    if (batPower > 5) return 'Charging';
    if (batPower < -5) return 'Discharging';
  }
  return 'Standby';
}

function decodeGridStatus(stateReg: number | null, gridV: number | null): string {
  if (stateReg === 0) return 'Normal';
  if (stateReg === 1) return 'Low Voltage';
  if (stateReg === 2) return 'High Voltage';
  if (stateReg === 3) return 'Disconnected';
  if (gridV === null) return 'Standby';
  if (gridV > 170 && gridV < 270) return 'Normal';
  if (gridV > 50) return 'Abnormal';
  return 'Disconnected';
}

export function decodeEpeverRegisters(
  regs: Map<number, number>,
  profile: 'upower' | 'tracer',
  slaveId: number,
  transport: string,
  wireProto: string,
  rawHex: string,
): EpeverReading {
  const todayBatMaxV = u16(regs, 0x3300) !== null ? u16(regs, 0x3300)! / 100 : null;
  const todayBatMinV = u16(regs, 0x3301) !== null ? u16(regs, 0x3301)! / 100 : null;
  const todayConsumedKwh = u32Lwf(regs, 0x3304) !== null ? u32Lwf(regs, 0x3304)! / 100 : null;
  const totalConsumed330A = u32Lwf(regs, 0x330a) !== null ? u32Lwf(regs, 0x330a)! / 100 : null;
  const todayGenKwh = u32Lwf(regs, 0x330c) !== null ? u32Lwf(regs, 0x330c)! / 100 : null;
  const totalGen3312 = u32Lwf(regs, 0x3312) !== null ? u32Lwf(regs, 0x3312)! / 100 : null;

  if (profile === 'upower') {
    const gridV = u16(regs, 0x3500) !== null ? u16(regs, 0x3500)! / 100 : null;
    const gridA = u16(regs, 0x3501) !== null ? u16(regs, 0x3501)! / 100 : null;
    const gridW =
      u32Lwf(regs, 0x3502) !== null
        ? u32Lwf(regs, 0x3502)! / 100
        : gridV !== null && gridA !== null
          ? gridV * gridA
          : null;
    const gridTotalKwh = u32Lwf(regs, 0x350f) !== null ? u32Lwf(regs, 0x350f)! / 100 : null;
    const gridStatus = decodeGridStatus(u16(regs, 0x3511), gridV);

    const loadV = u16(regs, 0x3521) !== null ? u16(regs, 0x3521)! / 100 : null;
    const loadA = u16(regs, 0x3522) !== null ? u16(regs, 0x3522)! / 100 : null;
    const loadW =
      u32Lwf(regs, 0x3523) !== null
        ? u32Lwf(regs, 0x3523)! / 100
        : loadV !== null && loadA !== null
          ? loadV * loadA
          : null;
    const loadTotalKwh =
      u32Lwf(regs, 0x3530) !== null ? u32Lwf(regs, 0x3530)! / 100 : totalConsumed330A;

    const pvVRaw = u16(regs, 0x3549) ?? u16(regs, 0x3100);
    const pvARaw = u16(regs, 0x354a) ?? u16(regs, 0x3101);
    const pvV = pvVRaw !== null ? pvVRaw / 100 : null;
    const pvA = pvARaw !== null ? pvARaw / 100 : null;
    const pvWRaw = u32Lwf(regs, 0x354b) ?? u32Lwf(regs, 0x3102);
    const pvW =
      pvWRaw !== null ? pvWRaw / 100 : pvV !== null && pvA !== null ? pvV * pvA : null;
    const pvTotalKwh =
      u32Lwf(regs, 0x3557) !== null ? u32Lwf(regs, 0x3557)! / 100 : totalGen3312;

    const batVRaw = u16(regs, 0x3580) ?? u16(regs, 0x331a);
    const batV = batVRaw !== null ? batVRaw / 100 : null;
    const batARaw = s16(regs, 0x3581);
    const batA = batARaw !== null ? batARaw / 100 : null;
    const batW = batV !== null && batA !== null ? batV * batA : null;
    const socRaw = u16(regs, 0x3586) ?? u16(regs, 0x311a);
    const batterySocPct = socRaw !== null ? Math.max(0, Math.min(100, socRaw)) : null;
    const batTemp = s16(regs, 0x3512) !== null ? s16(regs, 0x3512)! / 100 : null;
    const invTemp = s16(regs, 0x3533) !== null ? s16(regs, 0x3533)! / 100 : null;

    return {
      timestampMs: Date.now(),
      pvVoltage: pvV,
      pvCurrent: pvA,
      pvPower: pvW,
      pvTodayKwh: todayGenKwh,
      pvTotalKwh,
      pvStatus: (pvW ?? 0) > 5 ? 'Generating' : (pvV ?? 0) > 20 ? 'Idle' : 'Standby',
      gridVoltage: gridV,
      gridCurrent: gridA,
      gridPower: gridW,
      gridTotalKwh,
      gridStatus,
      loadVoltage: loadV,
      loadCurrent: loadA,
      loadPower: loadW,
      loadTodayKwh: todayConsumedKwh,
      loadTotalKwh,
      loadStatus: (loadW ?? 0) > 10 ? 'Active' : 'Standby',
      batteryVoltage: batV,
      batteryCurrent: batA,
      batteryPower: batW,
      batterySocPct,
      batteryTempC: batTemp,
      inverterTempC: invTemp,
      todayBatMaxV,
      todayBatMinV,
      chargingStage: decodeStage(u16(regs, 0x3201), batW),
      profile: 'UPower-Hi',
      slaveId,
      transport,
      wireProto,
      rawHex,
    };
  }

  const pvV = u16(regs, 0x3100) !== null ? u16(regs, 0x3100)! / 100 : null;
  const pvA = u16(regs, 0x3101) !== null ? u16(regs, 0x3101)! / 100 : null;
  const pvW =
    u32Lwf(regs, 0x3102) !== null
      ? u32Lwf(regs, 0x3102)! / 100
      : pvV !== null && pvA !== null
        ? pvV * pvA
        : null;

  const batVRaw = u16(regs, 0x331a) ?? u16(regs, 0x3104);
  const batV = batVRaw !== null ? batVRaw / 100 : null;
  const batA = u16(regs, 0x3105) !== null ? u16(regs, 0x3105)! / 100 : null;
  const batW =
    u32Lwf(regs, 0x3106) !== null
      ? u32Lwf(regs, 0x3106)! / 100
      : batV !== null && batA !== null
        ? batV * batA
        : null;
  const socRaw = u16(regs, 0x311a);
  const batterySocPct = socRaw !== null ? Math.max(0, Math.min(100, socRaw)) : null;

  const loadV = u16(regs, 0x310c) !== null ? u16(regs, 0x310c)! / 100 : null;
  const loadA = u16(regs, 0x310d) !== null ? u16(regs, 0x310d)! / 100 : null;
  const loadW =
    u32Lwf(regs, 0x310e) !== null
      ? u32Lwf(regs, 0x310e)! / 100
      : loadV !== null && loadA !== null
        ? loadV * loadA
        : null;
  const batTemp = s16(regs, 0x3110) !== null ? s16(regs, 0x3110)! / 100 : null;
  const devTemp = s16(regs, 0x3111) !== null ? s16(regs, 0x3111)! / 100 : null;

  return {
    timestampMs: Date.now(),
    pvVoltage: pvV,
    pvCurrent: pvA,
    pvPower: pvW,
    pvTodayKwh: todayGenKwh,
    pvTotalKwh: totalGen3312,
    pvStatus: (pvW ?? 0) > 5 ? 'Generating' : (pvV ?? 0) > 15 ? 'Idle' : 'Standby',
    gridVoltage: null,
    gridCurrent: null,
    gridPower: null,
    gridTotalKwh: null,
    gridStatus: 'Not Fitted',
    loadVoltage: loadV,
    loadCurrent: loadA,
    loadPower: loadW,
    loadTodayKwh: todayConsumedKwh,
    loadTotalKwh: totalConsumed330A,
    loadStatus: (loadW ?? 0) > 5 ? 'Active' : 'Standby',
    batteryVoltage: batV,
    batteryCurrent: batA,
    batteryPower: batW,
    batterySocPct,
    batteryTempC: batTemp,
    inverterTempC: devTemp,
    todayBatMaxV,
    todayBatMinV,
    chargingStage: decodeStage(u16(regs, 0x3201), batW),
    profile: 'Tracer/IPower',
    slaveId,
    transport,
    wireProto,
    rawHex,
  };
}

export function bytesToHex(bytes: Uint8Array, limit = 40): string {
  const n = Math.min(bytes.length, limit);
  const parts: string[] = [];
  for (let i = 0; i < n; i++) parts.push(bytes[i].toString(16).toUpperCase().padStart(2, '0'));
  return parts.join(' ') + (bytes.length > limit ? ' …' : '');
}

export function fmtOpt(v: number | null | undefined, dec = 1, suffix = ''): string {
  if (v === null || v === undefined || Number.isNaN(v) || !Number.isFinite(v)) return '–';
  return `${v.toFixed(dec)}${suffix}`;
}
