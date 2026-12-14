import { notFound } from "next/navigation";
import { pilotEnabled } from "@/lib/design-pilot";
import { DesignPlayground } from "@/components/DesignPlayground";

export default function PlaygroundPage() {
  if (!pilotEnabled) notFound();
  return <DesignPlayground />;
}
