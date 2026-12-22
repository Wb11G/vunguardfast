import type { StorageDiagnostic } from "./types";

export function storageChipLabel(diagnostic?: StorageDiagnostic): string {
  const detail = diagnostic?.detail?.trim();
  if (!detail) return "eMMC / UFS";
  const head = detail.split(" · ")[0]?.trim() ?? "";
  if (head.startsWith("UFS") || head === "eMMC") return head;
  return "eMMC / UFS";
}

export function storageWearBracket(value?: number, detail?: string): string {
  if (value === undefined || value === null) return "–";
  const exceeded = detail?.toLowerCase().includes("0x0b") ?? false;
  if (exceeded && value === 100) return ">100% terpakai";
  if (value === 0) return "0% terpakai";
  return `${Math.max(0, value - 10)}–${value}% terpakai`;
}

export function storageSourceLabel(diagnostic?: StorageDiagnostic): string {
  if (!diagnostic) return "Belum diperiksa";
  switch (diagnostic.source) {
    case "SYSFS_ROOT":
      return "sysfs (root)";
    case "SYSFS_USER":
      return "sysfs (akses sistem)";
    default:
      return "Tidak tersedia";
  }
}

export function storagePreEolStatus(diagnostic?: StorageDiagnostic): {
  label: string;
  detailLabel: string;
  tone: "normal" | "warning" | "critical" | "neutral";
} {
  if (!diagnostic) return { label: "Belum diperiksa", detailLabel: "Belum pernah", tone: "neutral" };
  if (diagnostic.source === "UNAVAILABLE") return { label: "Tidak tersedia", detailLabel: "Tidak tersedia", tone: "neutral" };
  switch (diagnostic.preEolInfo) {
    case 3:
      return { label: "Kritis", detailLabel: "Kritis (≥90% cadangan terpakai)", tone: "critical" };
    case 2:
      return { label: "Perhatian", detailLabel: "Perhatian (≥80% cadangan terpakai)", tone: "warning" };
    case 1:
      return { label: "Normal", detailLabel: "Normal (<80% cadangan terpakai)", tone: "normal" };
    default:
      return { label: "Pre-EOL kosong", detailLabel: "–", tone: "neutral" };
  }
}
