import { relativeTime } from "@/lib/api";
import { checkupRows, checkupStatusLabels, checkupSummary } from "@/lib/hardware-checkup";
import type { HardwareCheckup } from "@/lib/types";

export function HardwareCheckupPanel({ report }: { report?: HardwareCheckup }) {
  const { counts, label } = checkupSummary(report);
  return <article className="panel">
    <h2>Tes perangkat</h2>
    <p><strong>{label}</strong> · Sinkronisasi {report ? relativeTime(report.receivedAt) : "belum pernah"}</p>
    <p>{counts.PASSED} lulus · <span className={counts.FAILED ? "warn" : ""}>{counts.FAILED} gagal</span> · {counts.DETECTED} terdeteksi · {counts.NOT_RUN} belum dites · {counts.SKIPPED} dilewati · {counts.UNAVAILABLE} tidak tersedia</p>
    <div className="tableWrap checkupTable">
      <table>
        <thead><tr><th scope="col">Pemeriksaan</th><th scope="col">Hasil</th></tr></thead>
        <tbody>{checkupRows(report).map(row => <tr key={row.test}>
          <th scope="row">{row.label}</th>
          <td><strong className={row.status === "FAILED" ? "warn" : row.status === "PASSED" ? "status online" : ""}>{checkupStatusLabels[row.status]}</strong>
            {row.detail && <div className="checkupDetail">{row.detail}</div>}</td>
        </tr>)}</tbody>
      </table>
    </div>
  </article>;
}
