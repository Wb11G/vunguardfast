"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { defaults, pilotAttrs, pilotStorage, presets, readSettings, variations } from "@/lib/design-pilot";
import type { Settings } from "@/lib/design-pilot";

const devices = [
  { id: "01", name: "Kiosk Sudirman", site: "Jakarta Pusat", online: true, ram: 63, storage: 48, temp: 34 },
  { id: "02", name: "Vending Cilandak", site: "Jakarta Selatan", online: true, ram: 42, storage: 34, temp: 46 },
  { id: "03", name: "Kiosk Bekasi", site: "Bekasi", online: false, ram: 56, storage: 22, temp: 38 },
  { id: "04", name: "Vending Fatmawati", site: "Jakarta Selatan", online: true, ram: 78, storage: 61, temp: 36 },
];
const sizes = { desktop: "Web desktop", tablet: "Web tablet", mobile: "Android" } as const;
type Size = keyof typeof sizes;
type Room = "fleet" | "remote" | "inventory";
type Share = "idle" | "consent" | "active";

const options = {
  appearance: { light: "Terang", dark: "Gelap", system: "Sistem", glass: "Glass" },
  type: { system: "Sistem", humanist: "Humanis", compact: "Ringkas" },
  density: { compact: "Rapat", regular: "Reguler", roomy: "Lapang" },
  elevation: { flat: "Datar", low: "Rendah", medium: "Sedang" },
  icons: { outline: "Garis", solid: "Isi", text: "Teks" },
  nav: { side: "Samping", top: "Atas" },
  motion: { off: "Mati", subtle: "Halus" },
  chart: { bars: "Batang", line: "Garis", values: "Angka" },
  component: { outlined: "Garis tepi", filled: "Isi" },
} as const;

function Choice({ label, value, choices, onChange }: {
  label: string; value: string; choices: Record<string, string>; onChange: (value: string) => void;
}) {
  return <label>{label}<select value={value} onChange={(event) => onChange(event.target.value)}>
    {Object.entries(choices).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
  </select></label>;
}

function Mark({ solid = false, shape = "device" }: { solid?: boolean; shape?: "device" | "fleet" | "site" }) {
  return <svg aria-hidden="true" viewBox="0 0 24 24" fill={solid ? "currentColor" : "none"} stroke="currentColor" strokeWidth="1.8">
    {shape === "device" ? <rect x="7" y="3" width="10" height="18" rx="2" /> :
      shape === "site" ? <path d="M12 21s6-5 6-11a6 6 0 1 0-12 0c0 6 6 11 6 11Z" /> :
      <><rect x="3" y="4" width="7" height="16" rx="2" /><rect x="14" y="4" width="7" height="16" rx="2" /></>}
  </svg>;
}

export function DesignPlayground() {
  const [settings, setSettings] = useState(defaults);
  const [size, setSize] = useState<Size>("desktop");
  const [ready, setReady] = useState(false);
  useEffect(() => { setSettings(readSettings()); setReady(true); }, []);
  useEffect(() => {
    if (ready) window.localStorage.setItem(pilotStorage, JSON.stringify(settings));
  }, [settings, ready]);

  function set<K extends keyof Settings>(key: K, value: Settings[K]) {
    setSettings((current) => ({ ...current, [key]: value }));
  }
  function choice<K extends keyof typeof options>(key: K, label: string) {
    return <Choice key={key} label={label} choices={options[key]} value={settings[key]}
      onChange={(value) => set(key, value as Settings[K])} />;
  }
  const variant = variations[settings.variation];

  return <main className="vg-playground" data-ready={ready}>
    <header className="vg-play-head">
      <div><h1>VendGuard · Playground desain</h1><p>Pratinjau memakai data contoh. Pilot terhubung ke fitur VendGuard dengan sesi admin Anda.</p></div>
      <div className="vg-play-links"><Link href="/?ui=pilot">Buka pilot Armada</Link><Link href="/inventory?ui=pilot">Buka pilot Inventaris</Link></div>
    </header>
    <div className="vg-play-layout">
      <aside className="vg-play-settings" aria-label="Setelan pratinjau">
        <div className="vg-setting-heading"><h2>Setelan</h2><button onClick={() => setSettings(defaults)}>Atur ulang</button></div>
        <Choice label="Variasi" value={settings.variation}
          choices={Object.fromEntries(Object.entries(variations).map(([key, item]) => [key, item.name]))}
          onChange={(value) => {
            const variation = value as Settings["variation"];
            setSettings((current) => ({ ...current, ...presets[variation], variation }));
          }} />
        {choice("appearance", "Tampilan")}
        <div className="vg-color-controls">
          <label>Primer<input type="color" value={settings.primary} onChange={(event) => set("primary", event.target.value)} /></label>
          <label>Aksen<input type="color" value={settings.accent} onChange={(event) => set("accent", event.target.value)} /></label>
        </div>
        {choice("type", "Tipografi")}
        {choice("density", "Kepadatan")}
        <label>Jarak · {settings.spacing}px<input type="range" min="8" max="28" value={settings.spacing} onChange={(event) => set("spacing", +event.target.value)} /></label>
        <label>Radius · {settings.radius}px<input type="range" min="0" max="24" value={settings.radius} onChange={(event) => set("radius", +event.target.value)} /></label>
        {choice("elevation", "Elevasi")}
        <label>Intensitas Glass · {settings.glass}<input type="range" min="0" max="24" value={settings.glass} onChange={(event) => set("glass", +event.target.value)} /></label>
        {choice("icons", "Gaya ikon")}
        {choice("nav", "Navigasi web")}
        {choice("motion", "Gerak")}
        {choice("chart", "Grafik contoh")}
        {choice("component", "Permukaan komponen")}
      </aside>
      <section className="vg-play-work" aria-label="Pratinjau interaktif">
        <div className="vg-play-tools">
          <div><h2>{variant.name}</h2><p>{variant.description}</p></div>
          <div className="vg-viewports" role="group" aria-label="Ukuran pratinjau">
            {Object.entries(sizes).map(([key, label]) => <button key={key} aria-pressed={size === key} onClick={() => setSize(key as Size)}>{label}</button>)}
          </div>
        </div>
        <div className="vg-play-stage">
          <div className={"vg-pilot vg-preview vg-preview-" + size} {...pilotAttrs(settings)}>
            {size === "mobile" ? <MobilePreview /> : <WebPreview settings={settings} />}
          </div>
        </div>
      </section>
    </div>
  </main>;
}

function WebPreview({ settings }: { settings: Settings }) {
  const [room, setRoom] = useState<Room>("fleet");
  const [search, setSearch] = useState("");
  const [status, setStatus] = useState("all");
  const [selected, setSelected] = useState(devices[0]);
  const [share, setShare] = useState<Share>("idle");
  const [sites, setSites] = useState(["Jakarta Pusat", "Jakarta Selatan", "Bekasi"]);
  const [site, setSite] = useState("");
  const [enrollmentSite, setEnrollmentSite] = useState(sites[0]);
  const [generated, setGenerated] = useState("");
  const [feedback, setFeedback] = useState("");
  const visible = devices.filter((device) =>
    (status === "all" || device.online === (status === "online")) &&
    (device.name + " " + device.site).toLowerCase().includes(search.trim().toLowerCase()),
  );
  const locations = [...new Set(visible.map((device) => device.site))];

  function chooseDevice(device: typeof selected) {
    setSelected(device);
    setShare("idle");
    setRoom("remote");
  }
  function card(device: typeof selected) {
    return <button className="vg-preview-card" key={device.id} onClick={() => chooseDevice(device)}>
      {settings.icons !== "text" && <Mark solid={settings.icons === "solid"} />}
      <span><strong>{device.name}</strong><small>{device.site}</small></span>
      <span className={"vg-badge " + (device.online ? "" : "vg-badge-warn")}>{device.online ? "Online" : "Offline"}</span>
    </button>;
  }

  return <div className="vg-demo-web">
    <nav aria-label="Navigasi pratinjau web">
      <strong>VendGuard</strong>
      {([["fleet", "Armada", "fleet"], ["remote", "Konsol", "device"], ["inventory", "Inventaris", "site"]] as const)
        .map(([id, label, shape]) => <button key={id} aria-current={room === id ? "page" : undefined} onClick={() => setRoom(id)}>
          {settings.icons !== "text" && <Mark solid={settings.icons === "solid"} shape={shape} />}{label}
        </button>)}
    </nav>
    <div className="vg-demo-content">
      {room === "fleet" && <>
        <h3>Status perangkat</h3>
        <div className="vg-preview-stats"><div><small>Total</small><strong>4</strong></div><div><small>Online</small><strong>3</strong></div><div><small>Perlu perhatian</small><strong className="vg-accent-pill">2</strong></div></div>
        <div className="vg-preview-filter"><label>Cari perangkat<input type="search" value={search} onChange={(event) => setSearch(event.target.value)} /></label>
          <Choice label="Status" value={status} choices={{ all: "Semua", online: "Online", offline: "Offline" }} onChange={setStatus} /></div>
        {!visible.length && <p role="status">Tidak ada perangkat yang cocok.</p>}
        {settings.variation === "sites" ? locations.map((location) => <section key={location}><h4>{location}</h4><div className="vg-preview-list">{visible.filter((device) => device.site === location).map(card)}</div></section>) :
          <div className="vg-preview-list">{visible.map(card)}</div>}
        {settings.variation === "device" && <button className="vg-action" onClick={() => setRoom("remote")}>Lanjutkan ke {selected.name}</button>}
        <SampleChart chart={settings.chart} />
      </>}
      {room === "remote" && <>
        <h3>{selected.name}</h3><p>{selected.site} · {selected.online ? "Online" : "Offline"}</p>
        <div className="vg-demo-remote">
          <div className="vg-demo-monitor"><span>Pratinjau layar</span>{share === "active" ? <strong>Konten kiosk contoh</strong> : <strong>Layar belum dibagikan</strong>}</div>
          <div className="vg-demo-controls">
            <h4>Sesi layar</h4>
            <p role="status">{share === "consent" ? "Menunggu persetujuan Android (simulasi)." : share === "active" ? "Sesi contoh aktif." : selected.online ? "Siap meminta sesi layar." : "Perangkat sedang offline."}</p>
            {share === "idle" ? <button className="vg-action" disabled={!selected.online} onClick={() => setShare("consent")}>Minta berbagi layar</button> :
              <><button onClick={() => setShare("idle")}>{share === "active" ? "Hentikan sesi" : "Batalkan permintaan"}</button>
                {share === "consent" && <button className="vg-action" onClick={() => setShare("active")}>Simulasikan persetujuan</button>}</>}
            <h4>Kondisi terakhir</h4><p>RAM bebas {selected.ram}% · Storage bebas {selected.storage}% · {selected.temp} °C</p>
          </div>
        </div>
      </>}
      {room === "inventory" && <>
        <h3>Toko dan lokasi</h3>
        <ul className="vg-example-sites">{sites.map((name) => <li key={name}>{name}</li>)}</ul>
        <form className="vg-preview-filter" onSubmit={(event) => {
          event.preventDefault();
          const value = site.trim();
          if (!value) return;
          if (sites.some((name) => name.toLowerCase() === value.toLowerCase())) { setFeedback("Lokasi contoh sudah ada."); return; }
          setSites([...sites, value]); setSite(""); setFeedback("Lokasi contoh ditambahkan.");
        }}><label>Nama lokasi contoh<input value={site} onChange={(event) => setSite(event.target.value)} required /></label><button className="vg-action">Tambah lokasi</button></form>
        <form className="vg-preview-filter" onSubmit={(event) => {
          event.preventDefault(); setGenerated("DEMO-" + (sites.indexOf(enrollmentSite) + 101)); setFeedback("Kode contoh dibuat.");
        }}>
          <Choice label="Lokasi perangkat" value={enrollmentSite} choices={Object.fromEntries(sites.map((name) => [name, name]))} onChange={setEnrollmentSite} />
          <button>Buat kode contoh</button>
        </form>
        {feedback && <p role="status">{feedback}</p>}{generated && <output className="vg-example-code">{generated}</output>}
      </>}
    </div>
  </div>;
}

function SampleChart({ chart }: { chart: Settings["chart"] }) {
  const values = [46, 58, 53, 67, 63];
  const points = values.map((value, index) => (index * 50 + 10) + "," + (100 - value)).join(" ");
  return <div className="vg-preview-chart"><h4>RAM bebas · riwayat contoh</h4>
    {chart === "values" ? <p>{values.join("% · ")}%</p> : chart === "bars" ?
      <div className="vg-sample-bars" role="img" aria-label={values.join(", ") + " persen"}>{values.map((value) => <span key={value} style={{ height: value + "%" }} />)}</div> :
      <svg viewBox="0 0 220 78" role="img" aria-label={values.join(", ") + " persen"}><polyline points={points} fill="none" stroke="currentColor" strokeWidth="3" /></svg>}
  </div>;
}

function MobilePreview() {
  const [tab, setTab] = useState("Status");
  const [registered, setRegistered] = useState(false);
  const [name, setName] = useState("");
  const [code, setCode] = useState("");
  const [feedback, setFeedback] = useState("");
  return <div className="vg-native-demo">
    <header><strong>VendGuard</strong><small>Pratinjau Android</small></header>
    <section>
      {tab === "Status" && <><h3>{registered ? name : "Status perangkat"}</h3><p className="vg-badge">{registered ? "Agent online · contoh" : "Belum terdaftar"}</p>
        {!registered && <button className="vg-action" onClick={() => setTab("Setup")}>Siapkan perangkat</button>}
        {registered && <button onClick={() => { setTab("Dukungan"); setFeedback("RAM bebas 63% · Suhu 34 °C (contoh)"); }}>Lihat telemetri</button>}</>}
      {tab === "Setup" && <><h3>Setup perangkat</h3>{registered ? <p>Perangkat sudah terdaftar pada pratinjau.</p> :
        <form onSubmit={(event) => { event.preventDefault(); if (name.trim() && code.trim()) { setRegistered(true); setTab("Status"); } }}>
          <label>Nama mesin<input required value={name} onChange={(event) => setName(event.target.value)} /></label>
          <label>Kode enrollment contoh<input required value={code} onChange={(event) => setCode(event.target.value)} /></label>
          <button className="vg-action">Daftarkan perangkat</button>
        </form>}</>}
      {tab === "Dukungan" && <><h3>Dukungan perangkat</h3><button onClick={() => setFeedback("Meminta dialog berbagi layar (simulasi).")}>Berbagi layar</button>
        <button onClick={() => setFeedback("Layar pemeliharaan lokal (simulasi).")}>Pemeliharaan</button>
        <button onClick={() => setFeedback("RAM bebas 63% · Suhu 34 °C (contoh)")}>Telemetri</button>
        {feedback && <p role="status">{feedback}</p>}</>}
    </section>
    <nav aria-label="Navigasi Android">{["Status", "Setup", "Dukungan"].map((item) => <button key={item} aria-current={item === tab ? "page" : undefined} onClick={() => setTab(item)}>{item}</button>)}</nav>
  </div>;
}
