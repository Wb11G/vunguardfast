"use client";

import { FormEvent, useEffect, useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { useSession } from "@/components/useSession";
import { api } from "@/lib/api";
import type { Role, User } from "@/lib/types";

export default function UsersPage() {
  const { user, loading } = useSession();
  const [users, setUsers] = useState<User[]>([]);
  const [message, setMessage] = useState("");
  const load = () => api<User[]>("/users").then(setUsers);
  useEffect(() => { if (user?.role === "ADMIN") load().catch((error) => setMessage(error.message)); }, [user]);

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    await api("/users", {
      method: "POST",
      body: JSON.stringify({
        username: data.get("username"),
        password: data.get("password"),
        role: data.get("role") as Role,
      }),
    });
    form.reset();
    setMessage("Akun dibuat.");
    await load();
  }

  if (loading || !user) return <div className="centerMessage">Memuat akun…</div>;
  return (
    <AdminShell user={user}>
      <header className="pageHeader"><div><span className="eyebrow">RBAC</span><h1>Akun operator</h1><p>ADMIN mengelola, OPERATOR menjalankan aksi, VIEWER hanya membaca.</p></div></header>
      {message && <p className="infoBanner">{message}</p>}
      <section className="inventoryGrid">
        <article className="panel">
          <h2>Akun aktif</h2>
          <div className="recordList">{users.map((entry) => <div key={entry.id}><strong>{entry.username}</strong><span>{entry.role}</span></div>)}</div>
        </article>
        <article className="panel">
          <h2>Buat akun</h2>
          <form className="stackForm" onSubmit={(event) => create(event).catch((error) => setMessage(error.message))}>
            <input name="username" placeholder="Nama pengguna" required maxLength={80} />
            <input name="password" type="password" placeholder="Minimal 12 karakter" required minLength={12} autoComplete="new-password" />
            <select name="role" defaultValue="VIEWER"><option value="ADMIN">ADMIN</option><option value="OPERATOR">OPERATOR</option><option value="VIEWER">VIEWER</option></select>
            <button className="primaryButton">Buat akun</button>
          </form>
        </article>
      </section>
    </AdminShell>
  );
}

