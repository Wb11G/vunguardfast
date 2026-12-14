import type { CSSProperties } from "react";

export const pilotEnabled =
  process.env.NODE_ENV === "development" && process.env.NEXT_PUBLIC_VENDGUARD_DESIGN_PILOT === "1";

export const pilotStorage = "vendguard.design-pilot.v1";
export const variations = {
  desk: { name: "Meja Operasi", description: "Pindai armada dengan baris rapat dan navigasi samping." },
  sites: { name: "Kartu Lokasi", description: "Kelompokkan pekerjaan per lokasi dengan kartu dan navigasi atas." },
  device: { name: "Fokus Perangkat", description: "Beri prioritas pada perangkat dan aksi konsol, dengan daftar yang lebih lapang." },
} as const;

export type Settings = {
  variation: keyof typeof variations;
  appearance: "light" | "dark" | "system" | "glass";
  primary: string;
  accent: string;
  type: "system" | "humanist" | "compact";
  spacing: number;
  density: "compact" | "regular" | "roomy";
  radius: number;
  elevation: "flat" | "low" | "medium";
  glass: number;
  icons: "outline" | "solid" | "text";
  nav: "side" | "top";
  motion: "off" | "subtle";
  chart: "bars" | "line" | "values";
  component: "outlined" | "filled";
};
export const defaults: Settings = {
  variation: "desk", appearance: "light", primary: "#0b6157", accent: "#9b580e",
  type: "system", spacing: 16, density: "compact", radius: 12, elevation: "flat",
  glass: 10, icons: "outline", nav: "side", motion: "subtle", chart: "bars", component: "outlined",
};
export const presets: Record<Settings["variation"], Partial<Settings>> = {
  desk: { type: "system", density: "compact", nav: "side", radius: 10, elevation: "flat", spacing: 14, component: "outlined" },
  sites: { type: "humanist", density: "roomy", nav: "top", radius: 18, elevation: "low", spacing: 20, component: "filled" },
  device: { type: "compact", density: "regular", nav: "side", radius: 14, elevation: "low", spacing: 18, component: "outlined" },
};

export function readSettings(): Settings {
  try {
    return { ...defaults, ...JSON.parse(window.localStorage.getItem(pilotStorage) ?? "{}") };
  } catch {
    return defaults;
  }
}

function accessibleInk(hex: string) {
  if (!/^#[0-9a-f]{6}$/i.test(hex)) return "#fff";
  const [r, g, b] = [1, 3, 5].map((start) => {
    const value = parseInt(hex.slice(start, start + 2), 16) / 255;
    return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  });
  return (0.2126 * r + 0.7152 * g + 0.0722 * b) > 0.179 ? "#000" : "#fff";
}

export function pilotAttrs(settings: Settings) {
  return {
    "data-appearance": settings.appearance, "data-variation": settings.variation,
    "data-density": settings.density, "data-type": settings.type, "data-nav": settings.nav,
    "data-icons": settings.icons, "data-motion": settings.motion, "data-component": settings.component,
    "data-elevation": settings.elevation, "data-chart": settings.chart,
    style: {
      "--vg-primary": settings.primary, "--vg-on-primary": accessibleInk(settings.primary),
      "--vg-accent": settings.accent, "--vg-on-accent": accessibleInk(settings.accent),
      "--vg-gap": settings.spacing + "px", "--vg-radius": settings.radius + "px",
      "--vg-glass": settings.glass + "px",
    } as CSSProperties,
  };
}

export function pilotHref(href: string) {
  return pilotEnabled && /^\/(?:inventory|devices\/[^/]+)?$/.test(href) &&
    typeof window !== "undefined" && new URLSearchParams(window.location.search).get("ui") === "pilot"
    ? href + "?ui=pilot" : href;
}
