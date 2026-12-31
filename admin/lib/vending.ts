import type { MachineTelemetry, VendingCommandType, VendingSlotHealth, VendingSlotStatus } from "./types";

export const FRIDGE_HOT_THRESHOLD_C = 23;

export function parseFridgeTemperatureC(mt?: MachineTelemetry): number | null {
  if (!mt) return null;
  if (typeof mt.temperatureC === "number" && !Number.isNaN(mt.temperatureC)) {
    return mt.temperatureC;
  }
  if (!mt.temperatureDisplay || /err/i.test(mt.temperatureDisplay)) return null;
  const match = mt.temperatureDisplay.match(/-?\d+(?:[.,]\d+)?/);
  if (!match) return null;
  const parsed = Number(match[0].replace(",", "."));
  return Number.isFinite(parsed) && parsed >= -40 && parsed <= 85 ? parsed : null;
}

export function fridgeTemperatureStatus(mt?: MachineTelemetry): {
  label: string;
  detail: string;
  tone: "good" | "bad" | "muted";
  valueText: string;
  isHot: boolean;
} {
  if (!mt || (!mt.temperatureDisplay && mt.temperatureC === undefined && mt.temperatureSensorOk === undefined)) {
    return {
      label: "Belum ada data",
      detail: "Menunggu data suhu kulkas dari aplikasi Fastmart Box.",
      tone: "muted",
      valueText: "–",
      isHot: false,
    };
  }
  if (mt.temperatureSensorOk === false || (mt.temperatureDisplay && /err/i.test(mt.temperatureDisplay))) {
    return {
      label: "Sensor suhu error",
      detail: "Board TCN melaporkan error sensor suhu kulkas. Periksa kabel NTC/sensor.",
      tone: "bad",
      valueText: mt.temperatureDisplay || "ERR",
      isHot: true,
    };
  }
  const c = parseFridgeTemperatureC(mt);
  if (c === null) {
    return {
      label: "Tercatat",
      detail: "Format suhu dari aplikasi mesin tidak mengandung nilai numerik °C.",
      tone: "muted",
      valueText: mt.temperatureDisplay || "–",
      isHot: false,
    };
  }
  const valueText = `${c.toFixed(1)} °C`;
  if (c >= FRIDGE_HOT_THRESHOLD_C) {
    return {
      label: "Panas · Minuman tidak dingin",
      detail: `Suhu kulkas ${valueText} (≥ ${FRIDGE_HOT_THRESHOLD_C} °C). Periksa kompresor, pintu, atau target pendingin.`,
      tone: "bad",
      valueText,
      isHot: true,
    };
  }
  return {
    label: "Normal · Dingin",
    detail: `Suhu kulkas ${valueText} (di bawah batas normal ${FRIDGE_HOT_THRESHOLD_C} °C).`,
    tone: "good",
    valueText,
    isHot: false,
  };
}

export function slotHealthMeta(health?: VendingSlotHealth): {
  label: string;
  shortLabel: string;
  description: string;
  tone: "good" | "warn" | "bad" | "muted";
} {
  switch (health) {
    case "GREEN":
      return {
        label: "Selalu jatuh",
        shortLabel: "Hijau",
        description: "Semua dispense/uji pada jalur ini selalu berhasil menjatuhkan produk.",
        tone: "good",
      };
    case "YELLOW":
      return {
        label: "Pernah tidak jatuh",
        shortLabel: "Kuning",
        description: "Jalur ini pernah berhasil, tetapi juga pernah gagal jatuh atau melaporkan error.",
        tone: "warn",
      };
    case "RED":
      return {
        label: "Tidak jatuh sama sekali",
        shortLabel: "Merah",
        description: "Jalur ini belum pernah berhasil jatuh dan mencatat kegagalan atau gangguan board/motor.",
        tone: "bad",
      };
    default:
      return {
        label: "Belum ada riwayat",
        shortLabel: "Belum diuji",
        description: "Belum ada catatan transaksi atau uji jalur sejak integrasi aktif.",
        tone: "muted",
      };
  }
}

export function tcnErrorDescription(code?: number, fallback?: string): string {
  if (fallback) return fallback;
  if (code === undefined || code === null) return "Tidak ada error tercatat";
  switch (code) {
    case 0: return "Normal";
    case 1: return "Sensor fotoelektrik aktif tanpa pancaran";
    case 2: return "Sensor fotoelektrik tidak merespons";
    case 3: return "Output sensor terus aktif saat dispense";
    case 4: return "Barang tidak terdeteksi jatuh (drop sensor)";
    case 22: case 23: case 24: case 25: return `Short circuit P-MOS (kode ${code})`;
    case 50: case 51: case 52: case 53: return `Short circuit N-MOS (kode ${code})`;
    case 72: case 73: case 80: case 81: return `Motor korsleting / short (kode ${code})`;
    case 100: case 101: case 102: case 103: return `Motor putus / open circuit (kode ${code})`;
    case 128: return "RAM error / motor timeout";
    case 129: return "Board driver tidak merespons (timeout)";
    case 130: return "Data serial tidak lengkap";
    case 131: return "Checksum komunikasi salah";
    case 132: return "Alamat board salah";
    case 134: case 255: return "Jalur / slot tidak tersedia";
    case 135: return "Kode error di luar rentang";
    case 144: return "Motor berputar tetapi barang tidak jatuh";
    default: return `Error TCN kode ${code}`;
  }
}

export interface CabinetShelf {
  rowLabel: string;
  rowIndex: number;
  slots: VendingSlotStatus[];
}

/**
 * Organizes slots into physical 5-shelf (or 6-shelf if >50) Fastmart vending cabinet rows
 * matching the physical machine layout (10 lanes per shelf by default).
 */
export function buildCabinetShelves(reportedSlots: VendingSlotStatus[] = []): CabinetShelf[] {
  const byNo = new Map<number, VendingSlotStatus>();
  let maxSlot = 50;
  for (const s of reportedSlots) {
    if (s.slotNo >= 1 && s.slotNo <= 300) {
      byNo.set(s.slotNo, s);
      if (s.slotNo > maxSlot) maxSlot = s.slotNo;
    }
  }
  const shelfCount = Math.min(8, Math.max(5, Math.ceil(maxSlot / 10)));
  const shelves: CabinetShelf[] = [];
  for (let r = 0; r < shelfCount; r++) {
    const start = r * 10 + 1;
    const end = start + 9;
    const rowSlots: VendingSlotStatus[] = [];
    for (let slotNo = start; slotNo <= end; slotNo++) {
      rowSlots.push(
        byNo.get(slotNo) ?? {
          slotNo,
          successCount: 0,
          failureCount: 0,
          health: "UNKNOWN",
        },
      );
    }
    shelves.push({
      rowLabel: `Rak ${r + 1}`,
      rowIndex: r + 1,
      slots: rowSlots,
    });
  }
  return shelves;
}

export function vendingCommandLabel(type: VendingCommandType): string {
  switch (type) {
    case "QUERY_ALL_SLOTS": return "Pindai semua jalur (1–60)";
    case "QUERY_SLOT": return "Cek status jalur";
    case "TEST_SLOT": return "Uji jalur (test slot)";
    case "SET_COOLER": return "Atur suhu kulkas";
    case "SET_LED": return "Atur lampu LED";
    case "SET_GLASS_HEATER": return "Atur pemanas kaca";
    case "SYNC_SNAPSHOT": return "Sinkronkan data vending";
  }
}

export function formatExactTime(value?: string): string {
  if (!value) return "Belum pernah";
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return value;
  return new Intl.DateTimeFormat("id-ID", {
    dateStyle: "medium",
    timeStyle: "medium",
  }).format(d);
}
