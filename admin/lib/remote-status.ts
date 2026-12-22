import type { Device } from "./types";
import { isConnectionOnline } from "./device-presence";

const views = {
  HOME: "Beranda kiosk", BACKGROUND: "Di latar belakang", SETUP: "Setup",
  SUPPORT: "Dukungan", DIAGNOSTICS: "Diagnostik", MAINTENANCE: "Pemeliharaan",
};

export function captureTierLabel(tier?: NonNullable<Device["remoteReadiness"]>["captureTier"]) {
  switch (tier) {
    case "PRIVILEGED_ROOT":
      return "Tier 1 · Root tanpa popup";
    case "PRIVILEGED_SYSTEM":
      return "Tier 1 · Sistem tanpa popup";
    case "AUTO_CONSENT":
      return "Tier 2 · Otomatis (Device Owner + Aksesibilitas)";
    case "ANDROID_CONSENT":
      return "Standar · Persetujuan Android";
    default:
      return "Belum dilaporkan";
  }
}

export function remoteStatus(device: Device) {
  const r = device.remoteReadiness;
  const view = r?.hostView ? views[r.hostView] : undefined;
  const host = !isConnectionOnline(device) ? "Offline" : view ?? "Belum dilaporkan";
  const isTier1 = r?.captureTier === "PRIVILEGED_ROOT" || r?.captureTier === "PRIVILEGED_SYSTEM";
  const isTier2 = r?.captureTier === "AUTO_CONSENT";
  const touch = !r ? "Belum diketahui" : isTier1 ? "Input sistem penuh (Tier 1)" : !r.touchEnabled ? "Belum diizinkan" :
    r.touchReady === true ? "Tersambung" : r.touchReady === false ? "Layanan terputus" : "Izin aktif";
  const poll = r?.pollAgeSeconds;
  const monitor = !r?.monitorRunning ? "Tidak aktif" : r.sharing ? "Sesi berlangsung" :
    poll == null ? "Belum terverifikasi" : poll <= 15 ? "Tersambung" : "Periksa koneksi";
  const screen = !isConnectionOnline(device) ? "Perangkat offline. Data terakhir dapat berubah." :
    !r ? "Menunggu laporan kesiapan dari Android." :
    r.deviceLocked ? "Android terkunci. Perlu dibuka di perangkat." :
    r.sharing ? "Perangkat melaporkan sesi berbagi layar." :
    !r.monitorRunning ? "Pemantau belum aktif. Buka kembali VendGuard jika Android menghentikannya." :
    poll == null ? "Pemantau belum terverifikasi. Tunggu laporan perangkat." :
    poll > 15 ? "Pemantau belum berhasil memeriksa permintaan terbaru." :
    isTier1 ? "Pemantau tersambung (Tier 1)." :
    r.screenInteractive === false ? "Layar mati. Berbagi layar belum tersedia." :
    !r.notificationsEnabled || r.sessionNotifications === false ? "Notifikasi sesi diblokir di Android." :
    r.requestNotifications === false ? "Notifikasi permintaan diblokir. Buka kiosk untuk menerima permintaan." :
    isTier2 ? "Pemantau tersambung (Tier 2)." :
    "Sesi baru perlu persetujuan Android.";
  return { host, monitor, touch, screen, tier: captureTierLabel(r?.captureTier) };
}

export function uptime(seconds?: number) {
  if (seconds == null) return "Belum diketahui";
  if (seconds < 60) return seconds + " detik";
  const hours = Math.floor(seconds / 3600);
  return (hours ? hours + " jam " : "") + Math.floor(seconds / 60) % 60 + " menit";
}
