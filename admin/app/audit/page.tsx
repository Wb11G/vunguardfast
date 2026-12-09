"use client";

import { useEffect, useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { useSession } from "@/components/useSession";
import { api } from "@/lib/api";
import type { AuditEntry } from "@/lib/types";

export default function AuditPage() {
  const { user, loading } = useSession();
  const [entries, setEntries] = useState<AuditEntry[]>([]);
  const [message, setMessage] = useState("");
  useEffect(() => { if (user?.role === "ADMIN") api<AuditEntry[]>("/audit").then(setEntries).catch((error) => setMessage(error.message)); }, [user]);
  if (loading || !user) return <div className="centerMessage">Memuat audit…</div>;
  return (
    <AdminShell user={user}>
      <header className="pageHeader"><div><span className="eyebrow">Keamanan operasi</span><h1>Jejak audit</h1><p>Aktivitas terbaru, paling baru di atas.</p></div></header>
      {message && <p className="errorBanner">{message}</p>}
      <div className="tableWrap"><table><thead><tr><th>Waktu</th><th>Pelaku</th><th>Aktivitas</th><th>Target</th><th>Detail</th></tr></thead><tbody>{entries.map((entry) => <tr key={entry.id}><td>{new Intl.DateTimeFormat("id-ID", { dateStyle: "medium", timeStyle: "short" }).format(new Date(entry.createdAt))}</td><td>{entry.actorUsername || "perangkat"}</td><td>{entry.action}</td><td>{entry.targetType}<br/><small>{entry.targetId || "–"}</small></td><td><code>{entry.details}</code></td></tr>)}</tbody></table></div>
    </AdminShell>
  );
}

