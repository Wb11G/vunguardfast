"use client";

import { useEffect, useId, useState } from "react";

export function ColorField({ label, value, onValueChange }: { label: string; value: string; onValueChange: (value: string) => void }) {
  const [draft, setDraft] = useState(value);
  const [open, setOpen] = useState(false);
  const id = useId();
  useEffect(() => setDraft(value), [value]);
  const valid = /^#[0-9a-fA-F]{6}$/.test(draft);
  const rgb = [1, 3, 5].map(index => Number.parseInt(value.slice(index, index + 2), 16) || 0);
  return <div className="vg-color-field">
    <label htmlFor={id}>{label}</label>
    <span className="vg-color-entry">
      <button type="button" className="vg-color-swatch" style={{ backgroundColor: value }} aria-label={`Sesuaikan warna ${label.toLowerCase()}`} aria-expanded={open} aria-controls={open ? `${id}-rgb` : undefined} onClick={() => setOpen(current => !current)} />
      <input id={id} type="text" value={draft} placeholder="#101579" maxLength={7} spellCheck={false} autoComplete="off"
        aria-invalid={!valid} onChange={event => {
          const next = event.target.value;
          setDraft(next);
          if (/^#[0-9a-fA-F]{6}$/.test(next)) onValueChange(next);
        }} />
    </span>
    {!valid && <small className="vg-form-validation" role="alert">Gunakan format #RRGGBB.</small>}
    {open && <div id={`${id}-rgb`} className="vg-color-sliders" role="group" aria-label={`Kanal warna ${label}`}>
      {["Merah", "Hijau", "Biru"].map((channel, index) => <label key={channel}>{channel} · {rgb[index]}
        <input type="range" min="0" max="255" value={rgb[index]} onChange={event => {
          const next = rgb.map((value, position) => position === index ? Number(event.target.value) : value);
          onValueChange(`#${next.map(value => value.toString(16).padStart(2, "0")).join("")}`);
        }} />
      </label>)}
      <button type="button" onClick={() => setOpen(false)}>Tutup</button>
    </div>}
  </div>;
}
