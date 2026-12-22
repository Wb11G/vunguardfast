"use client";

import { remoteStatus } from "@/lib/remote-status";

import { type CSSProperties, type FormEvent, type KeyboardEvent, type PointerEvent, useEffect, useRef, useState } from "react";
import { ApiError, api } from "@/lib/api";
import { useScrcpy } from "@/components/useScrcpy";
import { H264Player } from "@/components/H264Player";
import { ConfirmDialog } from "@/components/molecules/ConfirmDialog";
import { SelectField } from "@/components/atoms/SelectField";
import { isConnectionOnline } from "@/lib/device-presence";
import type { ActionType, Device, DeviceAction } from "@/lib/types";

type SessionStatus = { androidConsent?: boolean; androidControl?: boolean; pathInput?: boolean; state: "PENDING" | "ACTIVE"; sequence: number; quality: number; codec?: "jpeg" | "h264"; fps?: number };
type ScreenQuality = 420 | 720 | 1080;
type RemoteConfirmation = { type: "reboot" } | { type: "lock"; sessionId: string };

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

export function ScreenSession({ device, canOperate, actionQueued, onSharingChange, pilot = false }: {
  device: Device;
  canOperate: boolean;
  pilot?: boolean;
  onSharingChange: (open: boolean) => void;
  actionQueued: (action: DeviceAction) => void;
}) {
  const [sessionId, setSessionId] = useState("");
  const [androidConsent, setAndroidConsent] = useState(false);
  const [androidControl, setAndroidControl] = useState(false);
  const viewOnly = androidConsent && !androidControl;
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
  const [keyboardInput, setKeyboardInput] = useState(true);
  const [textDraft, setTextDraft] = useState("");
  const [confirmation, setConfirmation] = useState<RemoteConfirmation | null>(null);
  const pathSupported = useRef(false);
  const pointerStart = useRef<{ x: number; y: number; time: number; pointer: number; session: string;
    lastMoveAt: number; points: Array<{x:number; y:number}> } | null>(null);
  const isTier1 = !androidConsent && (device.remoteReadiness?.captureTier === "PRIVILEGED_ROOT" ||
    device.remoteReadiness?.captureTier === "PRIVILEGED_SYSTEM");
  const remote = remoteStatus(device);
  const scrcpy = useScrcpy(device.id, canOperate);
  useEffect(() => {
    onSharingChange(Boolean(sessionId || scrcpy.session));
  }, [sessionId, scrcpy.session, onSharingChange]);
  const endpoint = "/devices/" + device.id + "/screen";
  const sessionStorageKey = "vendguard:screen:" + device.id;
  useEffect(() => {
    if (!canOperate) return;
    try {
      const saved = sessionStorage.getItem(sessionStorageKey);
      if (saved && /^[0-9a-f-]{36}$/.test(saved)) setSessionId(saved);
    } catch { /* Storage is optional. */ }
  }, [canOperate, sessionStorageKey]);
  function rememberSession(id: string) {
    try {
      if (id) sessionStorage.setItem(sessionStorageKey, id);
      else sessionStorage.removeItem(sessionStorageKey);
    } catch { /* Storage is optional. */ }
    setSessionId(id);
  }
  const lastAction = device.lastAction;
  const lastLabel = [...navigation, ...appActions].find((action) => action.type === lastAction?.type)?.label;
  const actionPending = lastAction?.status === "PENDING" || lastAction?.status === "DELIVERED";
  const canSendAction = canOperate && device.online && !actionBusy && !actionPending;
  const hasNavigation = navigation.some(({ type }) => device.allowedActions.includes(type));
  const live = Boolean(scrcpy.url) || (screenActive && frameReady);
  const connectionOnline = isConnectionOnline(device);
  const liveLabel = !connectionOnline ? "Perangkat offline" : live ? "Layar langsung" : screenActive || scrcpy.session ? "Menunggu gambar" :
    sessionId ? "Menunggu persetujuan" : "Belum aktif";

  useEffect(() => {
    if (!sessionId) return;

    let timer = 0;
    let closed = false;
    let polling = false;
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
      if (closed || polling) return;
      polling = true;
      const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(5_000)]);
      try {
        const status = await api<SessionStatus>(path, { signal });
        if (closed) return;
        pathSupported.current = status.pathInput === true;
        setAndroidConsent(status.androidConsent === true);
        setAndroidControl(status.androidControl === true);
        if (status.state === "PENDING") {
          setScreenActive(false);
          clearImage();
          setMessage(status.androidConsent ? "Ketuk notifikasi permintaan VendGuard, lalu setujui berbagi layar di Android." :
            isTier1 ? "Memulai remote sistem tanpa popup…" :
            device.remoteReadiness?.captureTier === "AUTO_CONSENT" ? "Memulai sesi otomatis di perangkat…" :
            "Menunggu persetujuan di perangkat Android.");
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
            if (status.sequence === 0) setFrameReady(false);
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
          rememberSession("");
          setScreenActive(false);
          setMessage("Sesi layar berakhir. Minta sesi baru jika diperlukan.");
          return;
        }
        setMessage("Koneksi sesi terganggu. Mencoba lagi…");
      }
      finally { polling = false; }
      if (!closed) {
        window.clearTimeout(timer);
        timer = window.setTimeout(poll, 1_000);
      }
    }

    function resumeVideo() {
      if (document.visibilityState !== "visible") return;
      window.clearTimeout(timer);
      clearImage();
      // The ongoing poll, if any, will restore the stream URL.
      timer = window.setTimeout(poll, 300);
    }
    document.addEventListener("visibilitychange", resumeVideo);
    void poll();
    return () => {
      document.removeEventListener("visibilitychange", resumeVideo);
      closed = true;
      controller.abort();
      pathSupported.current = false;
      pointerStart.current = null;
      window.clearTimeout(timer);
    };
  }, [endpoint, sessionId]);

  async function toggle(mode: "normal" | "view" | "control" = "normal") {
    setBusy(true);
    try {
      if (sessionId) {
        await api(endpoint + "/" + sessionId + "/stop", { method: "POST" });
        rememberSession("");
        setScreenActive(false);
        setImage("");
        setVideo("");
        setFrameReady(false);
        setMessage("Sesi layar dihentikan.");
      } else {
        const h264Supported = mode === "normal" && window.isSecureContext && typeof VideoDecoder !== "undefined" &&
          (await VideoDecoder.isConfigSupported({ codec: "avc1.42E01E", optimizeForLatency: true })).supported;
        const manualConsent = mode !== "normal";
        const allowTouch = mode === "control";
        const payload = manualConsent
          ? { quality, fps: targetFps, codec: h264Supported ? "h264" : "jpeg", androidConsent: true, androidControl: allowTouch }
          : { quality, fps: targetFps, codec: h264Supported ? "h264" : "jpeg" };
        const session = await api<{ id: string; quality: ScreenQuality }>(endpoint, {
          method: "POST",
          body: JSON.stringify(payload),
        });
        setAndroidConsent(manualConsent);
        setAndroidControl(allowTouch);
        rememberSession(session.id);
        setQuality(session.quality);
        setMessage(manualConsent
          ? "Ketuk notifikasi permintaan VendGuard, lalu setujui berbagi layar di Android."
          : isTier1 ? "Memulai remote sistem tanpa popup…"
          : device.remoteReadiness?.captureTier === "AUTO_CONSENT" ? "Memulai sesi otomatis di perangkat…"
          : "Menunggu persetujuan di perangkat Android.");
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

  function sendScreenPayload(payload: Record<string, unknown>) {
    if (!sessionId) return;
    void api(endpoint + "/" + sessionId + "/input", { method: "POST", body: JSON.stringify(payload) })
      .catch((error) => setMessage(error instanceof Error ? error.message : "Input layar gagal dikirim."));
  }

  function beginScreenInput(event: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    if (viewOnly || !canOperate || !sessionId || !screenActive || !frameReady || !event.isPrimary || event.button !== 0) return;
    const point = screenPoint(event);
    if (!point) return;
    pointerStart.current = { ...point, time: Date.now(), pointer: event.pointerId, session: sessionId, lastMoveAt: 0, points: [] };
    event.currentTarget.parentElement?.focus({preventScroll: true});
    event.currentTarget.setPointerCapture(event.pointerId);
    if (isTier1) {
      sendScreenPayload({ kind: "touch", action: "down", x: point.x, y: point.y });
    }
  }

  function moveScreenInput(event: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    const start = pointerStart.current;
    if (!start || event.pointerId !== start.pointer) return;
    const point = screenPoint(event);
    if (!point) return;
    if (isTier1) {
      const now = Date.now();
      if (now - start.lastMoveAt < 35) return;
      start.lastMoveAt = now;
      sendScreenPayload({ kind: "touch", action: "move", x: point.x, y: point.y });
      return;
    }
    if (!pathSupported.current) return;
    const last = start.points.at(-1) ?? start;
    if (Math.hypot(point.x - last.x, point.y - last.y) < 0.01) return;
    if (start.points.length === 32) start.points = start.points.filter((_, i) => i % 2 === 0);
    start.points.push(point);
  }

  function endScreenInput(event: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    const start = pointerStart.current;
    if (!start || event.pointerId !== start.pointer) return;
    pointerStart.current = null;
    if (!canOperate || start.session !== sessionId || !screenActive || !frameReady) return;
    const end = screenPoint(event);
    if (isTier1) {
      sendScreenPayload({ kind: "touch", action: "up", x: end ? end.x : start.x, y: end ? end.y : start.y });
      return;
    }
    if (!end) return;
    const moved = start.points.length > 1 || Math.hypot(end.x - start.x, end.y - start.y) > 0.015;
    const input = {
      kind: moved ? "swipe" : "tap", x: start.x, y: start.y,
      endX: end.x, endY: end.y,
      points: moved && start.points.length ? start.points : undefined,
      durationMs: moved ? Math.max(100, Math.min(Date.now() - start.time, 1500)) : 60,
    };
    sendScreenPayload(input);
  }

  function cancelScreenInput(event?: PointerEvent<HTMLImageElement | HTMLCanvasElement>) {
    const start = pointerStart.current;
    pointerStart.current = null;
    if (isTier1 && start && start.session === sessionId && screenActive && frameReady) {
      const point = (event ? screenPoint(event) : null) ?? start;
      sendScreenPayload({ kind: "touch", action: "cancel", x: point.x, y: point.y });
    }
  }

  async function sendAction(type: ActionType) {
    if (!canSendAction || !device.allowedActions.includes(type)) return;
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
    if (viewOnly || !canOperate || !screenActive || !sessionId || !frameReady) return;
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

  function requestAction(type: ActionType) {
    if (type === "DEVICE_OWNER_REBOOT") {
      setConfirmation({ type: "reboot" });
    } else {
      void sendAction(type);
    }
  }

  function requestHardwareKey(key: typeof hardwareKeys[number]["key"]) {
    if (key === "LOCK") {
      setConfirmation({ type: "lock", sessionId });
    } else {
      void sendHardwareKey(key);
    }
  }

  const confirmationAvailable = confirmation?.type === "reboot"
    ? canSendAction && device.allowedActions.includes("DEVICE_OWNER_REBOOT")
    : confirmation?.type === "lock" && !viewOnly && canOperate && screenActive && frameReady && Boolean(sessionId) && confirmation.sessionId === sessionId;

  function confirmRemoteAction() {
    if (!confirmation || !confirmationAvailable) return;
    setConfirmation(null);
    if (confirmation.type === "reboot") void sendAction("DEVICE_OWNER_REBOOT");
    else void sendHardwareKey("LOCK");
  }

  function handleDisplayKey(event: KeyboardEvent<HTMLElement>) {
    if (!canOperate || !screenActive || !sessionId || !frameReady) return;
    if (event.ctrlKey || event.metaKey || event.altKey) return;
    if (!keyboardInput) {
      handleShortcut(event);
      return;
    }
    const keyMap: Record<string, string> = {
      Enter: "KEYCODE_ENTER",
      Backspace: "KEYCODE_DEL",
      Delete: "KEYCODE_FORWARD_DEL",
      Tab: "KEYCODE_TAB",
      Escape: "KEYCODE_BACK",
      Home: "KEYCODE_HOME",
      ArrowUp: "KEYCODE_DPAD_UP",
      ArrowDown: "KEYCODE_DPAD_DOWN",
      ArrowLeft: "KEYCODE_DPAD_LEFT",
      ArrowRight: "KEYCODE_DPAD_RIGHT",
      PageUp: "KEYCODE_PAGE_UP",
      PageDown: "KEYCODE_PAGE_DOWN",
    };
    const mapped = keyMap[event.key];
    if (mapped) {
      event.preventDefault();
      sendScreenPayload({ kind: "keycode", keyCode: mapped });
      return;
    }
    if (event.key.length === 1 && !event.nativeEvent.isComposing) {
      event.preventDefault();
      sendScreenPayload({ kind: "text", text: event.key });
    }
  }

  function submitTextDraft(event: FormEvent) {
    event.preventDefault();
    if (!textDraft || !canOperate || !screenActive || !sessionId || !frameReady) return;
    sendScreenPayload({ kind: "text", text: textDraft.slice(0, 256) });
    setTextDraft("");
  }

  function handleShortcut(event: KeyboardEvent<HTMLElement>) {
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.repeat) return;
    const key = event.key === "Escape" ? "2" : event.key === "Home" ? "1" : event.key;
    const shortcut = hardwareKeys.find((item) => "shortcut" in item && item.shortcut === key);
    if (!shortcut) return;
    event.preventDefault();
    void sendHardwareKey(shortcut.key);
  }

  return (
    <article className={"panel fullWidth remoteConsole" + (expanded ? " expanded" : "")}>

      {confirmation && <ConfirmDialog
        title={confirmation.type === "reboot" ? "Reboot perangkat?" : "Kunci perangkat?"}
        description={!confirmationAvailable ? "Aksi tidak tersedia karena status perangkat atau sesi telah berubah." : confirmation.type === "reboot"
          ? `Perangkat ${device.name} akan dimulai ulang.` : "Sesi layar akan berhenti saat layar terkunci."}
        confirmLabel={confirmation.type === "reboot" ? "Reboot perangkat" : "Kunci perangkat"}
        disabled={!confirmationAvailable} onCancel={() => setConfirmation(null)} onConfirm={confirmRemoteAction} />}

      {pilot && <a className="vg-remote-jump" href="#vg-remote-tools">Ke kontrol sesi</a>}
      <div className="remoteLayout">
        <div className="phoneStage">
          <div className="remotePlayerHeader">
            <strong>Layar Android</strong>
            <span className="remotePlayerTitle" role="status">
              {connectionOnline && live && <span className="remoteLiveDot" aria-hidden="true" />}{liveLabel}
            </span>
            <button type="button" className="remoteExpandButton" onClick={() => setExpanded((value) => !value)}
              aria-pressed={expanded}>{expanded ? "Kecilkan" : "Perbesar"}</button>
          </div>
          <div className="phoneFrame" style={{ "--screen-ratio": screenRatio } as CSSProperties}>
            <div className="phoneBody">
              <div className="phoneTop">
                <span className="phoneDeviceName">{device.name}</span>
                <span>{!connectionOnline ? "OFFLINE" : scrcpy.url ? "SCRCPY" : sessionId && frameReady ? `${activeCodec.toUpperCase()} · ${quality}p · ${fps} / ${targetFps} FPS` : "ONLINE"}</span>
              </div>
              <div className="phoneDisplay" role="group" aria-label="Layar perangkat"
              tabIndex={!viewOnly && canOperate && screenActive && frameReady ? 0 : -1} onKeyDown={viewOnly ? undefined : handleDisplayKey}>
                {scrcpy.url ? (
                  <iframe className="scrcpyFrame" src={scrcpy.url} title="Kontrol langsung Android melalui scrcpy" />
                ) : sessionId && video ? (
                  <><H264Player src={video} targetFps={targetFps}
                    onReady={(width, height) => { setScreenRatio(width / height); setFrameReady(true); }}
                    onFps={setFps}
                    onError={(reason) => { setFrameReady(false); setVideo(""); setMessage(reason); }}
                    onPointerDown={beginScreenInput} onPointerMove={moveScreenInput} onPointerUp={endScreenInput}
                    onPointerCancel={() => cancelScreenInput()} />
                  {!frameReady && <span className="remoteFrameNotice" role="status">Menunggu gambar dari perangkat</span>}</>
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
                    }} onPointerDown={beginScreenInput} onPointerMove={moveScreenInput} onPointerUp={endScreenInput}
                    onPointerCancel={cancelScreenInput} />
                ) : (
                  <div className="phonePlaceholder">
                    <span className="phoneDisplayIcon" aria-hidden="true" />
                    <strong>{scrcpy.session ? "Menyambung scrcpy" : sessionId ? "Menunggu layar" : "Layar belum dibagikan"}</strong>
                    <small>{device.name}</small>
                    {connectionOnline && device.remoteReadiness?.hostView && !sessionId && !scrcpy.session &&
                      <small>Aplikasi · {remote.host}</small>}
                  </div>
                )}
              </div>
            </div>
          </div>
          {live && viewOnly && <p className="remotePlayerHint">Mode lihat saja (persetujuan Android).</p>}
          {live && canOperate && !viewOnly && <p className="remotePlayerHint">{isTier1 ? "Klik, drag real-time, dan ketik langsung saat bingkai fokus." : keyboardInput ? "Klik atau geser. Fokus layar untuk mengetik, Esc (Back), dan Home." : "Klik atau geser. Gerakan dikirim saat dilepas. Fokus layar untuk Home, Esc atau 3 (Recent)."}</p>}
          <nav className="phoneControls" aria-label="Tombol perangkat" onKeyDown={handleShortcut}>
            {hardwareKeys.map(({ key, label, icon, ...item }) => (
              <button key={key} type="button" aria-keyshortcuts={"shortcut" in item ? item.shortcut : undefined}
                disabled={viewOnly || !canOperate || !screenActive || !frameReady}
                onClick={() => requestHardwareKey(key)}>
                <span className="phoneControlIcon" aria-hidden="true">{icon}</span>
                <span>{label}</span>
              </button>
            ))}
            <button type="button" aria-label="Reboot Device Owner" className="phoneControlDanger"
              disabled={!canSendAction || !device.allowedActions.includes("DEVICE_OWNER_REBOOT")}
              onClick={() => requestAction("DEVICE_OWNER_REBOOT")}>
              <span className="phoneControlIcon" aria-hidden="true">↻</span><span>Reboot</span>
            </button>
          </nav>
        </div>
        <div className="remoteTools" id={pilot ? "vg-remote-tools" : undefined} tabIndex={pilot ? -1 : undefined}>
          <section aria-labelledby="remote-actions">
            <h3 id="remote-actions">Aksi tanpa video</h3>
            {connectionOnline && device.remoteReadiness?.hostView && <p aria-live="polite">Tampilan terakhir · <strong>{remote.host}</strong></p>}
            {hasNavigation
              ? <p>{device.remoteReadiness?.hostView === "BACKGROUND" ?
                device.remoteReadiness.deviceOwner && device.remoteReadiness.homeSelected ?
                  device.remoteReadiness.deviceLocked ? "Android terkunci. Buka kunci di perangkat terlebih dahulu." :
                  "Pilih Beranda aplikasi untuk menampilkan kiosk terkelola. Android 8.1+ juga dapat mencoba menyalakan layar." :
                  "Aplikasi berada di latar belakang. Periksa pengaturan beranda Android saat setup." :
                "Kontrol di sini hanya berlaku untuk aplikasi kiosk."}</p>
              : <p>Aktifkan navigasi aplikasi dari Android saat provisioning. Tombol perangkat di bawah gambar memerlukan sesi layar dan layanan aksesibilitas aktif.</p>}
            <div className="remoteActionButtons">
              {navigation.filter(({ type }) => device.allowedActions.includes(type)).map(({ type, label }) => (
                <button key={type} type="button" className="secondaryButton" disabled={!canSendAction}
                  onClick={() => void sendAction(type)}>{label}</button>
              ))}
              {appActions.filter(({ type }) => device.allowedActions.includes(type)).map(({ type, label }) => (
                <button key={type} type="button" className={type === "DEVICE_OWNER_REBOOT" ? "dangerButton" : "secondaryButton"}
                  disabled={!canSendAction} onClick={() => requestAction(type)}>{label}</button>
              ))}
            </div>
            {actionError && <p className="errorText" role="alert">{actionError}</p>}
          </section>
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
            <h3 id="remote-display">Pengaturan sesi</h3>
            {canOperate ? (
              <>
                <label className="remoteQualityLabel" htmlFor="screen-quality">Kualitas gambar
                  <SelectField id="screen-quality" aria-label="Kualitas gambar" value={quality} disabled={Boolean(sessionId) || busy}
                    onValueChange={(value) => setQuality(Number(value) as ScreenQuality)}>
                    <option value={420}>420p · hemat data</option>
                    <option value={720}>720p · seimbang</option>
                    <option value={1080}>1080p · detail tinggi</option>
                  </SelectField>
                </label>
                <small className="remoteQualityHint">Pilih kualitas dan FPS sebelum memulai sesi H.264.</small>
                <label className="remoteQualityLabel" htmlFor="screen-fps">Target FPS
                  <SelectField id="screen-fps" aria-label="Target FPS" value={targetFps} disabled={Boolean(sessionId) || busy}
                    onValueChange={(value) => setTargetFps(Number(value) as 30 | 60)}>
                    <option value={30}>30 FPS · lebih stabil</option>
                    <option value={60}>60 FPS · perangkat cepat</option>
                  </SelectField>
                </label>
                <p>{sessionId ? live ? "Layar aktif." :
                  screenActive ? "Sesi terhubung. Browser masih menunggu gambar." : "Permintaan layar dikirim." :
                  "Aktifkan Kendali Sentuh VendGuard untuk klik dan geser. Setujui berbagi layar di Android."}</p>
                <button type="button" className={sessionId ? "dangerButton" : "primaryButton"}
                  disabled={busy || scrcpy.busy || Boolean(scrcpy.session) || (!sessionId && !device.online)} onClick={() => void toggle()}>
                  {sessionId ? "Hentikan sesi layar" : "Minta sesi layar"}
                </button>
                {!sessionId && <button type="button" className="secondaryButton"
                  disabled={busy || scrcpy.busy || Boolean(scrcpy.session) || !device.online}
                  onClick={() => void toggle("view")}>Lihat layar dengan persetujuan Android (JPEG)</button>}
                {!sessionId && <button type="button" className="secondaryButton"
                  disabled={busy || scrcpy.busy || Boolean(scrcpy.session) || !device.online}
                  onClick={() => void toggle("control")}>Klik dan geser dengan persetujuan Android (JPEG)</button>}
                {viewOnly && live && <p>Mode lihat saja. Hentikan sesi, lalu pilih Klik dan geser untuk kendali.</p>}
                {live && !viewOnly && (
                  <div className="stackForm" style={{ marginTop: "0.75rem" }}>
                    <button type="button" className="secondaryButton" onClick={() => setKeyboardInput((v) => !v)}>
                      {keyboardInput ? "Mode keyboard: Aktif (klik layar untuk ketik)" : "Mode keyboard: Pintasan 1/2/3"}
                    </button>
                    <form onSubmit={submitTextDraft} style={{ display: "flex", gap: "0.5rem" }}>
                      <input value={textDraft} onChange={(event) => setTextDraft(event.target.value)}
                        placeholder="Kirim teks ke kolom fokus" maxLength={256}
                        onKeyDown={(event) => event.stopPropagation()} />
                      <button type="submit" className="secondaryButton" disabled={!textDraft}>Kirim</button>
                    </form>
                  </div>
                )}
              </>
            ) : <p>Akses layar dan aksi tersedia untuk operator dan admin.</p>}
            {message && <p className="remoteFeedback" role="status">{message}</p>}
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
