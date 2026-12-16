"use client";

import { remoteStatus, uptime } from "@/lib/remote-status";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { pilotHref } from "@/lib/design-pilot";
import { useDesignPilot } from "@/components/useDesignPilot";
import { AdminShell } from "@/components/AdminShell";
import { MetricBar } from "@/components/MetricBar";
import { ScreenSession } from "@/components/ScreenSession";
import { useSession } from "@/components/useSession";
import { api, formatBytes, relativeTime } from "@/lib/api";
import type { Device, DeviceAction } from "@/lib/types";

type RecoveryCode = { code: string; expiresAt: string };

export default function DevicePage() {
  const { id } = useParams<{ id: string }>();
  const { user, loading } = useSession();
  const { active } = useDesignPilot();
  const [section, setSection] = useState("overview");
  const [device, setDevice] = useState<Device | null>(null);
  const [sharing, setSharing] = useState(false);
  const [message, setMessage] = useState("");
  const [recoveryCode, setRecoveryCode] = useState<RecoveryCode | null>(null);
  const [recoveryBusy, setRecoveryBusy] = useState(false);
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

  if (loading || !user) return <div className="centerMessage">Memuat perangkat…</div>;
  if (!device || device.id !== id) return <AdminShell user={user}><div className="centerMessage">{message || "Memuat…"}</div></AdminShell>;
  const metric = device.telemetry;
  const readiness = device.remoteReadiness;
  const remote = remoteStatus(device);
  const canOperate = user.role !== "VIEWER";
  return (
    <AdminShell user={user}>
      <Link className="backLink" href={active ? pilotHref("/") : "/"}>← Kembali ke armada</Link>
      <header className="pageHeader deviceHeader">
        <div><h1>{device.name}</h1><p>{device.locationId ? device.storeName + " · " + device.locationName :
          <>Belum ditempatkan {user.role === "ADMIN" && !device.recoveryPending && <Link className="textLink" href={"/setup#unit-" + device.id}>Tentukan lokasi</Link>}</>}</p></div>
        <span className={device.online ? "status online" : "status offline"}>{device.online ? "Online" : "Offline"}</span>
        <span className="beat">Heartbeat {relativeTime(device.lastSeen)}</span>
        <button className="secondaryButton" onClick={load}>Segarkan</button>
      </header>
      <nav className="deviceSections" aria-label="Bagian perangkat">
        {[["overview","Ringkasan"],["remote","Remote layar"],["metrics","Telemetri"]].map(([key,label]) =>
          <button key={key} aria-pressed={section === key} onClick={() => setSection(key)}>
            {label}{key === "remote" && sharing ? " • Sesi terbuka" : ""}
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
          <ScreenSession key={id} onSharingChange={setSharing} device={device} canOperate={canOperate} actionQueued={actionQueued} pilot={active} />
        </div>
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
            <div><dt>Baterai</dt><dd>{metric?.batteryLevelPercent ?? "–"}{metric?.batteryLevelPercent !== undefined && "%"}</dd></div>
            <div><dt>Suhu baterai</dt><dd>{metric?.batteryTemperatureC?.toFixed(1) ?? "–"}{metric?.batteryTemperatureC !== undefined && "°C"}</dd></div>
            <div><dt>Heartbeat</dt><dd>{relativeTime(device.lastSeen)}</dd></div>
            <div><dt>Model</dt><dd>{device.model || "–"}</dd></div>
            <div><dt>Android</dt><dd>{device.androidVersion || "–"}</dd></div>
            <div><dt>SDK</dt><dd>{device.sdkVersion || "–"}</dd></div>
          </dl>
        </article>
        </>}
        {section === "metrics" && <>
        <article className="panel">
          <h2>Kesehatan eMMC</h2>
          <Link className="textLink" href="/storage">Penyimpanan seluruh armada</Link>
          <dl className="facts">
            <div><dt>Life time A (kisaran)</dt><dd>{device.storageDiagnostic?.lifeTimeAUsedPercent === undefined ? "–" : `≈ ${device.storageDiagnostic.lifeTimeAUsedPercent}% terpakai`}</dd></div>
            <div><dt>Life time B (kisaran)</dt><dd>{device.storageDiagnostic?.lifeTimeBUsedPercent === undefined ? "–" : `≈ ${device.storageDiagnostic.lifeTimeBUsedPercent}% terpakai`}</dd></div>
            <div><dt>Pre-EOL</dt><dd>{device.storageDiagnostic?.preEolInfo === 1 ? "Normal" : device.storageDiagnostic?.preEolInfo === 2 ? "Perhatian" : device.storageDiagnostic?.preEolInfo === 3 ? "Kritis" : "–"}</dd></div>
            <div><dt>Sumber</dt><dd>{device.storageDiagnostic?.source === "SYSFS_ROOT" ? "sysfs (root)" : device.storageDiagnostic?.source === "SYSFS_USER" ? "sysfs (akses sistem)" : "Tidak tersedia"}</dd></div>
            <div><dt>Pemeriksaan</dt><dd>{device.storageDiagnostic ? relativeTime(device.storageDiagnostic.checkedAt) : "Belum pernah"}</dd></div>
          </dl>
          <p>Life time eMMC adalah kisaran standar, bukan angka wear presisi. Tanda “–” berarti Android/OEM tidak menyediakan data.</p>
        </article>
        <article className="panel">
          <h2>Sensor vending</h2>
          <dl className="facts">
            <div><dt>Suhu dari aplikasi mesin</dt><dd>{device.machineTelemetry?.temperatureDisplay || "–"}</dd></div>
            <div><dt>Pintu</dt><dd>{device.machineTelemetry?.doorStatus === "OPEN" ? "Terbuka" : device.machineTelemetry?.doorStatus === "CLOSED" ? "Tertutup" : "–"}</dd></div>
            <div><dt>Sumber</dt><dd>{device.machineTelemetry ? "Callback aplikasi host" : "Belum terhubung"}</dd></div>
            <div><dt>Diperbarui</dt><dd>{device.machineTelemetry ? relativeTime(device.machineTelemetry.recordedAt) : "–"}</dd></div>
          </dl>
          <p>Nilai diteruskan dari callback FASTMART. VendGuard tidak mengirim perintah ke kontroler vending.</p>
        </article>
        <article className="panel">
          <h2>Kamera mesin</h2>
          <p>Video kamera belum tersedia. Untuk melihat tampilan Android, buka Remote layar.</p>
        </article>
        </>}
      </section>
    </AdminShell>
  );
}

