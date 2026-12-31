"use client";

import { PageHeader } from "@/components/molecules/PageHeader";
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
import { checkupLabel, checkupSummary } from "@/lib/hardware-checkup";
import { batteryDisplay, cpuTemperatureDisplay, CPU_WARNING_C } from "@/lib/telemetry";
import { fridgeTemperatureStatus } from "@/lib/vending";
import { useLivePresence } from "@/components/useLivePresence";
import { isConnectionOnline, withDevicePresence } from "@/lib/device-presence";

export default function FleetPage() {
  const { user, loading } = useSession();
  const [rawDevices, setDevices] = useState<Device[]>([]);
  const presence = useLivePresence(Boolean(user));
  const devices = useMemo(() => rawDevices.map(device => withDevicePresence(device, presence)), [rawDevices, presence]);
  const [loaded, setLoaded] = useState(false);
  const [error, setError] = useState("");
  const { active, settings } = useDesignPilot();
  const [search, setSearch] = useState("");
  const [connection, setConnection] = useState("all");
  const query = search.trim().toLocaleLowerCase("id");
  const visible = active ? devices.filter((device) =>
    (connection === "all" || isConnectionOnline(device) === (connection === "online")) &&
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
    online: devices.filter(isConnectionOnline).length,
    hot: devices.filter((device) => (device.telemetry?.cpuTemperatureC ?? 0) >= CPU_WARNING_C).length,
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
          <span className={isConnectionOnline(device) ? "status online" : "status offline"}>{isConnectionOnline(device) ? "Online" : "Offline"}</span>
          <small>{relativeTime(device.lastSeen)}</small>
        </div>
        <h2>{device.name}</h2>
        <small>{device.deviceType === "KIOSK" ? "Kiosk" : device.deviceType === "VENDING" ? "Vending" : "Belum ditentukan"}</small>
        <small className={checkupSummary(device.hardwareCheckup).counts.FAILED ? "warn" : ""}>{checkupLabel(device.hardwareCheckup)}</small>
        {isConnectionOnline(device) && device.remoteReadiness?.hostView && <small>{remoteStatus(device).host}</small>}
        <p>{device.locationId ? device.storeName + " · " + device.locationName : "Belum ditempatkan"}</p>
        <div className="metricPair">
          <MetricBar label="RAM bebas" value={metric?.memoryFreeBytes} total={metric?.memoryTotalBytes} />
          <MetricBar label="Storage bebas" value={metric?.storageFreeBytes} total={metric?.storageTotalBytes} />
        </div>
        <div className="deviceFacts">
          <span><small>Baterai</small>{batteryDisplay(metric)}</span>
          <span><small>Suhu CPU/SoC</small>{cpuTemperatureDisplay(metric)}</span>
          <span><small>Storage</small>{formatBytes(metric?.storageFreeBytes)}</span>
        </div>
      </Link>
    );
  }

  if (loading || !user) return <div className="centerMessage">Memuat sesi…</div>;
  return (
    <AdminShell user={user}>
      <PageHeader>
        <h1>Armada</h1>
        <button className="secondaryButton" onClick={load}>Segarkan</button>
      </PageHeader>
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
        <span role="status">{visible.length} dari {summary.total} perangkat · Status koneksi langsung · Data tiap 15 detik</span>
        <span>CPU/SoC ≥{CPU_WARNING_C} °C <b className={summary.hot ? "warn" : ""}>{summary.hot}</b>
          <span className="divider"/>Penyimpanan &lt;10% <b className={summary.lowStorage ? "warn" : ""}>{summary.lowStorage}</b>
        </span>
      </div>}
      {!loaded && !error && <p role="status">Memuat armada…</p>}
      {settings.variation === "desk" && visible.length > 0 ? (
        <div className="fleetList">
          <div className="fleetRow fleetHead" aria-hidden="true">
            <span>Mesin</span><span>Toko / lokasi</span><span>Status</span><span>Heartbeat</span>
            <span>RAM bebas</span><span>Ruang bebas</span><span>Baterai / CPU</span>
          </div>
          {visible.map(device => {
            const t = device.telemetry;
            const low = t && t.storageFreeBytes / t.storageTotalBytes < 0.1;
            const fridge = device.deviceType === "VENDING" ? fridgeTemperatureStatus(device.machineTelemetry) : null;
            const redSlots = device.machineTelemetry?.redSlots ?? 0;
            const yellowSlots = device.machineTelemetry?.yellowSlots ?? 0;
            return <Link className="fleetRow machine" key={device.id} href={pilotHref("/devices/" + device.id)}>
              <strong>{device.name}<small>{device.deviceType === "KIOSK" ? "Kiosk" : device.deviceType === "VENDING" ? "Vending" : "Belum ditentukan"}</small>{isConnectionOnline(device) && device.remoteReadiness?.hostView &&
                <small className="hostViewLabel">{remoteStatus(device).host}</small>}
                {fridge && device.machineTelemetry && (
                  <small className={fridge.isHot || redSlots > 0 ? "warn" : ""}>
                    Kulkas {fridge.valueText}{fridge.isHot ? " (Panas)" : ""}
                    {redSlots > 0 ? ` · ${redSlots} jalur merah` : yellowSlots > 0 ? ` · ${yellowSlots} kuning` : ""}
                  </small>
                )}
                <small className={checkupSummary(device.hardwareCheckup).counts.FAILED ? "warn" : ""}>{checkupLabel(device.hardwareCheckup)}</small></strong>
              <span className="site">{device.locationId ? <>{device.storeName}<small>{device.locationName}</small></> : <span className="pendingSite">Belum ditempatkan</span>}</span>
              <span className={isConnectionOnline(device) ? "status online" : "status offline"}>{isConnectionOnline(device) ? "Online" : "Offline"}</span>
              <span className="beat">{relativeTime(device.lastSeen)}</span>
              <span className="measure"><small>RAM bebas </small>{formatBytes(t?.memoryFreeBytes)}
                {t && <small>dari {formatBytes(t.memoryTotalBytes)}</small>}</span>
              <span className="measure"><small>Ruang bebas </small><span className={low ? "warn" : ""}>{formatBytes(t?.storageFreeBytes)}</span>
                {t && <small>dari {formatBytes(t.storageTotalBytes)}</small>}</span>
              <span className="measure"><small>Baterai </small>{batteryDisplay(t)}
                <small className={(t?.cpuTemperatureC ?? 0) >= CPU_WARNING_C ? "warn" : ""}>CPU/SoC {cpuTemperatureDisplay(t)}</small></span>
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

