"use client";

import { useEffect, useId, useRef } from "react";

export function ConfirmDialog({ title, description, confirmLabel, onCancel, onConfirm, disabled }: {
  title: string; description: string; confirmLabel: string; onCancel: () => void; onConfirm: () => void; disabled?: boolean;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const cancel = useRef<HTMLButtonElement>(null);
  const titleId = useId();
  const descriptionId = useId();
  useEffect(() => {
    const element = dialog.current;
    const previous = document.activeElement as HTMLElement | null;
    element?.showModal();
    cancel.current?.focus();
    return () => { element?.close(); previous?.focus(); };
  }, []);
  return <dialog ref={dialog} className="vg-confirm-dialog" aria-labelledby={titleId} aria-describedby={descriptionId}
    onCancel={event => { event.preventDefault(); onCancel(); }}>
    <div className="vg-confirm-icon" aria-hidden="true">!</div>
    <h2 id={titleId}>{title}</h2>
    <p id={descriptionId}>{description}</p>
    <div className="vg-dialog-actions">
      <button ref={cancel} type="button" className="secondaryButton" onClick={onCancel}>Batal</button>
      <button type="button" className="dangerButton" disabled={disabled} onClick={onConfirm}>{confirmLabel}</button>
    </div>
  </dialog>;
}
