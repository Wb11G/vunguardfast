import type { ReactNode } from "react";

export function PageHeader({ children, className = "pageHeader" }: { children: ReactNode; className?: string }) {
  return <header className={className}>{children}</header>;
}
