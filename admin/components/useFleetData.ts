"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { api } from "@/lib/api";
import type { Device, Location } from "@/lib/types";
import { useLivePresence } from "@/components/useLivePresence";
import { withDevicePresence } from "@/lib/device-presence";

export function useFleetData(enabled: boolean, includeLocations = false) {
  const [rawDevices, setDevices] = useState<Device[]>([]);
  const presence = useLivePresence(enabled);
  const devices = useMemo(() => rawDevices.map(device => withDevicePresence(device, presence)), [rawDevices, presence]);
  const [locations, setLocations] = useState<Location[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [error, setError] = useState("");
  const request = useRef(0);
  const reload = useCallback(async () => {
    if (!enabled) return;
    const current = ++request.current;
    try {
      const [list, sites] = await Promise.all([
        api<Device[]>("/devices"),
        includeLocations ? api<Location[]>("/locations") : Promise.resolve([]),
      ]);
      if (current !== request.current) return;
      setDevices(list);
      setLocations(sites);
      setLoaded(true);
      setError("");
    } catch (reason) {
      if (current === request.current) setError(reason instanceof Error ? reason.message : "Gagal memuat armada.");
    }
  }, [enabled, includeLocations]);
  useEffect(() => {
    if (!enabled) return;
    void reload();
    const timer = window.setInterval(() => { if (!document.hidden) void reload(); }, 15000);
    window.addEventListener("focus", reload);
    return () => {
      request.current++;
      window.clearInterval(timer);
      window.removeEventListener("focus", reload);
    };
  }, [enabled, reload]);
  return { devices, locations, loaded, error, reload };
}
