"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { pilotAttrs, pilotHref } from "@/lib/design-pilot";
import { useDesignPilot } from "@/components/useDesignPilot";
import type { User } from "@/lib/types";

const links = [
  { href: "/", label: "Armada" },
  { href: "/inventory", label: "Toko & lokasi" },
  { href: "/users", label: "Akun" },
  { href: "/audit", label: "Audit" },
];

export function AdminShell({ user, children }: { user: User; children: ReactNode }) {
  const pathname = usePathname();
  const { active, settings } = useDesignPilot();
  async function logout() {
    await fetch("/api/auth/logout", { method: "POST" });
    window.location.assign("/login");
  }
  return (
    <div className={active ? "appFrame vg-pilot vg-live-pilot" : "appFrame"} {...(active ? pilotAttrs(settings) : {})}>
      <aside className="sidebar">
        <div className="brand">
          <span className="brandMark">VG</span>
          <div><strong>VendGuard</strong><small>Fleet console 2.0</small></div>
        </div>
        <nav aria-label={active ? "Navigasi utama" : undefined}>
          {links
            .filter((item) => !["/audit", "/users"].includes(item.href) || user.role === "ADMIN")
            .map((item) => (
              <Link key={item.href} href={active ? pilotHref(item.href) : item.href} aria-current={active && pathname === item.href ? "page" : undefined} className={pathname === item.href || (active && item.href === "/" && pathname.startsWith("/devices/")) ? "active" : ""}>
                {item.label}
              </Link>
            ))}
        </nav>
        <div className="account">
          <span>{user.username}</span>
          <small>{user.role}</small>
          <button className="linkButton" onClick={logout}>Keluar</button>
        </div>
      </aside>
      <main className="main">
        {active && <div className="vg-review-links"><Link href="/design-playground">Setelan desain</Link><a href={pathname}>Lihat UI lama</a></div>}
        {children}
      </main>
    </div>
  );
}

