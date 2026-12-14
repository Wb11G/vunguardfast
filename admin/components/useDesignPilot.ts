"use client";

import { useEffect, useState } from "react";
import { usePathname } from "next/navigation";
import { defaults, pilotEnabled, readSettings } from "@/lib/design-pilot";

export function useDesignPilot() {
  const pathname = usePathname();
  const [pilot, setPilot] = useState({ active: false, settings: defaults });
  useEffect(() => {
    if (!pilotEnabled) return;
    const update = () => setPilot({
      active: /^\/(?:inventory|devices\/[^/]+)?$/.test(pathname) &&
        new URLSearchParams(window.location.search).get("ui") === "pilot",
      settings: readSettings(),
    });
    update();
    window.addEventListener("popstate", update);
    window.addEventListener("storage", update);
    return () => {
      window.removeEventListener("popstate", update);
      window.removeEventListener("storage", update);
    };
  }, [pathname]);
  return pilot;
}
