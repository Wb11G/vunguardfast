"use client";

import { type PointerEvent, useEffect, useRef } from "react";

type Props = {
  src: string;
  targetFps: 30 | 60;
  onPointerMove: (event: PointerEvent<HTMLCanvasElement>) => void;
  onReady: (width: number, height: number) => void;
  onFps: (fps: number) => void;
  onError: (message: string) => void;
  onPointerDown: (event: PointerEvent<HTMLCanvasElement>) => void;
  onPointerUp: (event: PointerEvent<HTMLCanvasElement>) => void;
  onPointerCancel: () => void;
};

function codecFromAnnexB(bytes: Uint8Array): string | null {
  for (let i = 0; i + 7 < bytes.length; i++) {
    const start = bytes[i] === 0 && bytes[i + 1] === 0 &&
      (bytes[i + 2] === 1 || (bytes[i + 2] === 0 && bytes[i + 3] === 1));
    if (!start) continue;
    const nal = i + (bytes[i + 2] === 1 ? 3 : 4);
    if ((bytes[nal] & 31) !== 7) continue;
    return "avc1." + Array.from(bytes.subarray(nal + 1, nal + 4))
      .map((n) => n.toString(16).padStart(2, "0")).join("");
  }
  return null;
}

export function H264Player({ src, targetFps, onPointerMove, onReady, onFps, onError, onPointerDown, onPointerUp, onPointerCancel }: Props) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const callbacks = useRef({ onReady, onFps, onError });
  callbacks.current = { onReady, onFps, onError };

  useEffect(() => {
    const controller = new AbortController();
    let decoder: VideoDecoder | undefined;
    let closed = false;
    let ready = false;
    let decoded = 0;
    let measuredAt = performance.now();
    let lastPacketAt = measuredAt;
    const startedAt = measuredAt;
    const fpsTimer = window.setInterval(() => {
      const now = performance.now();
      if (!closed && (now - lastPacketAt > 15_000 || (!ready && now - startedAt > 12_000))) {
        callbacks.current.onError("Menunggu gambar pertama. Menyambung ulang…");
        return;
      }
      if (!closed) callbacks.current.onFps(Math.round(decoded * 1000 / Math.max(1, now - measuredAt)));
      measuredAt = now;
      decoded = 0;
    }, 1_000);

    async function play() {
      if (!window.isSecureContext || typeof VideoDecoder === "undefined") {
        throw new Error("Video H.264 perlu browser yang mendukung WebCodecs melalui HTTPS atau localhost.");
      }
      const response = await fetch(src, { cache: "no-store", signal: controller.signal });
      if (!response.ok || !response.body) throw new Error(`Koneksi video gagal (${response.status}).`);
      decoder = new VideoDecoder({
        output: (frame) => {
          try {
            const view = canvas.current;
            if (!view || closed) return;
            if (!ready || view.width !== frame.displayWidth || view.height !== frame.displayHeight) {
              view.width = frame.displayWidth;
              view.height = frame.displayHeight;
              callbacks.current.onReady(view.width, view.height);
              ready = true;
            }
            view.getContext("2d", { alpha: false })?.drawImage(frame, 0, 0, view.width, view.height);
            decoded++;
          } finally { frame.close(); }
        },
        error: (error) => { if (!closed) callbacks.current.onError(`Decoder video gagal: ${error.message}`); },
      });
      const reader = response.body.getReader();
      let pending = new Uint8Array(0);
      let needsKey = true;
      let configured = false;
      let currentConfig: VideoDecoderConfig | undefined;
      let timestamp = 0;
      while (!closed) {
        const { done, value } = await reader.read();
        if (done) throw new Error("Aliran video terputus.");
        if (!value) continue;
        lastPacketAt = performance.now();
        const joined = new Uint8Array(pending.length + value.length);
        joined.set(pending);
        joined.set(value, pending.length);
        let offset = 0;
        while (joined.length - offset >= 5) {
          const size = new DataView(joined.buffer, joined.byteOffset + offset, 4).getUint32(0);
          if (size === 0 && joined[offset + 4] === 0) {
            offset += 5;
            continue;
          }
          if (size < 1 || size > 1_048_576) throw new Error("Paket video tidak valid.");
          if (joined.length - offset < size + 5) break;
          const key = joined[offset + 4] === 1;
          const bytes = joined.subarray(offset + 5, offset + 5 + size);
          offset += size + 5;
          if (!configured && key) {
            const codec = codecFromAnnexB(bytes);
            if (!codec) throw new Error("Parameter H.264 tidak tersedia pada keyframe.");
            const config: VideoDecoderConfig = { codec, optimizeForLatency: true, hardwareAcceleration: "prefer-hardware" };
            if (!(await VideoDecoder.isConfigSupported(config)).supported) throw new Error(`Browser tidak mendukung ${codec}.`);
            if (closed) return;
            decoder.configure(config);
            currentConfig = config;
            configured = true;
          }
          if (!configured) continue;
          if (decoder.decodeQueueSize > 8) {
            decoder.reset();
            if (currentConfig) decoder.configure(currentConfig);
            needsKey = true;
          }
          if (needsKey && !key) continue;
          if (key) needsKey = false;
          timestamp += Math.round(1_000_000 / targetFps);
          decoder.decode(new EncodedVideoChunk({ type: key ? "key" : "delta", timestamp, data: bytes }));
        }
        pending = joined.slice(offset);
      }
    }

    void play().catch((error) => {
      if (!closed && !controller.signal.aborted) callbacks.current.onError(error instanceof Error ? error.message : "Video terputus.");
    });
    return () => {
      closed = true;
      controller.abort();
      window.clearInterval(fpsTimer);
      if (decoder && decoder.state !== "closed") decoder.close();
    };
  }, [src, targetFps]);

  return <canvas ref={canvas} className="screenFrame" aria-label="Tampilan langsung layar perangkat"
    onPointerMove={onPointerMove} onPointerDown={onPointerDown} onPointerUp={onPointerUp} onPointerCancel={onPointerCancel} />;
}
