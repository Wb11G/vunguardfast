"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { MetricBar } from "@/components/MetricBar";
import { useSession } from "@/components/useSession";
import { api, formatBytes, relativeTime } from "@/lib/api";
import type { Device } from "@/lib/types";

export default function FleetPage() {
  const { user, loading } = useSession();
  const [devices, setDevices] = useState<Device[]>([]);
  const [error, setError] = useState("");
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
      <section className="deviceGrid">
        {devices.map((device) => {
          const metric = device.telemetry;
          return (
            <Link href={`/devices/${device.id}`} className="deviceCard" key={device.id}>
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
        })}
        {!devices.length && <div className="emptyState"><h2>Belum ada perangkat</h2><p>Buat toko, lokasi, dan kode enrollment untuk mendaftarkan perangkat pertama.</p></div>}
      </section>
    </AdminShell>
  );
}

