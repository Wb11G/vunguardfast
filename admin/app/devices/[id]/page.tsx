"use client";

import { PageHeader } from "@/components/molecules/PageHeader";
import { ConfirmDialog } from "@/components/molecules/ConfirmDialog";
import { remoteStatus, uptime } from "@/lib/remote-status";
import { storageChipLabel, storagePreEolStatus, storageSourceLabel, storageWearBracket } from "@/lib/storage-health";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { pilotHref } from "@/lib/design-pilot";
import { useDesignPilot } from "@/components/useDesignPilot";
import { AdminShell } from "@/components/AdminShell";
import { MetricBar } from "@/components/MetricBar";
import { ScreenSession } from "@/components/ScreenSession";
import { useSession } from "@/components/useSession";
import { api, formatBytes, relativeTime } from "@/lib/api";
import type { Device, DeviceAction } from "@/lib/types";
import { HardwareCheckupPanel } from "@/components/organisms/HardwareCheckupPanel";
import { VendingMachinePanel } from "@/components/organisms/VendingMachinePanel";
import { checkupLabel } from "@/lib/hardware-checkup";
import { batteryDisplay, cpuTemperatureDisplay, cpuTemperatureSource } from "@/lib/telemetry";
import { useLivePresence } from "@/components/useLivePresence";
import { isConnectionOnline, withDevicePresence } from "@/lib/device-presence";

type RecoveryCode = { code: string; expiresAt: string };

export default function DevicePage() {
  const { id } = useParams<{ id: string }>();
  const router = useRouter();
  const { user, loading } = useSession();
  const presence = useLivePresence(Boolean(user));
  const { active } = useDesignPilot();
  const [section, setSection] = useState("overview");
  const [device, setDevice] = useState<Device | null>(null);
  const [sharing, setSharing] = useState(false);
  const [message, setMessage] = useState("");
  const [recoveryCode, setRecoveryCode] = useState<RecoveryCode | null>(null);
  const [recoveryBusy, setRecoveryBusy] = useState(false);
  const [healthBusy, setHealthBusy] = useState(false);
  const [deleteBusy, setDeleteBusy] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [deleteError, setDeleteError] = useState("");
  const [typeBusy, setTypeBusy] = useState(false);
  const requestSequence = useRef(0);
  useEffect(() => {
    if (window.location.hash === "#telemetri") setSection("metrics");
  }, [id]);
  const load = useCallback(async () => {
    const sequence = ++requestSequence.current;
    try {
      const next = await api<Device>(`/devices/${id}`);
      if (sequence === requestSequence.current) {
        setDevice(next);
        setMessage("");
      }
    } catch (error) {
      if (sequence === requestSequence.current) {
        setMessage(error instanceof Error ? error.message : "Perangkat tidak dapat dimuat.");
      }
    }
  }, [id]);
  const pending = device?.lastAction?.status === "PENDING" || device?.lastAction?.status === "DELIVERED";
  useEffect(() => {
    if (!user) return;
    let active = true;
    let timer = 0;
    async function poll() {
      await load();
      if (active) timer = window.setTimeout(poll, pending ? 1_000 : 5_000);
    }
    void poll();
    return () => {
      active = false;
      requestSequence.current++;
      window.clearTimeout(timer);
    };
  }, [load, pending, user]);

  function actionQueued(action: DeviceAction) {
    requestSequence.current++;
    setDevice((current) => current?.id === id ? { ...current, lastAction: action } : current);
  }

  async function beginRecovery() {
    if (!device || recoveryBusy) return;
    setRecoveryBusy(true);
    setRecoveryCode(null);
    try {
      const result = await api<RecoveryCode>(`/devices/${device.id}/recovery-code`, { method: "POST", body: "{}" });
      setRecoveryCode(result);
      await load();
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Kode pemulihan gagal dibuat.");
    } finally { setRecoveryBusy(false); }
  }

  async function refreshHealth() {
    if (!device || healthBusy || !device.online || !device.allowedActions.includes("REFRESH_STATUS")) return;
    setHealthBusy(true);
    setMessage("");
    try {
      const action = await api<DeviceAction>(`/devices/${device.id}/actions`, {
        method: "POST",
        body: JSON.stringify({ type: "REFRESH_STATUS" }),
      });
      actionQueued(action);
      setMessage("Permintaan pemeriksaan kesehatan perangkat dan eMMC dikirim.");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Permintaan cek kesehatan gagal dikirim.");
    } finally { setHealthBusy(false); }
  }

  async function deleteDevice() {
    if (!device || device.id !== id || device.online || deleteBusy || user?.role !== "ADMIN") return;
    setConfirmDelete(false);
    setDeleteBusy(true);
    setDeleteError("");
    try {
      await api<void>(`/devices/${id}`, { method: "DELETE" });
      router.replace(active ? pilotHref("/") : "/");
    } catch (error) {
      setDeleteError(error instanceof Error ? error.message : "Perangkat gagal dihapus.");
      setDeleteBusy(false);
    }
  }

  async function changeType(value: string) {
    if (!device || user?.role !== "ADMIN" || typeBusy || (value !== "KIOSK" && value !== "VENDING")) return;
    setTypeBusy(true);
    setDeleteError("");
    try {
      await api<void>(`/devices/${id}/type`, { method: "POST", body: JSON.stringify({ deviceType: value }) });
      await load();
    } catch (error) {
      setDeleteError(error instanceof Error ? error.message : "Tipe perangkat gagal disimpan.");
    } finally { setTypeBusy(false); }
  }

  if (loading || !user) return <div className="centerMessage">Memuat perangkat…</div>;
  if (!device || device.id !== id) return <AdminShell user={user}><div className="centerMessage">{message || "Memuat…"}</div></AdminShell>;
  const metric = device.telemetry;
  const readiness = device.remoteReadiness;
  const displayDevice = withDevicePresence(device, presence);
  const connectionOnline = isConnectionOnline(displayDevice);
  const remote = remoteStatus(displayDevice);
  const canOperate = user.role !== "VIEWER";
  return (
    <AdminShell user={user}>
      <Link className="backLink" href={active ? pilotHref("/") : "/"}>← Kembali ke armada</Link>
      <PageHeader className="pageHeader deviceHeader">
        <div><h1>{device.name}</h1><p>{device.locationId ? device.storeName + " · " + device.locationName :
          <>Belum ditempatkan {user.role === "ADMIN" && !device.recoveryPending && <Link className="textLink" href={"/setup#unit-" + device.id}>Tentukan lokasi</Link>}</>}</p></div>
        <span className={connectionOnline ? "status online" : "status offline"} role="status">{connectionOnline ? "Online" : "Offline"}</span>
        <span className="beat">Heartbeat {relativeTime(device.lastSeen)}</span>
        <button className="secondaryButton" onClick={load}>Segarkan</button>
        {user.role === "ADMIN" ? (
          <fieldset className="device-type-picker" disabled={typeBusy}>
            <legend>Tipe perangkat</legend>
            <div className="device-type-options">
              <label>
                <input type="radio" name="device-type" value="KIOSK" checked={device.deviceType === "KIOSK"} onChange={() => void changeType("KIOSK")} />
                <span><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true"><rect x="5" y="3" width="14" height="15" rx="2"/><path d="M12 18v3M8 21h8M8 6h8v8H8z"/></svg>Kiosk</span>
              </label>
              <label>
                <input type="radio" name="device-type" value="VENDING" checked={device.deviceType === "VENDING"} onChange={() => void changeType("VENDING")} />
                <span><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true"><rect x="6" y="3" width="12" height="18" rx="2"/><path d="M8 6h7v10H8zM8 10h7M8 13h7M9 18h6"/></svg>Vending</span>
              </label>
            </div>
            {typeBusy ? <small role="status">Menyimpan…</small> : (device.deviceType !== "KIOSK" && device.deviceType !== "VENDING") && <small>Belum ditentukan</small>}
          </fieldset>
        ) : <span>{device.deviceType === "KIOSK" ? "Kiosk" : device.deviceType === "VENDING" ? "Vending" : "Belum ditentukan"}</span>}
        {user.role === "ADMIN" && !device.online && (
          <button className="dangerButton" disabled={deleteBusy} onClick={() => setConfirmDelete(true)}>
            {deleteBusy ? "Menghapus…" : "Hapus perangkat"}
          </button>
        )}
      </PageHeader>
      {confirmDelete && <ConfirmDialog title={`Hapus perangkat “${device.name}”?`} description={device.online ? "Perangkat kembali online. Penghapusan tidak tersedia." : "Perangkat akan dihapus permanen beserta riwayat telemetri dan aksi. Perangkat harus didaftarkan ulang jika ingin digunakan kembali."} confirmLabel="Hapus perangkat" disabled={device.online || deleteBusy} onCancel={() => setConfirmDelete(false)} onConfirm={() => void deleteDevice()} />}
      {deleteError && <p className="errorBanner" role="alert">{deleteError}</p>}
      <nav className="deviceSections" aria-label="Bagian perangkat">
        {[
          ["overview","Ringkasan"],
          ...(device.deviceType === "VENDING" ? [["vending","Vending & Jalur"]] : []),
          ["remote","Remote layar"],
          ["metrics","Telemetri"],
        ].map(([key,label]) =>
          <button key={key} aria-pressed={section === key} onClick={() => setSection(key)}>
            {label}{key === "remote" && sharing ? " • Sesi terbuka" : ""}
            {key === "vending" && (device.machineTelemetry?.redSlots ?? 0) > 0 ? ` • ${device.machineTelemetry?.redSlots} merah` : ""}
          </button>)}
      </nav>
      {message && <p className="infoBanner">{message}</p>}
      {section === "overview" && user.role === "ADMIN" && !device.online && (
        <section className="panel">
          <h2>Pemulihan setelah aplikasi dihapus</h2>
          <p>Perangkat tetap tercatat sebagai offline. Buat kode sekali pakai untuk mendaftarkan instalasi baru dengan identitas mesin yang sama.</p>
          {device.recoveryPending && <p>Instalasi lama sudah diblokir. Kode pemulihan berlaku 30 menit.</p>}
          <button className="secondaryButton" disabled={recoveryBusy} onClick={beginRecovery}>{recoveryBusy ? "Membuat kode…" : "Buat kode instal ulang (30 menit)"}</button>
          {recoveryCode && <div className="infoBanner" role="status"><strong>Kode sekali pakai: {recoveryCode.code}</strong><br/>Masukkan pada aplikasi VendGuard yang baru dipasang. Kode hanya ditampilkan sekarang dan berlaku sampai {new Date(recoveryCode.expiresAt).toLocaleTimeString("id-ID")}.</div>}
        </section>
      )}
      <section className="detailGrid">
        <div className="fullWidth" hidden={section !== "remote"}>
          <ScreenSession key={id} onSharingChange={setSharing} device={displayDevice} canOperate={canOperate} actionQueued={actionQueued} pilot={active} />
        </div>
        {section === "vending" && device.deviceType === "VENDING" && (
          <div className="fullWidth">
            <VendingMachinePanel device={displayDevice} canOperate={canOperate} onCommandSent={load} />
          </div>
        )}
        {section === "overview" && <>
        <article className="panel">
          <h2>Kesiapan setelah boot</h2>
          <p>{remote.screen}</p>
          {readiness && <>
            <p>Data terakhir {relativeTime(device.lastSeen)}</p>
            <dl className="facts">
              <div><dt>Aplikasi</dt><dd>{remote.host}</dd></div>
              <div><dt>Waktu sejak boot</dt><dd>{uptime(readiness.uptimeSeconds)}</dd></div>
              <div><dt>Beranda Android</dt><dd>{readiness.homeSelected == null ? "Belum diketahui" : readiness.homeSelected ? "Kiosk ini" : "Aplikasi lain"}</dd></div>
              <div><dt>Pengelolaan</dt><dd>{readiness.deviceOwner ? "Device Owner" : "Standar"} · API {readiness.apiLevel}</dd></div>
              <div><dt>Akses root</dt><dd>{readiness.hasRoot ? "Aktif" : "Belum diketahui"}</dd></div>
              <div><dt>Jalur layar</dt><dd>{remote.tier}</dd></div>
              <div><dt>Pemantau</dt><dd>{remote.monitor}</dd></div>
              <div><dt>Notifikasi permintaan</dt><dd>{!readiness.notificationsEnabled || readiness.requestNotifications === false ? "Diblokir" : readiness.requestNotifications ? "Aktif" : "Kanal belum diperiksa"}</dd></div>
              <div><dt>Kendali sentuh</dt><dd>{remote.touch}</dd></div>
              <div><dt>Pengecualian baterai</dt><dd>{readiness.batteryExempt ? "Aktif" : "Tidak aktif"}</dd></div>
            </dl>
          </>}
          {canOperate && <button type="button" className="secondaryButton" onClick={() => setSection("remote")}>Buka aksi dan layar</button>}
        </article>
        <article className="panel">
          <h2>Kondisi perangkat</h2>
          <MetricBar label="RAM bebas" value={metric?.memoryFreeBytes} total={metric?.memoryTotalBytes} />
          <MetricBar label="Penyimpanan bebas" value={metric?.storageFreeBytes} total={metric?.storageTotalBytes} />
          <dl className="facts">
            <div><dt>RAM bebas</dt><dd>{formatBytes(metric?.memoryFreeBytes)}</dd></div>
            <div><dt>Penyimpanan bebas</dt><dd>{formatBytes(metric?.storageFreeBytes)}</dd></div>
            <div><dt>Baterai</dt><dd>{batteryDisplay(metric)}</dd></div>
            <div><dt>Suhu CPU/SoC</dt><dd>{cpuTemperatureDisplay(metric)}</dd></div>
            <div><dt>Sumber suhu</dt><dd>{cpuTemperatureSource(metric)}</dd></div>
            <div><dt>Heartbeat</dt><dd>{relativeTime(device.lastSeen)}</dd></div>
            <div><dt>Model</dt><dd>{device.model || "–"}</dd></div>
            <div><dt>Android</dt><dd>{device.androidVersion || "–"}</dd></div>
            <div><dt>SDK</dt><dd>{device.sdkVersion || "–"}</dd></div>
            <div><dt>Tes perangkat</dt><dd>{checkupLabel(device.hardwareCheckup)}</dd><button className="secondaryButton" onClick={() => setSection("metrics")}>Lihat hasil tes</button></div>
          </dl>
        </article>
        </>}
        {section === "metrics" && <>
        <HardwareCheckupPanel report={device.hardwareCheckup} />
        <article className="panel">
          <h2>Kesehatan penyimpanan ({storageChipLabel(device.storageDiagnostic)})</h2>
          <Link className="textLink" href="/storage">Penyimpanan seluruh armada</Link>
          <dl className="facts">
            <div><dt>Tipe chip</dt><dd>{storageChipLabel(device.storageDiagnostic)}</dd></div>
            <div><dt>Umur terpakai A (JEDEC)</dt><dd>{storageWearBracket(device.storageDiagnostic?.lifeTimeAUsedPercent, device.storageDiagnostic?.detail)}</dd></div>
            <div><dt>Umur terpakai B (JEDEC)</dt><dd>{storageWearBracket(device.storageDiagnostic?.lifeTimeBUsedPercent, device.storageDiagnostic?.detail)}</dd></div>
            <div><dt>Pre-EOL</dt><dd>{storagePreEolStatus(device.storageDiagnostic).detailLabel}</dd></div>
            <div><dt>Sumber</dt><dd>{storageSourceLabel(device.storageDiagnostic)}</dd></div>
            <div><dt>Pemeriksaan</dt><dd>{device.storageDiagnostic ? relativeTime(device.storageDiagnostic.checkedAt) : "Belum pernah"}</dd></div>
          </dl>
          {canOperate && device.allowedActions.includes("REFRESH_STATUS") && (
            <button type="button" className="secondaryButton" disabled={!device.online || healthBusy || pending} onClick={refreshHealth}>
              {healthBusy || pending ? "Memeriksa…" : "Cek kesehatan sekarang"}
            </button>
          )}
          <p>{device.storageDiagnostic?.detail || "Pita umur eMMC/UFS mengikuti standar JEDEC 10%. Tanda “–” berarti kernel/OEM tidak menyediakan atribut sysfs."}</p>
        </article>
        {device.deviceType === "VENDING" && <article className="panel">
          <h2>Sensor &amp; jalur vending</h2>
          <dl className="facts">
            <div><dt>Suhu kulkas</dt><dd className={(device.machineTelemetry?.temperatureC ?? 0) >= 23 ? "warn" : ""}>{device.machineTelemetry?.temperatureC !== undefined ? `${device.machineTelemetry.temperatureC.toFixed(1)} °C${device.machineTelemetry.temperatureC >= 23 ? " (Panas · tidak dingin)" : " (Normal)"}` : device.machineTelemetry?.temperatureDisplay || "–"}</dd></div>
            <div><dt>Pintu</dt><dd>{device.machineTelemetry?.doorStatus === "OPEN" ? "Terbuka" : device.machineTelemetry?.doorStatus === "CLOSED" ? "Tertutup" : "–"}</dd></div>
            <div><dt>Indikator jalur</dt><dd>Hijau {device.machineTelemetry?.greenSlots ?? 0} · Kuning {device.machineTelemetry?.yellowSlots ?? 0} · Merah {device.machineTelemetry?.redSlots ?? 0}</dd></div>
            <div><dt>Diperbarui</dt><dd>{device.machineTelemetry ? relativeTime(device.machineTelemetry.recordedAt) : "–"}</dd></div>
          </dl>
          <button type="button" className="secondaryButton" onClick={() => setSection("vending")}>
            Buka Peta Mesin &amp; Kontrol Jalur
          </button>
        </article>}
        <article className="panel">
          <h2>Kamera mesin</h2>
          <p>Video kamera belum tersedia. Untuk melihat tampilan Android, buka Remote layar.</p>
        </article>
        </>}
      </section>
    </AdminShell>
  );
}

