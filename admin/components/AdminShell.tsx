"use client";

import Link from "next/link";
import Image from "next/image";
import { usePathname } from "next/navigation";
import { useState, type ReactNode } from "react";
import { pilotAttrs, pilotEnabled } from "@/lib/design-pilot";
import { useDesignPilot } from "@/components/useDesignPilot";
import type { User } from "@/lib/types";

import { AdminNavigation } from "./molecules/AdminNavigation";

export function AdminShell({ user, children }: { user: User; children: ReactNode }) {
  const pathname = usePathname();
  const [open, setOpen] = useState(false);
  const { active, settings } = useDesignPilot();
  async function logout() {
    await fetch("/api/auth/logout", { method: "POST" });
    window.location.assign("/login");
  }
  return (
    <div className={active ? "appFrame vg-pilot vg-live-pilot" : "appFrame"} {...(active ? pilotAttrs(settings) : {})}>
      <aside className="sidebar" data-open={open} onKeyDown={event => {
        if (event.key === "Escape" && open) {
          setOpen(false);
          document.getElementById("menuButton")?.focus();
        }
      }}>
        <div className="brand">
          <button id="menuButton" type="button" aria-label="Menu navigasi" aria-expanded={open}
            aria-controls="mainMenu account" onClick={() => setOpen(!open)}>
            <svg width="24" height="24" viewBox="0 0 24 24" aria-hidden="true"><path d={open ? "M5 5l14 14M5 19L19 5" : "M3 6h18M3 12h18M3 18h18"} stroke="currentColor" strokeWidth="2" /></svg>
          </button>
          <Image className="vg-brand-logo" src="/fastmart-logo.png" width={12} height={12} alt="Fastmart" priority unoptimized />
          <strong>VendGuard</strong>
        </div>
        <AdminNavigation role={user.role} pathname={pathname} active={active} onNavigate={() => setOpen(false)} />
        <div id="account" className="account">
          <span>{user.username}</span>
          <small>{user.role}</small>
          <button className="linkButton" onClick={logout}>Keluar</button>
        </div>
      </aside>
      <main className="main">
        {pilotEnabled && process.env.NODE_ENV === "development" && <div className="vg-review-links"><Link href="/design-playground">Playground desain</Link></div>}
        {children}
      </main>
    </div>
  );
}

