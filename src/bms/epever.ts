export type EpeverTransport = 'wifi' | 'ble';
export type EpeverProfilePref = 'auto' | 'upower' | 'tracer';
export type EpeverWireProto = 'auto' | 'rtu_tcp' | 'modbus_tcp';

export interface EpeverRegisterBatch {
  startAddr: number;
  qty: number;
}

export interface EpeverReading {
  timestampMs: number;
  pvVoltage: number | null;
  pvCurrent: number | null;
  pvPower: number | null;
  gridVoltage: number | null;
  gridCurrent: number | null;
  gridPower: number | null;
  loadVoltage: number | null;
  loadCurrent: number | null;
  loadPower: number | null;
  batteryVoltage: number | null;
  batteryCurrent: number | null;
  batteryPower: number | null;
  batterySocPct: number | null;
  batteryTempC: number | null;
  inverterTempC: number | null;
  todayGenKwh: number | null;
  totalGenKwh: number | null;
  todayConsumedKwh: number | null;
  totalConsumedKwh: number | null;
  chargingStage: string;
  profile: string;
  slaveId: number;
  transport: string;
  wireProto: string;
  rawHex: string;
}

export type ModbusParseResult =
  | { kind: 'ok'; slaveId: number; registers: number[]; consumed: number; raw: Uint8Array }
  | { kind: 'exception'; slaveId: number; code: number; consumed: number }
  | { kind: 'incomplete' };

export const EPEVER_STORAGE_KEY = 'jk_epever_cfg_v1';

/** Magic 4-byte wake/init command for EPEVER WiFi 2.4G RJ45-D sticks */
export const WIFI_WAKE_MAGIC = new Uint8Array(new ArrayBuffer(4));
WIFI_WAKE_MAGIC.set([0x20, 0x02, 0x00, 0x00]);

export const UPOWER_BATCHES: EpeverRegisterBatch[] = [
  { startAddr: 0x3500, qty: 4 },
  { startAddr: 0x3512, qty: 1 },
  { startAddr: 0x3521, qty: 2 },
  { startAddr: 0x3533, qty: 1 },
  { startAddr: 0x331a, qty: 1 },
  { startAddr: 0x3100, qty: 4 },
  { startAddr: 0x311a, qty: 1 },
  { startAddr: 0x3201, qty: 1 },
  { startAddr: 0x3300, qty: 6 },
  { startAddr: 0x330a, qty: 4 },
  { startAddr: 0x3312, qty: 2 },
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

export function parseRtuResponse(buf: number[], expectedSlave?: number): ModbusParseResult {
  while (buf.length >= 5) {
    const slave = buf[0] & 0xff;
    const fc = buf[1] & 0xff;
    if (expectedSlave !== undefined && slave !== expectedSlave) {
      buf.shift();
      continue;
    }
    if (fc === 0x84) {
      const frame = new Uint8Array(buf.slice(0, 5));
      const gotCrc = (frame[3] & 0xff) | ((frame[4] & 0xff) << 8);
      if (gotCrc === crc16Modbus(frame, 3)) {
        buf.splice(0, 5);
        return { kind: 'exception', slaveId: slave, code: frame[2] & 0xff, consumed: 5 };
      }
      buf.shift();
      continue;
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
    if (fc === 0x84 && totalLen >= 9) {
      buf.splice(0, totalLen);
      return { kind: 'exception', slaveId: slave, code: frame[8] & 0xff, consumed: totalLen };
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

function decodeStage(statusReg: number | null): string {
  if (statusReg === null) return 'Standby';
  const bits = (statusReg >>> 2) & 0x03;
  if (bits === 1) return 'Float';
  if (bits === 2) return 'Boost';
  if (bits === 3) return 'Equalize';
  return (statusReg & 0x01) !== 0 ? 'Running' : 'Standby';
}

export function decodeEpeverRegisters(
  regs: Map<number, number>,
  profile: 'upower' | 'tracer',
  slaveId: number,
  transport: string,
  wireProto: string,
  rawHex: string,
): EpeverReading {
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

  const todayConsumedKwh = u32Lwf(regs, 0x3304) !== null ? u32Lwf(regs, 0x3304)! / 100 : null;
  const totalConsumedKwh = u32Lwf(regs, 0x330a) !== null ? u32Lwf(regs, 0x330a)! / 100 : null;
  const todayGenKwh = u32Lwf(regs, 0x330c) !== null ? u32Lwf(regs, 0x330c)! / 100 : null;
  const totalGenKwh = u32Lwf(regs, 0x3312) !== null ? u32Lwf(regs, 0x3312)! / 100 : null;
  const chargingStage = decodeStage(u16(regs, 0x3201));

  if (profile === 'upower') {
    const gridV = u16(regs, 0x3500) !== null ? u16(regs, 0x3500)! / 100 : null;
    const gridA = u16(regs, 0x3501) !== null ? u16(regs, 0x3501)! / 100 : null;
    const gridW =
      u32Lwf(regs, 0x3502) !== null
        ? u32Lwf(regs, 0x3502)! / 100
        : gridV !== null && gridA !== null
          ? gridV * gridA
          : null;
    const loadV = u16(regs, 0x3521) !== null ? u16(regs, 0x3521)! / 100 : null;
    const loadA = u16(regs, 0x3522) !== null ? u16(regs, 0x3522)! / 100 : null;
    const loadW = loadV !== null && loadA !== null ? loadV * loadA : null;
    const batTemp = s16(regs, 0x3512) !== null ? s16(regs, 0x3512)! / 100 : null;
    const invTemp = s16(regs, 0x3533) !== null ? s16(regs, 0x3533)! / 100 : null;

    return {
      timestampMs: Date.now(),
      pvVoltage: pvV,
      pvCurrent: pvA,
      pvPower: pvW,
      gridVoltage: gridV,
      gridCurrent: gridA,
      gridPower: gridW,
      loadVoltage: loadV,
      loadCurrent: loadA,
      loadPower: loadW,
      batteryVoltage: batV,
      batteryCurrent: batA,
      batteryPower: batW,
      batterySocPct,
      batteryTempC: batTemp,
      inverterTempC: invTemp,
      todayGenKwh,
      totalGenKwh,
      todayConsumedKwh,
      totalConsumedKwh,
      chargingStage,
      profile: 'UPower-Hi',
      slaveId,
      transport,
      wireProto,
      rawHex,
    };
  }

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
    gridVoltage: null,
    gridCurrent: null,
    gridPower: null,
    loadVoltage: loadV,
    loadCurrent: loadA,
    loadPower: loadW,
    batteryVoltage: batV,
    batteryCurrent: batA,
    batteryPower: batW,
    batterySocPct,
    batteryTempC: batTemp,
    inverterTempC: devTemp,
    todayGenKwh,
    totalGenKwh,
    todayConsumedKwh,
    totalConsumedKwh,
    chargingStage,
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
