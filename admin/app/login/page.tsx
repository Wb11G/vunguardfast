"use client";

import { FormEvent, useState } from "react";

export default function LoginPage() {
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
    <main className="loginPage">
      <section className="loginPanel">
        <div className="loginIntro">
          <span className="eyebrow">Fleet operations</span>
          <h1>Perangkat siap dipantau, tindakan tetap terkendali.</h1>
          <p>VendGuard hanya menjalankan aksi aplikasi yang didaftarkan host. Semua tindakan operator dicatat.</p>
        </div>
        <form onSubmit={submit} className="loginForm">
          <div className="brand large"><span className="brandMark">VG</span><strong>VendGuard</strong></div>
          <h2>Masuk ke admin</h2>
          <label>Nama pengguna<input value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" required /></label>
          <label>Kata sandi<input value={password} onChange={(event) => setPassword(event.target.value)} type="password" autoComplete="current-password" required /></label>
          {message && <p className="errorText">{message}</p>}
          <button className="primaryButton" disabled={busy}>{busy ? "Memeriksa…" : "Masuk"}</button>
        </form>
      </section>
    </main>
  );
}

