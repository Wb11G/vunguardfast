"use client";

import { isConnectionOnline } from "@/lib/device-presence";

import { SelectField } from "@/components/atoms/SelectField";
import { PageHeader } from "@/components/molecules/PageHeader";
import Link from "next/link";
import { useEffect, useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { useFleetData } from "@/components/useFleetData";
import { useSession } from "@/components/useSession";
import { api, relativeTime } from "@/lib/api";
import type { Device, Location } from "@/lib/types";

type SetupCode = { code: string; expiresAt: string };

function IssueCode() {
  const [minutes, setMinutes] = useState(60);
  const [result, setResult] = useState<SetupCode | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");

  useEffect(() => {
    if (!result) return;
    const timer = window.setTimeout(() => {
      setResult(null);
      setMessage("Kode sudah kedaluwarsa.");
    }, Math.max(0, Date.parse(result.expiresAt) - Date.now()));
    return () => window.clearTimeout(timer);
  }, [result]);

  async function generate() {
    setBusy(true);
    setMessage("");
    try {
      const expiresAt = new Date(Date.now() + minutes * 60000).toISOString();
      setResult(await api<SetupCode>("/enrollment-codes", {
        method: "POST", body: JSON.stringify({ unassigned: true, maxUses: 1, expiresAt }),
      }));
    } catch (reason) {
      setMessage(reason instanceof Error ? reason.message : "Gagal membuat kode.");
    } finally {
      setBusy(false);
    }
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(result!.code);
      setMessage("Kode disalin.");
    } catch {
      setMessage("Pilih teks kode dan salin secara manual.");
    }
  }

  return <section className="panel setupCode">
    <div>
      <h2>Daftarkan mesin tanpa lokasi</h2>
      <p>Buat satu kode untuk setiap mesin. Di Android, masukkan nama mesin dan kode ini, lalu pilih <strong>Daftarkan perangkat</strong>.</p>
    </div>
    {!result ? <div className="codeFields">
      <label>Masa berlaku<SelectField disabled={busy} value={minutes} onValueChange={value => setMinutes(Number(value))}>
        <option value={30}>30 menit</option><option value={60}>1 jam</option>
        <option value={480}>8 jam</option><option value={1440}>24 jam</option>
      </SelectField></label>
      <button className="primaryButton" disabled={busy} onClick={generate}>{busy ? "Membuat…" : "Buat kode sekali pakai"}</button>
    </div> : <div className="setupResult">
      <strong>Kode sekali pakai</strong><code>{result.code}</code>
      <small>Salin sebelum ditutup. Berlaku sampai {new Date(result.expiresAt).toLocaleString("id-ID")} atau sampai digunakan.</small>
      <div><button className="primaryButton" onClick={copy}>Salin kode</button>
        <button className="secondaryButton" onClick={() => { setResult(null); setMessage("Kode disembunyikan. Kode yang belum dipakai tetap berlaku sampai kedaluwarsa."); }}>Sembunyikan</button></div>
    </div>}
    {message && <p role="status">{message}</p>}
  </section>;
}

function Placement({ device, locations, onPlaced }: {
  device: Device; locations: Location[]; onPlaced: (message: string) => void;
}) {
  const [selected, setSelected] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const location = locations.find(item => item.id === selected);
  async function submit() {
    if (!location || busy) return;
    setBusy(true);
    setError("");
    try {
      await api<void>("/devices/" + device.id + "/location", {
        method: "POST", body: JSON.stringify({ locationId: location.id }),
      });
      onPlaced(device.name + " ditempatkan di " + location.storeName + " · " + location.name + ".");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Gagal menyimpan lokasi.");
      setBusy(false);
    }
  }
  return <article className="placement" id={"unit-" + device.id}>
    <div>
      <Link className="machineName" href={"/devices/" + device.id}>{device.name}</Link>
      <small>{device.model || "Android"} · ID {device.id.slice(0, 8)}</small>
      <small>{isConnectionOnline(device) ? "Online" : "Offline"} · Heartbeat {relativeTime(device.lastSeen)}</small>
    </div>
    {device.recoveryPending ? <p>Menunggu pemulihan instalasi.</p> : locations.length === 0 ?
      <Link className="textLink" href="/inventory">Buat toko dan lokasi</Link> :
      <div className="placeFields">
        <label>Toko dan lokasi tujuan<SelectField aria-label={"Lokasi untuk " + device.name} disabled={busy} value={selected}
          onValueChange={value => { setSelected(value); setError(""); }}>
          <option value="">Pilih lokasi</option>
          {locations.map(site => <option key={site.id} value={site.id}>{site.storeName} · {site.name} ({site.code})</option>)}
        </SelectField></label>
        <button className="primaryButton" disabled={!location || busy} onClick={submit}>{busy ? "Menyimpan…" : "Tempatkan"}</button>
      </div>}
    {error && <p role="alert" className="errorText">{error}</p>}
  </article>;
}

export default function SetupPage() {
  const { user, loading } = useSession();
  const { devices, locations, loaded, error, reload } = useFleetData(user?.role === "ADMIN", true);
  const [message, setMessage] = useState("");
  const [query, setQuery] = useState("");
  const pending = devices.filter(device => !device.locationId);
  const matching = pending.filter(device => [device.name, device.id, device.model || ""].some(value =>
    value.toLowerCase().includes(query.trim().toLowerCase())));
  useEffect(() => {
    if (loaded && window.location.hash) document.getElementById(window.location.hash.slice(1))?.scrollIntoView();
  }, [loaded]);
  if (loading || !user) return <div className="centerMessage">Memuat sesi…</div>;
  return <AdminShell user={user}>
    <PageHeader><div><h1>Setup awal</h1><p>Siapkan mesin sekarang, tentukan lokasi saat pemasangan.</p></div></PageHeader>
    {user.role !== "ADMIN" ? <p>Hanya admin yang dapat mendaftarkan dan menempatkan mesin.</p> : <>
      <IssueCode />
      <section className="panel placementList" id="penempatan">
        <div className="opsHeader">
          <h2>Belum ditempatkan {loaded && <span>({pending.length})</span>}</h2>
          <button className="secondaryButton" onClick={reload}>Segarkan</button>
        </div>
        <p>Daftar diperbarui setiap 15 detik. Penempatan hanya dilakukan sekali. Pastikan tujuan benar sebelum menyimpan.</p>
        <Link href="/inventory" className="textLink">Kelola toko dan lokasi</Link>
        {message && <p className="infoBanner" role="status">{message}</p>}
        {error && <p role="alert" className="errorBanner">{error}</p>}
        {!loaded && !error && <p>Memuat mesin…</p>}
        {loaded && !pending.length && <p className="opsEmpty">Tidak ada mesin yang menunggu penempatan.</p>}
        {(pending.length > 0 || query) && <input type="search" aria-label="Cari mesin" placeholder="Cari nama mesin, model, atau ID" value={query} onChange={event => setQuery(event.target.value)} />}
        {pending.length > 0 && !matching.length && <p>Tidak ada hasil untuk pencarian ini.</p>}
        {matching.map(device => <Placement key={device.id} device={device} locations={locations}
          onPlaced={text => { setMessage(text); void reload(); }} />)}
      </section>
    </>}
  </AdminShell>;
}
