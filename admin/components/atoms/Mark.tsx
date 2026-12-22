export function Mark({ solid = false, shape = "device" }: { solid?: boolean; shape?: "device" | "fleet" | "site" }) {
  return <svg aria-hidden="true" viewBox="0 0 24 24" fill={solid ? "currentColor" : "none"} stroke="currentColor" strokeWidth="1.8">
    {shape === "device" ? <rect x="7" y="3" width="10" height="18" rx="2" /> :
      shape === "site" ? <path d="M12 21s6-5 6-11a6 6 0 1 0-12 0c0 6 6 11 6 11Z" /> :
      <><rect x="3" y="4" width="7" height="16" rx="2" /><rect x="14" y="4" width="7" height="16" rx="2" /></>}
  </svg>;
}
