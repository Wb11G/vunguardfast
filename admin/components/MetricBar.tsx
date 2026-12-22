import { MetricTrack } from "./atoms/MetricTrack";

export function MetricBar({ label, value, total }: { label: string; value?: number; total?: number }) {
  const percent = value !== undefined && total ? Math.max(0, Math.min(100, (value / total) * 100)) : 0;
  return (
    <div className="metricBar">
      <div><span>{label}</span><strong>{total ? `${Math.round(percent)}%` : "–"}</strong></div>
      <MetricTrack percent={percent} />
    </div>
  );
}

