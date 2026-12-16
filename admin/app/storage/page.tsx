"use client";

import Link from "next/link";
import { useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { useFleetData } from "@/components/useFleetData";
import { useSession } from "@/components/useSession";
import { formatBytes, relativeTime } from "@/lib/api";
import type { Device, StorageDiagnostic } from "@/lib/types";

function health(d?: StorageDiagnostic) {
  if (!d) return { label: "Belum diperiksa", tone: "neutral" };
  if (d.source === "UNAVAILABLE") return { label: "Tidak tersedia", tone: "neutral" };
  switch (d.preEolInfo) {
    case 3: return { label: "Kritis", tone: "critical" };
    case 2: return { label: "Perhatian", tone: "warning" };
    case 1: return { label: "Normal", tone: "normal" };
    default: return { label: "Pre-EOL kosong", tone: "neutral" };
  }
}

function freePercent(device: Device) {
  const t = device.telemetry;
  return t && t.storageTotalBytes > 0 ? t.storageFreeBytes / t.storageTotalBytes * 100 : undefined;
}

function wear(value?: number) {
  return value == null ? "–" : "≈ " + value + "%";
}

function StorageRow({ device }: { device: Device }) {
  const t = device.telemetry;
  const diagnostic = device.storageDiagnostic;
  const status = health(diagnostic);
  const free = freePercent(device);
  const low = free !== undefined && free < 10;
  return <article className="storageRow">
    <div className="storageSite">
      <Link className="machineName" href={"/devices/" + device.id + "#telemetri"}>{device.name}</Link>
      <small>{device.locationId ? device.storeName + " · " + device.locationName : "Belum ditempatkan"}</small>
      <small>{device.online ? "Online" : "Offline"} · {relativeTime(device.lastSeen)}</small>
    </div>
    <div className="capacity">
      <span className="cellLabel">Ruang bebas</span>
      {t && free !== undefined ? <>
        <strong>{formatBytes(t.storageFreeBytes)}</strong> dari {formatBytes(t.storageTotalBytes)}
        <div className="track" aria-hidden="true"><span className={low ? "low" : ""} style={{ width: free + "%" }} /></div>
        <small>{low ? "Hampir penuh · " : ""}{free.toLocaleString("id-ID", { maximumFractionDigits: 1 })}% bebas</small>
      </> : <span>Belum ada data</span>}
    </div>
    <div>
      <span className="cellLabel">Pre-EOL eMMC</span>
      <span className={"healthLabel " + status.tone}>{status.label}</span>
      {diagnostic && <small>{diagnostic.source === "SYSFS_ROOT" ? "Akses root" : diagnostic.source === "SYSFS_USER" ? "Akses sistem" : "Data tidak terbaca"}</small>}
    </div>
    <div>
      <span className="cellLabel">Umur terpakai</span>
      <span>A {wear(diagnostic?.lifeTimeAUsedPercent)}</span>
      <small>B {wear(diagnostic?.lifeTimeBUsedPercent)}</small>
    </div>
    <div className="storageTime">
      <span className="cellLabel">Pemeriksaan eMMC</span>
      {diagnostic ? <time dateTime={diagnostic.checkedAt}>{new Date(diagnostic.checkedAt).toLocaleString("id-ID", { dateStyle: "medium", timeStyle: "short" })}</time> : "–"}
      <Link className="textLink" href={"/devices/" + device.id + "#telemetri"} aria-label={"Telemetri " + device.name}>Telemetri →</Link>
    </div>
  </article>;
}

export default function StoragePage() {
  const { user, loading } = useSession();
  const { devices, loaded, error, reload } = useFleetData(Boolean(user));
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState("all");
  const filters = [
    { id: "all", name: "Semua", match: () => true },
    { id: "alert", name: "Peringatan eMMC", match: (d: Device) => (d.storageDiagnostic?.preEolInfo ?? 0) >= 2 },
    { id: "low", name: "Ruang <10%", match: (d: Device) => (freePercent(d) ?? 100) < 10 },
    { id: "unknown", name: "Pre-EOL belum diketahui", match: (d: Device) => health(d.storageDiagnostic).tone === "neutral" },
  ];
  const current = filters.find(item => item.id === filter) ?? filters[0];
  const visible = devices.filter(current.match).filter(device =>
    [device.name, device.locationName, device.storeName].some(value => value.toLowerCase().includes(query.trim().toLowerCase())));
  if (loading || !user) return <div className="centerMessage">Memuat sesi…</div>;
  return <AdminShell user={user}>
    <header className="pageHeader">
      <div><h1>Penyimpanan</h1><p>Kapasitas Android dan hasil pemeriksaan eMMC terakhir.</p></div>
      <button className="secondaryButton" onClick={reload}>Segarkan</button>
    </header>
    {error && <p role="alert" className="errorBanner">{error}</p>}
    <div className="healthFilters" role="group" aria-label="Filter penyimpanan">
      {filters.map(item => <button key={item.id} aria-pressed={filter === item.id} onClick={() => setFilter(item.id)}>
        {item.name} <strong>{loaded ? devices.filter(item.match).length : "–"}</strong>
      </button>)}
    </div>
    <div className="opsHeader">
      <input type="search" aria-label="Cari mesin" placeholder="Cari nama, toko, atau lokasi" value={query} onChange={event => setQuery(event.target.value)} />
      {loaded && <span role="status">{visible.length} dari {devices.length} mesin</span>}
    </div>
    <details className="healthGuide">
      <summary>Cara membaca dan memperbarui data</summary>
      <p>Ruang bebas diperbarui melalui heartbeat Android. Peringatan kapasitas muncul jika sisa ruang di bawah 10%. Saat offline, nilai yang tampil adalah laporan terakhir.</p>
      <p>Untuk pemeriksaan eMMC, di Android pilih <strong>Buka diagnostik → Cek kesehatan eMMC</strong>. Di demo XML, pilih tombol cek eMMC pada halaman utama. Segarkan hanya memuat ulang laporan yang sudah diterima.</p>
      <p>Pre-EOL mengikuti indikator perangkat. A dan B menunjukkan perkiraan porsi umur pakai yang terpakai. Tanda “–” berarti data belum tersedia. Sebagian perangkat memerlukan akses OEM atau root untuk pembacaan ini.</p>
    </details>
    {!loaded && !error && <p role="status">Memuat penyimpanan…</p>}
    {loaded && !visible.length && <p className="opsEmpty">{devices.length ? "Tidak ada mesin yang cocok dengan filter ini." : "Belum ada mesin terdaftar."}</p>}
    {visible.length > 0 && <section aria-label="Penyimpanan per mesin">
      <div className="storageHead" aria-hidden="true">
        <span>Mesin / lokasi</span><span>Ruang bebas</span><span>Pre-EOL eMMC</span><span>Umur terpakai</span><span>Pemeriksaan eMMC</span>
      </div>
      {visible.map(device => <StorageRow key={device.id} device={device} />)}
    </section>}
  </AdminShell>;
}
