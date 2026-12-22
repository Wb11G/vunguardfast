"use client";

import { ValidatedForm } from "@/components/molecules/ValidatedForm";

import { FormEvent, useState } from "react";
import Image from "next/image";

export function LoginForm() {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setMessage("");
    const response = await fetch("/api/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username, password }),
    });
    setBusy(false);
    if (response.ok) window.location.assign("/");
    else {
      const body = await response.json().catch(() => ({ message: "Login gagal" }));
      setMessage(body.message ?? "Login gagal");
    }
  }

  return (
    <ValidatedForm onSubmit={submit} className="loginForm">
      <div className="brand"><Image className="vg-brand-logo" src="/fastmart-logo.png" width={52} height={52} alt="Fastmart" priority unoptimized /><strong>VendGuard</strong></div>
      <h1>Masuk ke konsol armada</h1>
      <label>Nama pengguna<input value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" required /></label>
      <label>Kata sandi<input value={password} onChange={(event) => setPassword(event.target.value)} type="password" autoComplete="current-password" required /></label>
      {message && <p className="errorText" role="alert">{message}</p>}
      <button className="primaryButton" disabled={busy}>{busy ? "Memeriksa…" : "Masuk"}</button>
    </ValidatedForm>
  );
}
