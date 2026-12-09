import { useEffect, useState } from "react";
import { ApiError, api } from "@/lib/api";

export function useScrcpy(deviceId: string, canOperate: boolean) {
  const endpoint = "/devices/" + deviceId + "/scrcpy";
  const [configured, setConfigured] = useState(false);
  const [session, setSession] = useState("");
  const [ready, setReady] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");

  useEffect(() => {
    if (!canOperate) return;
    const controller = new AbortController();
    void api<{ configured: boolean }>(endpoint, { signal: controller.signal })
      .then((data) => setConfigured(data.configured))
      .catch(() => {});
    return () => controller.abort();
  }, [canOperate, endpoint]);

  useEffect(() => {
    if (!session) return;
    const controller = new AbortController();
    const path = endpoint + "/" + session;
    let timer = 0;
    async function poll() {
      try {
        const status = await api<{ ready: boolean }>(path, { signal: controller.signal });
        if (!controller.signal.aborted) {
          setReady(status.ready);
          setMessage(status.ready ? "" : "Menyambung ke Android melalui ADB…");
        }
      } catch (error) {
        if (controller.signal.aborted) return;
        setReady(false);
        if (error instanceof ApiError && [401, 403, 404, 410].includes(error.status)) setSession("");
        setMessage(error instanceof Error ? error.message : "Sesi scrcpy tidak tersedia.");
      }
      if (!controller.signal.aborted) timer = window.setTimeout(poll, 1_000);
    }
    void poll();
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [endpoint, session]);

  async function toggle() {
    setBusy(true);
    setMessage("");
    try {
      if (session) {
        await api(endpoint + "/" + session + "/stop", { method: "POST" });
        setSession("");
        setReady(false);
      } else {
        const response = await api<{ sessionId: string }>(endpoint, { method: "POST" });
        setSession(response.sessionId);
        setMessage("Menyambung ke Android melalui ADB…");
      }
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Sesi scrcpy tidak dapat dibuka.");
    } finally {
      setBusy(false);
    }
  }

  const path = "/remote-display/" + session + "/";
  const url = ready && session ? path + "vnc.html?autoconnect=1&resize=scale&path=" + encodeURIComponent(path + "websockify") : "";
  return { configured, session, busy, message, url, toggle };
}
