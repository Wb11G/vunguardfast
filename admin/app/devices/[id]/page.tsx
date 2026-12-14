"use client";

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

export default function DevicePage() {
  const { id } = useParams<{ id: string }>();
  const { user, loading } = useSession();
  const { active } = useDesignPilot();
  const [device, setDevice] = useState<Device | null>(null);
  const [message, setMessage] = useState("");
  const requestSequence = useRef(0);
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

  if (loading || !user) return <div className="centerMessage">Memuat perangkat…</div>;
  if (!device || device.id !== id) return <AdminShell user={user}><div className="centerMessage">{message || "Memuat…"}</div></AdminShell>;
  const metric = device.telemetry;
  const canOperate = user.role !== "VIEWER";
  return (
    <AdminShell user={user}>
      <Link className="backLink" href={active ? pilotHref("/") : "/"}>← Kembali ke armada</Link>
      <header className="pageHeader deviceHeader">
        <div><span className={device.online ? "status online" : "status offline"}>{device.online ? "Online" : "Offline"}</span><h1>{device.name}</h1><p>{device.storeName} · {device.locationName}</p></div>
        <button className="secondaryButton" onClick={load}>Segarkan</button>
      </header>
      {message && <p className="infoBanner">{message}</p>}
      <section className="detailGrid">
        <ScreenSession key={id} device={device} canOperate={canOperate} actionQueued={actionQueued} pilot={active} />
        <article className="panel fullWidth">
          <h2>Kondisi perangkat</h2>
          <MetricBar label="RAM bebas" value={metric?.memoryFreeBytes} total={metric?.memoryTotalBytes} />
          <MetricBar label="Storage bebas" value={metric?.storageFreeBytes} total={metric?.storageTotalBytes} />
          <dl className="facts">
            <div><dt>RAM bebas</dt><dd>{formatBytes(metric?.memoryFreeBytes)}</dd></div>
            <div><dt>Storage bebas</dt><dd>{formatBytes(metric?.storageFreeBytes)}</dd></div>
            <div><dt>Baterai</dt><dd>{metric?.batteryLevelPercent ?? "–"}{metric?.batteryLevelPercent !== undefined && "%"}</dd></div>
            <div><dt>Suhu baterai</dt><dd>{metric?.batteryTemperatureC?.toFixed(1) ?? "–"}{metric?.batteryTemperatureC !== undefined && "°C"}</dd></div>
            <div><dt>Heartbeat</dt><dd>{relativeTime(device.lastSeen)}</dd></div>
            <div><dt>Model</dt><dd>{device.model || "–"}</dd></div>
            <div><dt>Android</dt><dd>{device.androidVersion || "–"}</dd></div>
            <div><dt>SDK</dt><dd>{device.sdkVersion || "–"}</dd></div>
          </dl>
        </article>
      </section>
    </AdminShell>
  );
}

