"use client";

import { SelectField } from "@/components/atoms/SelectField";
import { DateTimeField } from "@/components/atoms/DateTimeField";
import { ValidatedForm } from "@/components/molecules/ValidatedForm";
import { PageHeader } from "@/components/molecules/PageHeader";
import Link from "next/link";
import { FormEvent, useCallback, useEffect, useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { useSession } from "@/components/useSession";
import { api } from "@/lib/api";
import type { Location, Store } from "@/lib/types";

type EnrollmentCode = { id: string; code: string; locationId: string; expiresAt: string; maxUses: number };

export default function InventoryPage() {
  const { user, loading } = useSession();
  const [stores, setStores] = useState<Store[]>([]);
  const [locations, setLocations] = useState<Location[]>([]);
  const [message, setMessage] = useState("");
  const [generated, setGenerated] = useState<EnrollmentCode | null>(null);
  const load = useCallback(async () => {
    const [storeData, locationData] = await Promise.all([api<Store[]>("/stores"), api<Location[]>("/locations")]);
    setStores(storeData);
    setLocations(locationData);
  }, []);
  useEffect(() => { if (user) load().catch((error) => setMessage(error.message)); }, [load, user]);

  async function createStore(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    await api("/stores", { method: "POST", body: JSON.stringify(Object.fromEntries(data)) });
    form.reset();
    setMessage("Toko dibuat.");
    await load();
  }
  async function createLocation(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    await api("/locations", { method: "POST", body: JSON.stringify(Object.fromEntries(data)) });
    form.reset();
    setMessage("Lokasi dibuat.");
    await load();
  }
  async function createCode(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const expiresAt = new Date(String(data.get("expiresAt")).replace(" ", "T")).toISOString();
    const result = await api<EnrollmentCode>("/enrollment-codes", {
      method: "POST",
      body: JSON.stringify({ locationId: data.get("locationId"), expiresAt, maxUses: Number(data.get("maxUses")) }),
    });
    setGenerated(result);
    setMessage("Kode dibuat. Salin sekarang; nilainya tidak ditampilkan kembali.");
  }

  if (loading || !user) return <div className="centerMessage">Memuat inventaris…</div>;
  const canEdit = user.role === "ADMIN";
  return (
    <AdminShell user={user}>
      <PageHeader><div><span className="eyebrow">Inventaris</span><h1>Toko dan lokasi</h1><p>Kelola lokasi mesin dan kode pendaftaran untuk lokasi yang sudah tersedia.</p></div>{canEdit && <Link href="/setup" className="secondaryButton">Setup tanpa lokasi</Link>}</PageHeader>
      {message && <p className="infoBanner">{message}</p>}
      <section className="inventoryGrid">
        <article className="panel">
          <h2>Toko</h2>
          <div className="recordList">{stores.map((store) => <div key={store.id}><strong>{store.name}</strong><span>{store.code} · {store.timezone}</span><small>{store.address || "Alamat belum diisi"}</small></div>)}</div>
          {canEdit && <ValidatedForm className="stackForm" onSubmit={(event) => createStore(event).catch((error) => setMessage(error.message))}>
            <label>Kode toko<input name="code" aria-label="Kode toko" placeholder="Kode, contoh TOKO_01" required /></label>
            <label>Nama toko<input name="name" aria-label="Nama toko" placeholder="Nama toko" required /></label>
            <label>Alamat<input name="address" aria-label="Alamat" placeholder="Alamat" /></label>
            <label>Zona waktu<input name="timezone" aria-label="Zona waktu" defaultValue="Asia/Bangkok" required /></label>
            <button className="primaryButton">Tambah toko</button>
          </ValidatedForm>}
        </article>
        <article className="panel">
          <h2>Lokasi perangkat</h2>
          <div className="recordList">{locations.map((location) => <div key={location.id}><strong>{location.name}</strong><span>{location.storeName} · {location.code}</span><small>{location.description || "Tanpa catatan"}</small></div>)}</div>
          {canEdit && <ValidatedForm className="stackForm" onSubmit={(event) => createLocation(event).catch((error) => setMessage(error.message))}>
            <label>Toko<SelectField name="storeId" aria-label="Toko" required defaultValue=""><option value="" disabled>Pilih toko</option>{stores.map((store) => <option key={store.id} value={store.id}>{store.name}</option>)}</SelectField></label>
            <label>Kode lokasi<input name="code" aria-label="Kode lokasi" placeholder="Kode, contoh LOBBY" required /></label>
            <label>Nama lokasi<input name="name" aria-label="Nama lokasi" placeholder="Nama lokasi" required /></label>
            <label>Catatan lokasi<input name="description" aria-label="Catatan lokasi" placeholder="Catatan lokasi" /></label>
            <button className="primaryButton">Tambah lokasi</button>
          </ValidatedForm>}
        </article>
        {canEdit && <article className="panel enrollmentPanel">
          <h2>Kode enrollment</h2>
          <p>Pilih lokasi tujuan. Untuk mesin yang belum memiliki lokasi, gunakan <Link className="textLink" href="/setup">Setup awal</Link>.</p>
          <ValidatedForm className="stackForm" onSubmit={(event) => createCode(event).catch((error) => setMessage(error.message))}>
            <label>Lokasi perangkat<SelectField name="locationId" aria-label="Lokasi perangkat" required defaultValue=""><option value="" disabled>Pilih lokasi</option>{locations.map((location) => <option key={location.id} value={location.id}>{location.storeName} · {location.name}</option>)}</SelectField></label>
            <DateTimeField name="expiresAt" label="Kedaluwarsa" required />
            <label>Maksimal pemakaian<input name="maxUses" type="number" min="1" max="1000" defaultValue="1" required /></label>
            <button className="primaryButton">Buat kode</button>
          </ValidatedForm>
          {generated && <div className="secretBox"><small>Kode hanya tampil sekali</small><code>{generated.code}</code><button className="secondaryButton" onClick={() => navigator.clipboard.writeText(generated.code)}>Salin</button></div>}
        </article>}
      </section>
    </AdminShell>
  );
}

