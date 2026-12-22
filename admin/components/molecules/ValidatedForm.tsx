"use client";

import { useState, type FormEvent, type FormHTMLAttributes } from "react";

type Field = HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement;

function fieldMessage(field: Field) {
  const label = field.closest(".vg-select")?.querySelector("button")?.getAttribute("aria-label") ||
    field.getAttribute("aria-label") || field.labels?.[0]?.textContent?.trim() || "Kolom ini";
  const validity = field.validity;
  if (validity.customError) return field.validationMessage;
  if (validity.valueMissing) return `${label} wajib diisi.`;
  if (field instanceof HTMLInputElement) {
    if (validity.tooShort) return `${label} minimal ${field.minLength} karakter.`;
    if (validity.tooLong) return `${label} maksimal ${field.maxLength} karakter.`;
    if (validity.rangeUnderflow) return `${label} minimal ${field.min}.`;
    if (validity.rangeOverflow) return `${label} maksimal ${field.max}.`;
  }
  return `${label} memiliki format atau nilai yang tidak valid.`;
}

export function ValidatedForm({ children, onSubmit, ...props }: FormHTMLAttributes<HTMLFormElement>) {
  const [error, setError] = useState("");

  function submit(event: FormEvent<HTMLFormElement>) {
    const invalid = Array.from(event.currentTarget.elements).find((element): element is Field =>
      (element instanceof HTMLInputElement || element instanceof HTMLSelectElement || element instanceof HTMLTextAreaElement) &&
      element.willValidate && !element.validity.valid);
    if (invalid) {
      event.preventDefault();
      setError(fieldMessage(invalid));
      (invalid.closest(".vg-select")?.querySelector("button") ?? invalid).focus();
      return;
    }
    setError("");
    onSubmit?.(event);
  }

  return <form {...props} noValidate onSubmit={submit}>
    {children}
    {error && <p className="vg-form-validation" role="alert">{error}</p>}
  </form>;
}
