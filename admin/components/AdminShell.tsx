"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import type { User } from "@/lib/types";

const links = [
  { href: "/", label: "Armada" },
  { href: "/inventory", label: "Toko & lokasi" },
  { href: "/users", label: "Akun" },
  { href: "/audit", label: "Audit" },
];

export function AdminShell({ user, children }: { user: User; children: ReactNode }) {
  const pathname = usePathname();
  async function logout() {
    await fetch("/api/auth/logout", { method: "POST" });
    window.location.assign("/login");
  }
  return (
    <div className="appFrame">
      <aside className="sidebar">
        <div className="brand">
          <span className="brandMark">VG</span>
          <div><strong>VendGuard</strong><small>Fleet console 2.0</small></div>
        </div>
        <nav>
          {links
            .filter((item) => !["/audit", "/users"].includes(item.href) || user.role === "ADMIN")
            .map((item) => (
              <Link key={item.href} href={item.href} className={pathname === item.href ? "active" : ""}>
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
      <main className="main">{children}</main>
    </div>
  );
}

