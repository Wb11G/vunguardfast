import type { Metadata } from "next";
import type { ReactNode } from "react";
import "./globals.css";
import "./design-pilot.css";
import "./fastmart.css";
import "./operations.css";

export const metadata: Metadata = {
  title: "VendGuard Admin",
  description: "Inventaris dan operasi perangkat kiosk yang dikelola",
  icons: { icon: { url: "/fastmart-logo.png", type: "image/png" } },
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="id">
      <body>{children}</body>
    </html>
  );
}

