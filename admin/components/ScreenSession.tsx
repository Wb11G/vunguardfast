"use client";

import { type CSSProperties, type KeyboardEvent, type PointerEvent, useEffect, useRef, useState } from "react";
import { ApiError, api } from "@/lib/api";
import { useScrcpy } from "@/components/useScrcpy";
import { H264Player } from "@/components/H264Player";
import type { ActionType, Device, DeviceAction } from "@/lib/types";

type SessionStatus = { state: "PENDING" | "ACTIVE"; sequence: number; quality: number; codec?: "jpeg" | "h264"; fps?: number };
type ScreenQuality = 420 | 720 | 1080;

const navigation = [
  { type: "KIOSK_BACK", label: "Kembali aplikasi" },
  { type: "KIOSK_HOME", label: "Beranda aplikasi" },
  { type: "KIOSK_DIAGNOSTICS", label: "Diagnostik" },
] satisfies Array<{ type: ActionType; label: string }>;

const hardwareKeys = [
  { key: "HOME", label: "Home", icon: "⌂", shortcut: "1" },
  { key: "BACK", label: "Back", icon: "←", shortcut: "2" },
  { key: "APP_SWITCH", label: "Recent", icon: "▣", shortcut: "3" },
  { key: "VOLUME_UP", label: "Vol +", icon: "+" },
  { key: "VOLUME_DOWN", label: "Vol −", icon: "−" },
  { key: "LOCK", label: "Lock", icon: "▢" },
] as const;

const appActions = [
  { type: "OPEN_MAINTENANCE", label: "Buka pemeliharaan" },
  { type: "REFRESH_STATUS", label: "Perbarui status" },
  { type: "DEVICE_OWNER_REBOOT", label: "Reboot Device Owner" },
] satisfies Array<{ type: ActionType; label: string }>;

const actionStatus: Record<DeviceAction["status"], string> = {
  PENDING: "Menunggu perangkat",
  DELIVERED: "Sedang dijalankan",
  SUCCEEDED: "Berhasil",
  FAILED: "Gagal",
  EXPIRED: "Kedaluwarsa",
};

export function ScreenSession({ device, canOperate, actionQueued, pilot = false }: {
  device: Device;
  canOperate: boolean;
  pilot?: boolean;
  actionQueued: (action: DeviceAction) => void;
}) {
  const [sessionId, setSessionId] = useState("");
  const [image, setImage] = useState("");
  const [video, setVideo] = useState("");
  const [frameReady, setFrameReady] = useState(false);
  const [quality, setQuality] = useState<ScreenQuality>(720);
  const [targetFps, setTargetFps] = useState<30 | 60>(30);
  const [activeCodec, setActiveCodec] = useState<"jpeg" | "h264">("jpeg");
  const [fps, setFps] = useState(0);
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [actionBusy, setActionBusy] = useState(false);
  const [actionError, setActionError] = useState("");
  const [screenActive, setScreenActive] = useState(false);
  const [screenRatio, setScreenRatio] = useState(9 / 16);
  const [expanded, setExpanded] = useState(false);
  const pointerStart = useRef<{ x: number; y: number; time: number } | null>(null);
  const scrcpy = useScrcpy(device.id, canOperate);
  const endpoint = "/devices/" + device.id + "/screen";
  const lastAction = device.lastAction;
  const lastLabel = [...navigation, ...appActions].find((action) => action.type === lastAction?.type)?.label;
  const actionPending = lastAction?.status === "PENDING" || lastAction?.status === "DELIVERED";
  const canSendAction = canOperate && device.online && !actionBusy && !actionPending;
  const hasNavigation = navigation.some(({ type }) => device.allowedActions.includes(type));
  const live = Boolean(scrcpy.url) || (screenActive && frameReady);
  const liveLabel = live ? "Layar langsung" : screenActive || scrcpy.session ? "Menunggu gambar" :
    sessionId ? "Menunggu persetujuan" : "Layar belum dibagikan";

  useEffect(() => {
    if (!sessionId) return;

    let timer = 0;
    let closed = false;
    let previousSequence = 0;
    let previousAt = 0;
    const controller = new AbortController();
    const path = endpoint + "/" + sessionId;

    function clearImage() {
      setImage("");
      setVideo("");
      setFrameReady(false);
      setFps(0);
    }

    async function poll() {
      const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(5_000)]);
      try {
        const status = await api<SessionStatus>(path, { signal });
        if (closed) return;
        if (status.state === "PENDING") {
          setScreenActive(false);
          clearImage();
          setMessage("Menunggu persetujuan di perangkat Android.");
        } else {
          setScreenActive(true);
          setQuality(status.quality as ScreenQuality);
          setTargetFps(status.fps === 60 ? 60 : 30);
          setActiveCodec(status.codec === "h264" ? "h264" : "jpeg");
          if (status.codec === "h264") {
            setImage("");
            setVideo((current) => current || "/api/backend/api/v1" + path + "/h264?keepalive=1");
          } else {
            setVideo("");
            setImage((current) => current || "/api/backend/api/v1" + path + "/stream");
            setFrameReady(status.sequence > 0);
          }
          setMessage(status.sequence > 0 ? "Layar sedang dibagikan." : "Sesi aktif. Menunggu gambar dari Android.");
        }
        const now = performance.now();
        if (status.codec !== "h264" && previousAt && status.sequence >= previousSequence && status.sequence > 0) {
          setFps(Math.round((status.sequence - previousSequence) * 1000 / (now - previousAt)));
        }
        previousSequence = status.sequence;
        previousAt = now;
      } catch (error) {
        if (closed) return;
        if (error instanceof ApiError && [403, 404, 410].includes(error.status)) {
          clearImage();
          setSessionId("");
          setScreenActive(false);
          setMessage("Sesi layar berakhir. Minta sesi baru jika diperlukan.");
          return;
        }
        setMessage("Koneksi sesi terganggu. Mencoba lagi…");
      }
      if (!closed) timer = window.setTimeout(poll, 1_000);
    }

    void poll();
    return () => {
      closed = true;
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [endpoint, sessionId]);

  async function toggle() {
    setBusy(true);
    try {
      if (sessionId) {
        await api(endpoint + "/" + sessionId + "/stop", { method: "POST" });
        setSessionId("");
        setScreenActive(false);
        setImage("");
        setVideo("");
        setFrameReady(false);
        setMessage("Sesi layar dihentikan.");
      } else {
        const h264Supported = window.isSecureContext && typeof VideoDecoder !== "undefined" &&
          (await VideoDecoder.isConfigSupported({ codec: "avc1.42E01E", optimizeForLatency: true })).supported;
        const session = await api<{ id: string; quality: ScreenQuality; fps: number }>(endpoint, {
          method: "POST", body: JSON.stringify({ quality, fps: targetFps, codec: h264Supported ? "h264" : "jpeg" }),
        });
        setSessionId(session.id);
        setQuality(session.quality);
        setMessage("Menunggu persetujuan di perangkat Android.");
      }
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Permintaan gagal.");
    } finally {
      setBusy(false);
    }
  }

  function screenPoint(event: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    const element = event.currentTarget;
    const rect = element.getBoundingClientRect();
    const sourceWidth = element instanceof HTMLImageElement ? element.naturalWidth : element.width;
    const sourceHeight = element instanceof HTMLImageElement ? element.naturalHeight : element.height;
    if (!sourceWidth || !sourceHeight) return null;
    const scale = Math.min(rect.width / sourceWidth, rect.height / sourceHeight);
    const width = sourceWidth * scale;
    const height = sourceHeight * scale;
    const x = (event.clientX - rect.left - (rect.width - width) / 2) / width;
    const y = (event.clientY - rect.top - (rect.height - height) / 2) / height;
    return Number.isFinite(x) && Number.isFinite(y) && x >= 0 && x <= 1 && y >= 0 && y <= 1 ? { x, y } : null;
  }

  function beginScreenInput(event: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    if (!screenActive || !frameReady) return;
    const point = screenPoint(event);
    if (!point) return;
    pointerStart.current = { ...point, time: Date.now() };
    event.currentTarget.setPointerCapture(event.pointerId);
  }

  function endScreenInput(event: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    const start = pointerStart.current;
    pointerStart.current = null;
    if (!start || !screenActive || !frameReady) return;
    const end = screenPoint(event);
    if (!end) return;
    const moved = Math.hypot(end.x - start.x, end.y - start.y) > 0.015;
    const input = {
      kind: moved ? "swipe" : "tap", x: start.x, y: start.y,
      endX: end.x, endY: end.y,
      durationMs: moved ? Math.max(100, Math.min(Date.now() - start.time, 1500)) : 60,
    };
    void api(endpoint + "/" + sessionId + "/input", { method: "POST", body: JSON.stringify(input) })
      .catch((error) => setMessage(error instanceof Error ? error.message : "Input layar gagal dikirim."));
  }

  async function sendAction(type: ActionType) {
    if (!canSendAction || !device.allowedActions.includes(type)) return;
    if (type === "DEVICE_OWNER_REBOOT" && !window.confirm("Reboot perangkat terkelola ini?")) return;
    setActionBusy(true);
    setActionError("");
    try {
      const action = await api<DeviceAction>("/devices/" + device.id + "/actions", {
        method: "POST",
        body: JSON.stringify({ type }),
      });
      actionQueued(action);
    } catch (error) {
      setActionError(error instanceof Error ? error.message : "Aksi gagal dikirim.");
    } finally {
      setActionBusy(false);
    }
  }

  async function sendHardwareKey(key: typeof hardwareKeys[number]["key"]) {
    if (!canOperate || !screenActive || !sessionId || !frameReady) return;
    if (key === "LOCK" && !window.confirm("Kunci perangkat? Sesi layar akan berhenti saat layar terkunci.")) return;
    try {
      await api(endpoint + "/" + sessionId + "/input", {
        method: "POST",
        body: JSON.stringify({ kind: "key", key }),
      });
      setMessage("Tombol " + hardwareKeys.find((item) => item.key === key)?.label + " dikirim.");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Tombol perangkat gagal dikirim.");
    }
  }

  function handleShortcut(event: KeyboardEvent<HTMLElement>) {
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.repeat) return;
    const shortcut = hardwareKeys.find((item) => "shortcut" in item && item.shortcut === event.key);
    if (!shortcut) return;
    event.preventDefault();
    void sendHardwareKey(shortcut.key);
  }

  return (
    <article className={"panel fullWidth remoteConsole" + (expanded ? " expanded" : "")}>
      <h2>Remote kiosk</h2>
      {pilot && <a className="vg-remote-jump" href="#vg-remote-tools">Ke kontrol sesi</a>}
      <div className="remoteLayout">
        <div className="phoneStage">
          <div className="remotePlayerHeader">
            {pilot ? <span className="remotePlayerTitle" role="status">
              {live && <span className="remoteLiveDot" aria-hidden="true" />}{liveLabel}
            </span> : <span className="remotePlayerTitle"><span className="remoteLiveDot" aria-hidden="true" />Layar nyata (Live)</span>}
            <button type="button" className="remoteExpandButton" onClick={() => setExpanded((value) => !value)}
              aria-pressed={expanded}>{expanded ? "Kecilkan" : "Perbesar"}</button>
          </div>
          <div className="phoneFrame" style={{ "--screen-ratio": screenRatio } as CSSProperties}>
            <div className="phoneBody">
              <div className="phoneTop">
                <span className="phoneDeviceName">{device.name}</span>
                <span>{scrcpy.url ? "SCRCPY" : sessionId && frameReady ? `${activeCodec.toUpperCase()} · ${quality}p · ${fps} / ${targetFps} FPS` : device.online ? "ONLINE" : "OFFLINE"}</span>
              </div>
              <div className="phoneDisplay" aria-label="Layar perangkat">
                {scrcpy.url ? (
                  <iframe className="scrcpyFrame" src={scrcpy.url} title="Kontrol langsung Android melalui scrcpy" />
                ) : sessionId && video ? (
                  <H264Player src={video}
                    onReady={(width, height) => { setScreenRatio(width / height); setFrameReady(true); }}
                    onFps={setFps}
                    onError={(reason) => { setFrameReady(false); setVideo(""); setMessage(reason); }}
                    onPointerDown={beginScreenInput} onPointerUp={endScreenInput}
                    onPointerCancel={() => { pointerStart.current = null; }} />
                ) : sessionId && image ? (
                  // eslint-disable-next-line @next/next/no-img-element -- Frame is an authenticated, short-lived blob.
                  <img className="screenFrame" src={image} alt="Tampilan langsung layar perangkat"
                    draggable={false} onLoad={(event) => {
                      const { naturalWidth, naturalHeight } = event.currentTarget;
                      if (naturalWidth > 0 && naturalHeight > 0) setScreenRatio(naturalWidth / naturalHeight);
                      setFrameReady(true);
                    }} onError={() => {
                      setFrameReady(false);
                      setImage("");
                      setMessage("Aliran gambar terputus. Menyambung ulang…");
                    }} onPointerDown={beginScreenInput} onPointerUp={endScreenInput}
                    onPointerCancel={() => { pointerStart.current = null; }} />
                ) : (
                  <div className="phonePlaceholder">
                    <span className="phoneDisplayIcon" aria-hidden="true" />
                    <strong>{scrcpy.session ? "Menyambung scrcpy" : sessionId ? "Menunggu layar" : "Layar belum dibagikan"}</strong>
                    <small>{device.name}</small>
                  </div>
                )}
              </div>
            </div>
          </div>
          <p className="remotePlayerHint">Klik atau geser langsung di gambar untuk mengontrol perangkat.</p>
          <nav className="phoneControls" aria-label="Tombol perangkat" onKeyDown={handleShortcut}>
            {hardwareKeys.map(({ key, label, icon, ...item }) => (
              <button key={key} type="button" title={label} aria-keyshortcuts={"shortcut" in item ? item.shortcut : undefined}
                disabled={!canOperate || !screenActive || !frameReady}
                onClick={() => void sendHardwareKey(key)}>
                <span className="phoneControlIcon" aria-hidden="true">{icon}</span>
                <span>{label}</span>
              </button>
            ))}
            <button type="button" title="Reboot Device Owner" className="phoneControlDanger"
              disabled={!canSendAction || !device.allowedActions.includes("DEVICE_OWNER_REBOOT")}
              onClick={() => void sendAction("DEVICE_OWNER_REBOOT")}>
              <span className="phoneControlIcon" aria-hidden="true">↻</span><span>Reboot</span>
            </button>
          </nav>
        </div>
        <div className="remoteTools" id={pilot ? "vg-remote-tools" : undefined} tabIndex={pilot ? -1 : undefined}>
          {scrcpy.configured && canOperate && (
            <section aria-labelledby="remote-scrcpy">
              <h3 id="remote-scrcpy">Kontrol langsung</h3>
              <p>Sesi scrcpy memakai koneksi ADB yang sudah diotorisasi. Klik di bingkai untuk mengirim input mouse atau keyboard.</p>
              <button type="button" className={scrcpy.session ? "secondaryButton" : "primaryButton"}
                disabled={scrcpy.busy || busy || Boolean(sessionId)} onClick={() => void scrcpy.toggle()}>
                {scrcpy.session ? "Hentikan kontrol" : "Mulai kontrol scrcpy"}
              </button>
              {scrcpy.message && <p className="remoteFeedback" role="status">{scrcpy.message}</p>}
            </section>
          )}
          <section aria-labelledby="remote-display">
            <h3 id="remote-display">Layar langsung</h3>
            {canOperate ? (
              <>
                <label className="remoteQualityLabel" htmlFor="screen-quality">Kualitas gambar
                  <select id="screen-quality" value={quality} disabled={Boolean(sessionId) || busy}
                    onChange={(event) => setQuality(Number(event.target.value) as ScreenQuality)}>
                    <option value={420}>420p · hemat data</option>
                    <option value={720}>720p · seimbang</option>
                    <option value={1080}>1080p · detail tinggi</option>
                  </select>
                </label>
                <small className="remoteQualityHint">Pilih sebelum meminta sesi. Kualitas tinggi memerlukan jaringan dan perangkat lebih cepat.</small>
                <label className="remoteQualityLabel" htmlFor="screen-fps">Target FPS
                  <select id="screen-fps" value={targetFps} disabled={Boolean(sessionId) || busy}
                    onChange={(event) => setTargetFps(Number(event.target.value) as 30 | 60)}>
                    <option value={30}>30 FPS · lebih stabil</option>
                    <option value={60}>60 FPS · perangkat cepat</option>
                  </select>
                </label>
                <p>Setujui dialog layar Android. Untuk klik dan geser, aktifkan Kendali sentuh VendGuard sekali di Pengaturan Aksesibilitas perangkat.</p>
                <button type="button" className={sessionId ? "secondaryButton" : "primaryButton"}
                  disabled={busy || scrcpy.busy || Boolean(scrcpy.session) || (!sessionId && !device.online)} onClick={() => void toggle()}>
                  {sessionId ? "Hentikan sesi layar" : "Minta sesi layar"}
                </button>
              </>
            ) : <p>Akses layar dan aksi tersedia untuk operator dan admin.</p>}
            {message && <p className="remoteFeedback" role="status">{message}</p>}
          </section>
          <section aria-labelledby="remote-actions">
            <h3 id="remote-actions">Aksi aplikasi</h3>
            {hasNavigation
              ? <p>Tombol Home, Back, dan Recent di bawah gambar mengontrol perangkat selama sesi layar aktif. Navigasi aplikasi berikut tetap dapat dipakai tanpa sesi layar.</p>
              : <p>Aktifkan navigasi aplikasi dari Android saat provisioning. Tombol perangkat di bawah gambar memerlukan sesi layar dan layanan aksesibilitas aktif.</p>}
            <div className="remoteActionButtons">
              {navigation.filter(({ type }) => device.allowedActions.includes(type)).map(({ type, label }) => (
                <button key={type} type="button" className="secondaryButton" disabled={!canSendAction}
                  onClick={() => void sendAction(type)}>{label}</button>
              ))}
              {appActions.filter(({ type }) => device.allowedActions.includes(type)).map(({ type, label }) => (
                <button key={type} type="button" className={type === "DEVICE_OWNER_REBOOT" ? "dangerButton" : "secondaryButton"}
                  disabled={!canSendAction} onClick={() => void sendAction(type)}>{label}</button>
              ))}
            </div>
            {actionError && <p className="errorText" role="alert">{actionError}</p>}
          </section>
          <section aria-labelledby="remote-last-action">
            <h3 id="remote-last-action">Aksi terakhir</h3>
            <div className="remoteLastAction" role="status">
              {lastAction ? (
                <><strong>{lastLabel ?? lastAction.type}</strong><span>{actionStatus[lastAction.status]}</span>
                  {lastAction.resultMessage && <small>{lastAction.resultMessage}</small>}</>
              ) : <span>Belum ada aksi.</span>}
            </div>
          </section>
        </div>
      </div>
    </article>
  );
}
