import type { CheckupStatus, HardwareCheckup } from "./types";

const tests = [
  ["DISPLAY", "LCD / warna layar"], ["TOUCH", "Touchscreen"], ["MULTI_TOUCH", "Multi-touch"],
  ["SPEAKER", "Speaker"], ["EARPIECE", "Earpiece"], ["VIBRATION", "Getaran"], ["FLASHLIGHT", "Senter"],
  ["VOLUME_KEYS", "Tombol volume"], ["PROXIMITY", "Sensor proximity"], ["LIGHT", "Sensor cahaya"],
  ["MOTION", "Accelerometer"], ["GYROSCOPE", "Gyroscope"], ["CHARGING", "Pengisian daya"],
  ["HEADPHONES", "Headphone"], ["CAMERA_BACK", "Kamera belakang"], ["CAMERA_FRONT", "Kamera depan"],
  ["WIFI", "Wi-Fi"], ["BLUETOOTH", "Bluetooth"], ["GPS", "GPS / lokasi"], ["BATTERY_DRAIN", "Baterai 10 menit"],
] as const;

export const checkupStatusLabels: Record<CheckupStatus, string> = {
  NOT_RUN: "Belum dites", PASSED: "Lulus", FAILED: "Gagal", DETECTED: "Terdeteksi",
  SKIPPED: "Dilewati", UNAVAILABLE: "Tidak tersedia",
};

export function checkupRows(report?: HardwareCheckup) {
  const results = new Map(report?.results.map(entry => [entry.test, entry]));
  return tests.map(([test, label]) => ({
    test, label, status: results.get(test)?.status ?? "NOT_RUN" as CheckupStatus,
    detail: results.get(test)?.detail,
  }));
}

export function checkupSummary(report?: HardwareCheckup) {
  const counts: Record<CheckupStatus, number> = { NOT_RUN: 0, PASSED: 0, FAILED: 0, DETECTED: 0, SKIPPED: 0, UNAVAILABLE: 0 };
  for (const row of checkupRows(report)) counts[row.status]++;
  const tested = counts.PASSED + counts.FAILED + counts.DETECTED;
  const label = tested === 0 ? "Belum dites" : counts.NOT_RUN ? "Sudah dites (sebagian)" : "Sudah dites";
  return { counts, tested, label };
}

export function checkupLabel(report?: HardwareCheckup) {
  const { counts, tested, label } = checkupSummary(report);
  return tested ? `${label} · ${counts.PASSED} lulus · ${counts.FAILED} gagal${counts.DETECTED ? ` · ${counts.DETECTED} terdeteksi` : ""}` : label;
}
