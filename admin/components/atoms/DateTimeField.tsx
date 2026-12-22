"use client";

import { useId, useRef, useState } from "react";

const pad = (value: number) => String(value).padStart(2, "0");
const datePart = (date: Date) => `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
const dateTime = (date: Date) => `${datePart(date)} ${pad(date.getHours())}:${pad(date.getMinutes())}`;

function parseDateTime(value: string) {
  if (!/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$/.test(value)) return null;
  const date = new Date(value.replace(" ", "T"));
  return !Number.isNaN(date.getTime()) && dateTime(date) === value ? date : null;
}

export function DateTimeField({ name, label, required }: { name: string; label: string; required?: boolean }) {
  const [value, setValue] = useState("");
  const [open, setOpen] = useState(false);
  const [month, setMonth] = useState(() => new Date());
  const [day, setDay] = useState("");
  const [hour, setHour] = useState("00");
  const [minute, setMinute] = useState("00");
  const input = useRef<HTMLInputElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const id = useId();
  const monthStart = new Date(month.getFullYear(), month.getMonth(), 1);
  const days = new Date(month.getFullYear(), month.getMonth() + 1, 0).getDate();
  const candidate = `${day} ${hour.padStart(2, "0")}:${minute.padStart(2, "0")}`;
  const validCandidate = /^\d{1,2}$/.test(hour) && /^\d{1,2}$/.test(minute) && Boolean(parseDateTime(candidate));

  function update(next: string) {
    setValue(next);
    input.current?.setCustomValidity(next && !parseDateTime(next) ? "Masukkan tanggal dan waktu yang valid (YYYY-MM-DD HH:mm)." : "");
  }

  function toggle() {
    if (open) { setOpen(false); return; }
    const initial = parseDateTime(value) ?? new Date();
    setMonth(initial);
    setDay(datePart(initial));
    setHour(pad(initial.getHours()));
    setMinute(pad(initial.getMinutes()));
    setOpen(true);
  }

  function changeMonth(offset: number) {
    setMonth(current => new Date(current.getFullYear(), current.getMonth() + offset, 1));
  }

  return <div className="vg-date-field" onKeyDown={event => {
    if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); setOpen(false); trigger.current?.focus(); }
    if (event.key === "Enter" && event.target instanceof HTMLInputElement && event.target.closest(".vg-calendar")) event.preventDefault();
  }}>
    <label htmlFor={id}>{label}</label>
    <div className="vg-date-entry">
      <input id={id} ref={input} name={name} type="text" required={required} value={value} placeholder="YYYY-MM-DD HH:mm"
        autoComplete="off" aria-describedby={`${id}-hint`} onChange={event => update(event.target.value)} />
      <button ref={trigger} type="button" className="secondaryButton" aria-label={`Pilih ${label.toLowerCase()}`} aria-expanded={open} aria-controls={open ? `${id}-calendar` : undefined} onClick={toggle}>
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" aria-hidden="true"><rect x="3" y="5" width="18" height="16" rx="2"/><path d="M7 3v4M17 3v4M3 10h18"/></svg>
      </button>
    </div>
    <small id={`${id}-hint`}>Tanggal dan waktu lokal (YYYY-MM-DD HH:mm).</small>
    {open && <div className="vg-calendar" id={`${id}-calendar`} role="group" aria-label="Pilih tanggal dan waktu">
      <div className="vg-calendar-header">
        <button type="button" className="secondaryButton" aria-label="Bulan sebelumnya" onClick={() => changeMonth(-1)}>‹</button>
        <strong aria-live="polite">{month.toLocaleDateString("id-ID", { month: "long", year: "numeric" })}</strong>
        <button type="button" className="secondaryButton" aria-label="Bulan berikutnya" onClick={() => changeMonth(1)}>›</button>
      </div>
      <div className="vg-calendar-grid">
        {["Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab"].map(weekday => <small key={weekday}>{weekday}</small>)}
        {Array.from({ length: monthStart.getDay() }, (_, index) => <span key={`empty-${index}`} />)}
        {Array.from({ length: days }, (_, index) => {
          const date = new Date(month.getFullYear(), month.getMonth(), index + 1);
          const selected = day === datePart(date);
          return <button key={index} type="button" aria-pressed={selected} aria-label={date.toLocaleDateString("id-ID", { dateStyle: "full" })} onClick={() => setDay(datePart(date))}>{index + 1}</button>;
        })}
      </div>
      <div className="vg-calendar-time">
        <label>Jam (0–23)<input inputMode="numeric" maxLength={2} value={hour} onChange={event => setHour(event.target.value)} /></label>
        <label>Menit (0–59)<input inputMode="numeric" maxLength={2} value={minute} onChange={event => setMinute(event.target.value)} /></label>
      </div>
      <div className="vg-dialog-actions">
        <button type="button" className="secondaryButton" onClick={() => { setOpen(false); trigger.current?.focus(); }}>Batal</button>
        <button type="button" className="primaryButton" disabled={!validCandidate} onClick={() => { update(candidate); setOpen(false); trigger.current?.focus(); }}>Terapkan</button>
      </div>
    </div>}
  </div>;
}
