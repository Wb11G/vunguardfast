"use client";

import { useEffect, useState } from "react";
import type { DevicePresence, PresenceSnapshot } from "@/lib/device-presence";

const empty: PresenceSnapshot = {};

export function useLivePresence(enabled: boolean): PresenceSnapshot {
  const [snapshot, setSnapshot] = useState<PresenceSnapshot>(empty);

  useEffect(() => {
    if (!enabled) {
      setSnapshot(empty);
      return;
    }
    const stream = new EventSource("/api/backend/api/v1/devices/presence");
    let expiry = 0;
    function markFresh() {
      window.clearTimeout(expiry);
      expiry = window.setTimeout(() => setSnapshot(empty), 4_000);
    }
    stream.onmessage = event => {
      try {
        const entries = JSON.parse(event.data) as DevicePresence[];
        if (!Array.isArray(entries)) return;
        setSnapshot(Object.fromEntries(entries.map(entry => [entry.id, entry])));
        markFresh();
      } catch {
        // Keep the regular devices API available if the stream is interrupted.
      }
    };
    stream.addEventListener("ping", markFresh);
    return () => {
      stream.close();
      window.clearTimeout(expiry);
    };
  }, [enabled]);

  return snapshot;
}
