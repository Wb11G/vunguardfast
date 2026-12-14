"use client";

import { useEffect, useState } from "react";
import { usePathname } from "next/navigation";
import { defaults, pilotEnabled, readSettings } from "@/lib/design-pilot";

export function useDesignPilot() {
  const pathname = usePathname();
  const [pilot, setPilot] = useState({ active: true, settings: defaults });
  useEffect(() => {
    const update = () => setPilot({
      active: true,
      settings: pilotEnabled && new URLSearchParams(window.location.search).get("preview") === "design"
        ? readSettings() : defaults,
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
