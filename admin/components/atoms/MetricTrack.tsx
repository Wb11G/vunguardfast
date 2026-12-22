export function MetricTrack({ percent }: { percent: number }) {
  return <div className="track"><span style={{ width: `${percent}%` }} /></div>;
}
