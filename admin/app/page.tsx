"use client";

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
    api<Device[]>("/devices").then(setDevices).catch((reason) => setError(reason.message));
  }, []);

  useEffect(() => {
    if (!user) return;
    load();
    const timer = window.setInterval(load, 15_000);
    return () => window.clearInterval(timer);
  }, [load, user]);

  const summary = useMemo(() => ({
    total: devices.length,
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
        <p>{device.storeName} · {device.locationName}</p>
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
        <div><span className="eyebrow">Armada kiosk</span><h1>Status perangkat</h1><p>Heartbeat diperbarui otomatis setiap 15 detik.</p></div>
        <button className="secondaryButton" onClick={load}>Segarkan</button>
      </header>
      {error && <p className="errorBanner">{error}</p>}
      <section className="summaryGrid">
        <article><span>Total perangkat</span><strong>{summary.total}</strong></article>
        <article><span>Online</span><strong className="good">{summary.online}</strong></article>
        <article><span>Suhu ≥45°C</span><strong className={summary.hot ? "warn" : ""}>{summary.hot}</strong></article>
        <article><span>Storage &lt;10%</span><strong className={summary.lowStorage ? "warn" : ""}>{summary.lowStorage}</strong></article>
      </section>
      {active && <section className="vg-fleet-controls" aria-label="Filter perangkat">
        <h2>Perangkat</h2>
        <label>Cari perangkat<input type="search" value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Nama, toko, atau lokasi" /></label>
        <label>Status<select value={connection} onChange={(event) => setConnection(event.target.value)}><option value="all">Semua status</option><option value="online">Online</option><option value="offline">Offline</option></select></label>
        <span role="status">{visible.length} dari {devices.length} perangkat</span>
      </section>}
      {groups.size > 0 ? (
        <div className="vg-location-groups">
          {[...groups.values()].map((group) => (
            <section key={group[0].locationId} className="vg-location-group">
              <h3>{group[0].locationName}</h3><p>{group[0].storeName}</p>
              <div className="deviceGrid">{group.map(renderCard)}</div>
            </section>
          ))}
        </div>
      ) : (
        <section className="deviceGrid">
          {visible.map(renderCard)}
          {devices.length > 0 && !visible.length && <div className="emptyState"><h2>Tidak ada hasil</h2><p>Ubah kata kunci atau status perangkat.</p></div>}
          {!devices.length && <div className="emptyState"><h2>Belum ada perangkat</h2><p>Buat toko, lokasi, dan kode enrollment untuk mendaftarkan perangkat pertama.</p></div>}
        </section>
      )}
    </AdminShell>
  );
}

