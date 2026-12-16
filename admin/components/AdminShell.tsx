"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useState, type ReactNode } from "react";
import { pilotAttrs, pilotEnabled } from "@/lib/design-pilot";
import { useDesignPilot } from "@/components/useDesignPilot";
import type { User } from "@/lib/types";

const paths = [
  "M4 3h16v18H4zM8 7h8v6H8zM8 17h3m4 0h1",
  "M20 10c0 5-8 12-8 12S4 15 4 10a8 8 0 1 1 16 0ZM15 10a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
  "M5 4h14l3 10v5H2v-5L5 4Zm-3 10h20M6 17h1m3 0h1",
  "M13 3H5v18h14V11M15 6h7m-3.5-3.5v7M9 12h4m-4 4h6",
  "M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a6 5 0 0 1 6-5h4a6 5 0 0 1 6 5v2",
  "M6 3h9l4 4v14H5V3zM14 3v5h5M9 12h6M9 16h4",
];
const links = [
  { href: "/", label: "Armada" },
  { href: "/inventory", label: "Toko & lokasi" },
  { href: "/storage", label: "Penyimpanan" },
  { href: "/setup", label: "Setup awal" },
  { href: "/users", label: "Akun" },
  { href: "/audit", label: "Audit" },
];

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
            <svg width="24" height="24" viewBox="0 0 24 24" aria-hidden="true"><path d={open ? "M5 5l14 14M5 19L19 5" : "M3 6h18M3 12h18M3 18h18"} stroke="currentColor" strokeWidth="2"/></svg>
          </button>
          <strong>VendGuard</strong>
        </div>
        <nav id="mainMenu" aria-label="Navigasi utama">
          {links
            .filter((item) => !["/audit", "/users", "/setup"].includes(item.href) || user.role === "ADMIN")
            .map((item, index) => (
              <Link onClick={() => setOpen(false)} key={item.href} href={item.href} aria-current={active && pathname === item.href ? "page" : undefined} className={pathname === item.href || (active && item.href === "/" && pathname.startsWith("/devices/")) ? "active" : ""}>
                <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none"
                  stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round"><path d={paths[index]}/></svg>
                {item.label}
              </Link>
            ))}
        </nav>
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

