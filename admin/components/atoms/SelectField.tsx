"use client";

import { useEffect, useId, useRef, useState, type ReactNode, Children, isValidElement, type SelectHTMLAttributes } from "react";

type Props = Omit<SelectHTMLAttributes<HTMLSelectElement>, "onChange" | "children"> & {
  children: ReactNode;
  onValueChange?: (value: string) => void;
};

export function SelectField({ children, value, defaultValue, onValueChange, disabled, required, name, id, "aria-label": ariaLabel }: Props) {
  const options = Children.toArray(children).flatMap(child => {
    if (!isValidElement<{ value: string | number; disabled?: boolean; children?: ReactNode }>(child)) return [];
    return [{ value: String(child.props.value), label: child.props.children, disabled: child.props.disabled }];
  });
  const [local, setLocal] = useState(String(defaultValue ?? options[0]?.value ?? ""));
  const selected = value === undefined ? local : String(value);
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLSpanElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const nativeSelect = useRef<HTMLSelectElement>(null);
  const listId = useId();
  const choose = (next: string) => {
    setLocal(next);
    onValueChange?.(next);
    setOpen(false);
    trigger.current?.focus();
  };
  useEffect(() => {
    const form = nativeSelect.current?.form;
    const reset = () => { if (value === undefined) setLocal(String(defaultValue ?? options[0]?.value ?? "")); };
    form?.addEventListener("reset", reset);
    return () => form?.removeEventListener("reset", reset);
  }, [value, defaultValue, options[0]?.value]);
  useEffect(() => {
    if (!open) return;
    const close = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener("pointerdown", close);
    return () => document.removeEventListener("pointerdown", close);
  }, [open]);
  useEffect(() => {
    if (!open) return;
    const list = root.current?.querySelector('[role="listbox"]');
    (list?.querySelector<HTMLButtonElement>('[aria-selected="true"]:not(:disabled)') ??
      list?.querySelector<HTMLButtonElement>("button:not(:disabled)"))?.focus();
  }, [open]);
  return <span className="vg-select" ref={root} onBlur={event => {
    if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false);
  }}>
    <button id={id} ref={trigger} type="button" className="vg-select-trigger" disabled={disabled} aria-label={ariaLabel} aria-haspopup="listbox" aria-expanded={open} aria-controls={open ? listId : undefined}
      onClick={() => setOpen(current => !current)}
      onKeyDown={event => {
        if (event.key === "ArrowDown" || event.key === "ArrowUp") { event.preventDefault(); setOpen(true); }
      }}>
      <span>{options.find(option => option.value === selected)?.label ?? "Pilih"}</span>
      <svg viewBox="0 0 20 20" width="18" height="18" aria-hidden="true"><path d="m5 7.5 5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" /></svg>
    </button>
    <select ref={nativeSelect} className="vg-select-native" name={name} value={selected} required={required} disabled={disabled} aria-hidden="true" tabIndex={-1} onChange={event => choose(event.target.value)} onInvalid={event => {
      event.preventDefault(); trigger.current?.focus(); setOpen(true);
    }}>{children}</select>
    {open && !disabled && <span className="vg-select-list" id={listId} role="listbox" aria-label={ariaLabel ?? "Pilihan"} onKeyDown={event => {
      if (event.key === "Escape") { event.preventDefault(); setOpen(false); trigger.current?.focus(); return; }
      const buttons = Array.from(event.currentTarget.querySelectorAll<HTMLButtonElement>("button:not(:disabled)"));
      const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
      if (["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) {
        event.preventDefault();
        const next = event.key === "Home" ? 0 : event.key === "End" ? buttons.length - 1 : (index + (event.key === "ArrowDown" ? 1 : -1) + buttons.length) % buttons.length;
        buttons[next]?.focus();
      }
    }}>
      {options.map(option => <button key={option.value} type="button" role="option" aria-selected={option.value === selected} disabled={option.disabled} className="vg-select-option" onClick={() => choose(option.value)}>
        <span>{option.label}</span>{option.value === selected && <span aria-hidden="true">✓</span>}
      </button>)}
    </span>}
  </span>;
}
