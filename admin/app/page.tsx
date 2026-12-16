"use client";

import { remoteStatus } from "@/lib/remote-status";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useState } from "react";
import { pilotHref } from "@/lib/design-pilot";
import { useDesignPilot } from "@/components/useDesignPilot";
import { AdminShell } from "@/components/AdminShell";
import { MetricBar } from "@/components/MetricBar";
import { useSession } from "@/components/useSession";
import { api, formatBytes, relativeTime } from "@/lib/api";
import type { Device } from "@/lib/types";

export default function FleetPage() {
  const { user, loading } = useSession();
  const [devices, setDevices] = useState<Device[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [error, setError] = useState("");
  const { active, settings } = useDesignPilot();
  const [search, setSearch] = useState("");
  const [connection, setConnection] = useState("all");
  const query = search.trim().toLocaleLowerCase("id");
  const visible = active ? devices.filter((device) =>
    (connection === "all" || device.online === (connection === "online")) &&
    [device.name, device.storeName, device.locationName].some((value) => value.toLocaleLowerCase("id").includes(query))
  ) : devices;
  const groups = new Map<string, Device[]>();
  if (active && settings.variation === "sites") {
    visible.forEach((device) => {
      const group = groups.get(device.locationId);
      if (group) group.push(device);
      else groups.set(device.locationId, [device]);
    });
  }

  const load = useCallback(() => {
    api<Device[]>("/devices").then(list => { setDevices(list); setError(""); setLoaded(true); }).catch((reason) => setError(reason.message));
  }, []);

  useEffect(() => {
    if (!user) return;
    load();
    const timer = window.setInterval(load, 15_000);
    return () => window.clearInterval(timer);
  }, [load, user]);

  const summary = useMemo(() => ({
    total: devices.length,
    unassigned: devices.filter(device => !device.locationId).length,
    online: devices.filter((device) => device.online).length,
    hot: devices.filter((device) => (device.telemetry?.batteryTemperatureC ?? 0) >= 45).length,
    lowStorage: devices.filter((device) => {
      const metric = device.telemetry;
      return metric ? metric.storageFreeBytes / metric.storageTotalBytes < 0.1 : false;
    }).length,
  }), [devices]);

  function renderCard(device: Device) {
    const metric = device.telemetry;
    return (
      <Link href={active ? pilotHref(`/devices/${device.id}`) : `/devices/${device.id}`} className="deviceCard" key={device.id}>
        <div className="deviceTop">
          <span className={device.online ? "status online" : "status offline"}>{device.online ? "Online" : "Offline"}</span>
          <small>{relativeTime(device.lastSeen)}</small>
        </div>
        <h2>{device.name}</h2>
        {device.online && device.remoteReadiness?.hostView && <small>{remoteStatus(device).host}</small>}
        <p>{device.locationId ? device.storeName + " · " + device.locationName : "Belum ditempatkan"}</p>
        <div className="metricPair">
          <MetricBar label="RAM bebas" value={metric?.memoryFreeBytes} total={metric?.memoryTotalBytes} />
          <MetricBar label="Storage bebas" value={metric?.storageFreeBytes} total={metric?.storageTotalBytes} />
        </div>
        <div className="deviceFacts">
          <span><small>Baterai</small>{metric?.batteryLevelPercent ?? "–"}{metric?.batteryLevelPercent !== undefined && "%"}</span>
          <span><small>Suhu</small>{metric?.batteryTemperatureC?.toFixed(1) ?? "–"}{metric?.batteryTemperatureC !== undefined && "°C"}</span>
          <span><small>Storage</small>{formatBytes(metric?.storageFreeBytes)}</span>
        </div>
      </Link>
    );
  }

  if (loading || !user) return <div className="centerMessage">Memuat sesi…</div>;
  return (
    <AdminShell user={user}>
      <header className="pageHeader">
        <h1>Armada</h1>
        <button className="secondaryButton" onClick={load}>Segarkan</button>
      </header>
      {error && <p className="errorBanner" role="alert">{error}</p>}
      {user.role === "ADMIN" && summary.unassigned > 0 && <div className="setupNotice">
        <span>{summary.unassigned} mesin belum ditempatkan</span><Link className="textLink" href="/setup#penempatan">Atur penempatan</Link>
      </div>}
      <div className="fleetTools">
        <div className="segments" role="group" aria-label="Status perangkat">
          {([["all", "Semua", summary.total], ["online", "Online", summary.online],
            ["offline", "Offline", summary.total - summary.online]] as const).map(([key, label, count]) =>
            <button key={key} aria-pressed={connection === key} onClick={() => setConnection(key)}>
              {label} <span>{loaded ? count : "–"}</span>
            </button>)}
        </div>
        <label className="searchBox">
          <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8">
            <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
          </svg>
          <input type="search" aria-label="Cari perangkat" value={search} onChange={event => setSearch(event.target.value)}
            placeholder="Cari nama, toko, atau lokasi" />
        </label>
      </div>
      {loaded && <div className="fleetMeta">
        <span role="status">{visible.length} dari {summary.total} perangkat · Diperbarui tiap 15 detik</span>
        <span>Suhu ≥45 °C <b className={summary.hot ? "warn" : ""}>{summary.hot}</b>
          <span className="divider"/>Penyimpanan &lt;10% <b className={summary.lowStorage ? "warn" : ""}>{summary.lowStorage}</b>
        </span>
      </div>}
      {!loaded && !error && <p role="status">Memuat armada…</p>}
      {settings.variation === "desk" && visible.length > 0 ? (
        <div className="fleetList">
          <div className="fleetRow fleetHead" aria-hidden="true">
            <span>Mesin</span><span>Toko / lokasi</span><span>Status</span><span>Heartbeat</span>
            <span>RAM bebas</span><span>Ruang bebas</span><span>Baterai</span>
          </div>
          {visible.map(device => {
            const t = device.telemetry;
            const low = t && t.storageFreeBytes / t.storageTotalBytes < 0.1;
            return <Link className="fleetRow machine" key={device.id} href={pilotHref("/devices/" + device.id)}>
              <strong>{device.name}{device.online && device.remoteReadiness?.hostView &&
                <small className="hostViewLabel">{remoteStatus(device).host}</small>}</strong>
              <span className="site">{device.locationId ? <>{device.storeName}<small>{device.locationName}</small></> : <span className="pendingSite">Belum ditempatkan</span>}</span>
              <span className={device.online ? "status online" : "status offline"}>{device.online ? "Online" : "Offline"}</span>
              <span className="beat">{relativeTime(device.lastSeen)}</span>
              <span className="measure"><small>RAM bebas </small>{formatBytes(t?.memoryFreeBytes)}
                {t && <small>dari {formatBytes(t.memoryTotalBytes)}</small>}</span>
              <span className="measure"><small>Ruang bebas </small><span className={low ? "warn" : ""}>{formatBytes(t?.storageFreeBytes)}</span>
                {t && <small>dari {formatBytes(t.storageTotalBytes)}</small>}</span>
              <span className="measure"><small>Baterai </small>{t?.batteryLevelPercent == null ? "–" : t.batteryLevelPercent + "%"}
                <small className={(t?.batteryTemperatureC ?? 0) >= 45 ? "warn" : ""}>{t?.batteryTemperatureC == null ? "–" : t.batteryTemperatureC.toFixed(1) + " °C"}</small></span>
              <span aria-hidden="true" className="chevron">›</span>
            </Link>;
          })}
        </div>
      ) : groups.size > 0 ? (
        <div className="vg-location-groups">
          {[...groups.values()].map((group) => (
            <section key={group[0].locationId} className="vg-location-group">
              <h3>{group[0].locationName || "Belum ditempatkan"}</h3><p>{group[0].storeName}</p>
              <div className="deviceGrid">{group.map(renderCard)}</div>
            </section>
          ))}
        </div>
      ) : (
        <section className="deviceGrid">
          {visible.map(renderCard)}
          {devices.length > 0 && !visible.length && <div className="emptyState"><h2>Tidak ada hasil</h2><p>Ubah kata kunci atau status perangkat.</p></div>}
          {loaded && !devices.length && <div className="emptyState"><h2>Belum ada perangkat</h2><p>Daftarkan mesin dengan kode dari admin.{user.role === "ADMIN" && <> <Link className="textLink" href="/setup">Mulai setup tanpa lokasi</Link></>}</p></div>}
        </section>
      )}
    </AdminShell>
  );
}

