"use client";

import { PageHeader } from "@/components/molecules/PageHeader";
import { useEffect, useState } from "react";
import { AdminShell } from "@/components/AdminShell";
import { useSession } from "@/components/useSession";
import { api } from "@/lib/api";
import type { AuditEntry } from "@/lib/types";

export default function AuditPage() {
  const { user, loading } = useSession();
  const [entries, setEntries] = useState<AuditEntry[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [message, setMessage] = useState("");
  useEffect(() => { if (user?.role === "ADMIN") api<AuditEntry[]>("/audit").then(data => { setEntries(data); setLoaded(true); }).catch((error) => setMessage(error.message)); }, [user]);
  if (loading || !user) return <div className="centerMessage">Memuat audit…</div>;
  return (
    <AdminShell user={user}>
      <PageHeader><div><span className="eyebrow">Keamanan operasi</span><h1>Jejak audit</h1><p>Aktivitas terbaru, paling baru di atas.</p></div></PageHeader>
      {message && <p className="errorBanner">{message}</p>}
      {user.role !== "ADMIN" ? <p>Jejak audit hanya tersedia untuk admin.</p> : !loaded ? (
        !message && <p role="status">Memuat riwayat…</p>
      ) : entries.length === 0 ? <p role="status">Belum ada aktivitas.</p> : (
        <div className="tableWrap auditLog" tabIndex={0} role="region" aria-label="Riwayat aktivitas">
          <table>
            <thead><tr><th>Waktu</th><th>Pelaku</th><th>Aktivitas</th><th>Target</th><th>Detail</th></tr></thead>
            <tbody>{entries.map(entry => (
              <tr key={entry.id}>
                <td data-label="Waktu">{new Intl.DateTimeFormat("id-ID", { dateStyle: "medium", timeStyle: "short" }).format(new Date(entry.createdAt))}</td>
                <td data-label="Pelaku">{entry.actorUsername || "perangkat"}</td>
                <td data-label="Aktivitas">{entry.action}</td>
                <td data-label="Target"><div>{entry.targetType}<br/><small>{entry.targetId || "–"}</small></div></td>
                <td data-label="Detail"><code>{entry.details}</code></td>
              </tr>
            ))}</tbody>
          </table>
        </div>
      )}
    </AdminShell>
  );
}

