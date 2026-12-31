"use client";

import { useMemo, useState } from "react";
import { ConfirmDialog } from "@/components/molecules/ConfirmDialog";
import { api, relativeTime } from "@/lib/api";
import type { Device, VendingCommand, VendingCommandType, VendingSlotHealth } from "@/lib/types";
import {
  buildCabinetShelves,
  formatExactTime,
  FRIDGE_HOT_THRESHOLD_C,
  fridgeTemperatureStatus,
  slotHealthMeta,
  tcnErrorDescription,
  vendingCommandLabel,
} from "@/lib/vending";

type FilterMode = "ALL" | VendingSlotHealth;

export function VendingMachinePanel({
  device,
  canOperate,
  onCommandSent,
}: {
  device: Device;
  canOperate: boolean;
  onCommandSent: () => void;
}) {
  const mt = device.machineTelemetry;
  const shelves = useMemo(() => buildCabinetShelves(mt?.slots), [mt?.slots]);
  const allSlots = useMemo(() => shelves.flatMap((shelf) => shelf.slots), [shelves]);

  const counts = useMemo(() => {
    let green = 0;
    let yellow = 0;
    let red = 0;
    let unknown = 0;
    for (const s of allSlots) {
      if (s.health === "GREEN") green++;
      else if (s.health === "YELLOW") yellow++;
      else if (s.health === "RED") red++;
      else unknown++;
    }
    return { green, yellow, red, unknown, total: allSlots.length };
  }, [allSlots]);

  const [filter, setFilter] = useState<FilterMode>("ALL");
  const [selectedSlotNo, setSelectedSlotNo] = useState<number>(() => {
    const firstIssue = allSlots.find((s) => s.health === "RED" || s.health === "YELLOW");
    return firstIssue?.slotNo ?? allSlots[0]?.slotNo ?? 1;
  });
  const [targetTemp, setTargetTemp] = useState<string>(String(mt?.targetTemperatureC ?? 5));
  const [busyCmd, setBusyCmd] = useState<string>("");
  const [feedback, setFeedback] = useState<{ tone: "good" | "bad"; text: string } | null>(null);
  const [confirmAction, setConfirmAction] = useState<{
    title: string;
    description: string;
    confirmLabel: string;
    commandType: VendingCommandType;
    payload: Record<string, unknown>;
  } | null>(null);

  const selectedSlot = useMemo(
    () => allSlots.find((s) => s.slotNo === selectedSlotNo) ?? allSlots[0],
    [allSlots, selectedSlotNo],
  );
  const fridge = fridgeTemperatureStatus(mt);
  const selectedMeta = slotHealthMeta(selectedSlot?.health);
  const commands: VendingCommand[] = device.vendingCommands ?? [];
  const totalAttempts = (selectedSlot?.successCount ?? 0) + (selectedSlot?.failureCount ?? 0);
  const dropRate = totalAttempts > 0 ? Math.round(((selectedSlot?.successCount ?? 0) / totalAttempts) * 100) : null;

  async function sendCommand(commandType: VendingCommandType, payload: Record<string, unknown> = {}) {
    setBusyCmd(commandType);
    setFeedback(null);
    try {
      await api(`/devices/${device.id}/vending/commands`, {
        method: "POST",
        body: JSON.stringify({ commandType, payload }),
      });
      setFeedback({
        tone: "good",
        text: `Perintah "${vendingCommandLabel(commandType)}" dikirim ke mesin. Menunggu respons board TCN…`,
      });
      onCommandSent();
    } catch (error) {
      setFeedback({
        tone: "bad",
        text: error instanceof Error ? error.message : "Gagal mengirim perintah vending",
      });
    } finally {
      setBusyCmd("");
      setConfirmAction(null);
    }
  }

  function handleCoolerSubmit() {
    const parsed = Number(targetTemp);
    if (!Number.isInteger(parsed) || parsed < 0 || parsed > 25) {
      setFeedback({ tone: "bad", text: "Target suhu kulkas harus bilangan bulat 0–25 °C." });
      return;
    }
    void sendCommand("SET_COOLER", { targetTempC: parsed });
  }

  return (
    <article className="panel vendingPanel">
      <div className="vendingHeader">
        <div>
          <h2>Mesin Vending &amp; Peta Jalur Interaktif (TCN)</h2>
          <p className="vendingSub">
            Klik jalur pada gambar kabinet kulkas untuk melihat riwayat jatuh, kode error board, waktu kejadian, serta melakukan uji jalur jarak jauh.
          </p>
        </div>
        <div className="vendingTopMeta">
          <span className={`vendingPill tone-${fridge.tone}`}>
            Kulkas: <strong>{fridge.valueText}</strong> · {fridge.label}
          </span>
          <span className={`vendingPill tone-${mt?.doorStatus === "OPEN" ? "bad" : mt?.doorStatus === "CLOSED" ? "good" : "muted"}`}>
            Pintu: <strong>{mt?.doorStatus === "OPEN" ? "Terbuka" : mt?.doorStatus === "CLOSED" ? "Tertutup" : "–"}</strong>
          </span>
          <span className={`vendingPill tone-${mt?.boardConnected === false ? "bad" : mt?.boardConnected ? "good" : "muted"}`}>
            Board TCN: <strong>{mt?.boardConnected === false ? "Terputus" : mt?.boardConnected ? "Terhubung" : "Menunggu"}</strong>
          </span>
        </div>
      </div>

      {fridge.isHot && (
        <div className="vendingAlert" role="alert">
          <strong>Peringatan Suhu Kulkas:</strong> {fridge.detail}
        </div>
      )}
      {mt?.lastSerialError && (
        <div className="vendingAlert" role="alert">
          <strong>Error Serial Board:</strong> {mt.lastSerialError}
        </div>
      )}
      {feedback && (
        <p className={feedback.tone === "bad" ? "errorMessage" : "vendingFeedback"} role="status">
          {feedback.text}
        </p>
      )}

      <div className="vendingLegendBar">
        <button type="button" className={filter === "ALL" ? "vendingFilter active" : "vendingFilter"} onClick={() => setFilter("ALL")}>
          Semua ({counts.total})
        </button>
        <button type="button" className={filter === "RED" ? "vendingFilter active" : "vendingFilter"} onClick={() => setFilter("RED")}>
          <span className="slotDot dot-red" /> Tidak jatuh sama sekali ({counts.red})
        </button>
        <button type="button" className={filter === "YELLOW" ? "vendingFilter active" : "vendingFilter"} onClick={() => setFilter("YELLOW")}>
          <span className="slotDot dot-yellow" /> Pernah tidak jatuh ({counts.yellow})
        </button>
        <button type="button" className={filter === "GREEN" ? "vendingFilter active" : "vendingFilter"} onClick={() => setFilter("GREEN")}>
          <span className="slotDot dot-green" /> Selalu jatuh ({counts.green})
        </button>
        <button type="button" className={filter === "UNKNOWN" ? "vendingFilter active" : "vendingFilter"} onClick={() => setFilter("UNKNOWN")}>
          <span className="slotDot dot-unknown" /> Belum diuji ({counts.unknown})
        </button>
      </div>

      <div className="vendingStage">
        {/* Visual Fastmart Vending Machine Cabinet modeled on physical unit */}
        <div className={`vendingMachineShell ${fridge.isHot ? "fridge-hot" : "fridge-cool"}`}>
          <div className="vendingAntennas" aria-hidden="true">
            <span className="vendingAntenna short" />
            <span className="vendingAntenna tall" />
          </div>
          <div className="vendingBody">
            <div className="vendingCabinetSide">
              <div className="vendingGlassWindow">
                <div className="vendingGlassTopBar">
                  <span className="vendingLedStrip" data-on={mt?.ledOn === false ? "0" : "1"} />
                  <span className="vendingGlassTemp">
                    {fridge.valueText} {fridge.isHot ? "· PANAS" : `· Normal (<${FRIDGE_HOT_THRESHOLD_C}°C)`}
                  </span>
                </div>
                <div className="vendingShelves" role="grid" aria-label="Peta slot dan jalur vending machine">
                  {shelves.map((shelf) => (
                    <div className="vendingShelfRow" key={shelf.rowIndex} role="row">
                      <span className="vendingShelfLabel">{shelf.rowLabel}</span>
                      <div className="vendingShelfSlots">
                        {shelf.slots.map((slot) => {
                          const dimmed = filter !== "ALL" && slot.health !== filter;
                          const isSelected = slot.slotNo === selectedSlot?.slotNo;
                          const healthClass = `slot-${slot.health.toLowerCase()}`;
                          return (
                            <button
                              key={slot.slotNo}
                              type="button"
                              role="gridcell"
                              aria-pressed={isSelected}
                              title={`Jalur #${slot.slotNo}${slot.productName ? ` · ${slot.productName}` : ""} · ${slotHealthMeta(slot.health).label} (OK: ${slot.successCount}, Gagal: ${slot.failureCount})`}
                              className={`vendingSlotCell ${healthClass}${isSelected ? " selected" : ""}${dimmed ? " dimmed" : ""}`}
                              onClick={() => setSelectedSlotNo(slot.slotNo)}
                            >
                              <span className="vendingSlotBottle" aria-hidden="true" />
                              <span className="vendingSlotNo">{String(slot.slotNo).padStart(2, "0")}</span>
                              <span className={`slotDot dot-${slot.health.toLowerCase()}`} />
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  ))}
                </div>
              </div>
              <div className="vendingPickupArea">
                <span className="vendingPushLabel">PUSH</span>
                <div className="vendingDropBox">
                  <span>Kotak Ambil Produk</span>
                </div>
              </div>
            </div>

            <div className="vendingKioskSide">
              <div className="vendingKioskHeader">
                <span className="vendingCameraDot" title="Kamera / Sensor" />
              </div>
              <div className="vendingTouchDisplay">
                <small>FASTMART BOX</small>
                <strong>{fridge.valueText}</strong>
                <span className={`vendingScreenTag tone-${fridge.tone}`}>
                  {fridge.isHot ? "TIDAK DINGIN" : mt ? "DINGIN" : "MENUNGGU"}
                </span>
                <div className="vendingMiniStats">
                  <span className="miniStat green">H:{counts.green}</span>
                  <span className="miniStat yellow">K:{counts.yellow}</span>
                  <span className="miniStat red">M:{counts.red}</span>
                </div>
              </div>
              <div className="vendingDoorPanel">
                <span className="vendingLockHandle" title={mt?.doorStatus === "OPEN" ? "Pintu terbuka" : "Pintu tertutup"} />
                <div className="vendingGreenPlate">
                  <span>{mt?.doorStatus === "OPEN" ? "PINTU TERBUKA" : "KABINET"}</span>
                  <small>{mt?.ledOn === true ? "LED ON" : mt?.ledOn === false ? "LED OFF" : "LED –"}</small>
                  <small>{mt?.glassHeaterOn === true ? "KACA HEAT ON" : mt?.glassHeaterOn === false ? "KACA HEAT OFF" : "KACA –"}</small>
                </div>
              </div>
            </div>
          </div>
          <div className="vendingFeet" aria-hidden="true">
            <span /><span />
          </div>
        </div>

        {/* Right Inspector + Phase 2 Remote Controls */}
        <div className="vendingSidebar">
          {selectedSlot && (
            <div className={`vendingInspector tone-${selectedMeta.tone}`}>
              <div className="vendingInspectorHead">
                <div>
                  <span className="vendingSlotTag">Jalur #{String(selectedSlot.slotNo).padStart(2, "0")}</span>
                  <h3>{selectedSlot.productName || `Slot / Jalur ${selectedSlot.slotNo}`}</h3>
                </div>
                <span className={`vendingPill tone-${selectedMeta.tone}`}>
                  <span className={`slotDot dot-${selectedSlot.health.toLowerCase()}`} /> {selectedMeta.label}
                </span>
              </div>
              <p className="vendingInspectorDesc">{selectedMeta.description}</p>
              <dl className="facts vendingFacts">
                <div>
                  <dt>Riwayat jatuh</dt>
                  <dd>
                    <strong>{selectedSlot.successCount}×</strong> berhasil · <strong>{selectedSlot.failureCount}×</strong> gagal
                    {dropRate !== null ? ` (${dropRate}%)` : ""}
                  </dd>
                </div>
                <div>
                  <dt>Stok planogram</dt>
                  <dd>{selectedSlot.stock !== undefined ? `${selectedSlot.stock} unit` : "Belum sinkron planogram"}</dd>
                </div>
                <div>
                  <dt>Terakhir berhasil jatuh</dt>
                  <dd>{formatExactTime(selectedSlot.lastSuccessAt)}</dd>
                </div>
                <div>
                  <dt>Terakhir gagal jatuh</dt>
                  <dd>{formatExactTime(selectedSlot.lastFailureAt)}</dd>
                </div>
                <div>
                  <dt>Status board / Error TCN</dt>
                  <dd>
                    {selectedSlot.lastErrCode !== undefined && selectedSlot.lastErrCode !== 0
                      ? `Kode ${selectedSlot.lastErrCode} — ${tcnErrorDescription(selectedSlot.lastErrCode, selectedSlot.lastErrLabel)}`
                      : selectedSlot.boardStatus !== undefined && selectedSlot.boardStatus !== 0
                        ? `Kode ${selectedSlot.boardStatus} — ${tcnErrorDescription(selectedSlot.boardStatus)}`
                        : "Normal (Kode 0)"}
                  </dd>
                </div>
                <div>
                  <dt>Aktivitas terakhir</dt>
                  <dd>
                    {selectedSlot.lastEventAt
                      ? `${formatExactTime(selectedSlot.lastEventAt)}${selectedSlot.lastEventType ? ` (${selectedSlot.lastEventType})` : ""}`
                      : "Belum ada aktivitas"}
                  </dd>
                </div>
              </dl>

              {canOperate && (
                <div className="vendingSlotActions">
                  <button
                    type="button"
                    className="primaryButton"
                    disabled={!device.online || !!busyCmd}
                    onClick={() =>
                      setConfirmAction({
                        title: `Uji Jalur #${selectedSlot.slotNo}?`,
                        description:
                          "Perintah akan memutar motor/spiral jalur ini di mesin vending fisik (otomatis ditolak jika pelanggan sedang checkout).",
                        confirmLabel: `Uji Jalur #${selectedSlot.slotNo}`,
                        commandType: "TEST_SLOT",
                        payload: { slotNo: selectedSlot.slotNo },
                      })
                    }
                  >
                    {busyCmd === "TEST_SLOT" ? "Mengirim…" : `Uji Jalur #${selectedSlot.slotNo}`}
                  </button>
                  <button
                    type="button"
                    className="secondaryButton"
                    disabled={!device.online || !!busyCmd}
                    onClick={() => void sendCommand("QUERY_SLOT", { slotNo: selectedSlot.slotNo })}
                  >
                    {busyCmd === "QUERY_SLOT" ? "Memeriksa…" : "Cek Status Jalur"}
                  </button>
                </div>
              )}
            </div>
          )}

          {/* Phase 2 Cabinet & Fridge Controls */}
          <div className="vendingControlBox">
            <h3>Kontrol Kulkas, Kabinet &amp; Board TCN (Fase 2)</h3>
            <dl className="facts vendingFacts">
              <div>
                <dt>Suhu kulkas aktual</dt>
                <dd className={fridge.isHot ? "warn" : ""}>
                  {fridge.valueText} ({fridge.label})
                </dd>
              </div>
              <div>
                <dt>Mode pendingin / target</dt>
                <dd>
                  {mt?.coolerMode || "–"}
                  {mt?.targetTemperatureC !== undefined ? ` · Target ${mt.targetTemperatureC} °C` : ""}
                </dd>
              </div>
              <div>
                <dt>Port serial &amp; Drop sensor</dt>
                <dd>
                  {mt?.serialPort ? `${mt.serialPort}${mt.baudRate ? ` @ ${mt.baudRate}` : ""}` : "–"} ·{" "}
                  {mt?.dropSensorEnabled === true ? "Drop sensor aktif" : mt?.dropSensorEnabled === false ? "Drop sensor mati" : "Drop sensor –"}
                </dd>
              </div>
              <div>
                <dt>Dispense terakhir</dt>
                <dd>
                  {mt?.lastDispense
                    ? `Jalur #${mt.lastDispense.slotNo} · ${mt.lastDispense.status === "SUCCESS" ? "Jatuh" : "Gagal"}${mt.lastDispense.message ? ` (${mt.lastDispense.message})` : ""} · ${relativeTime(mt.lastDispense.at)}`
                    : "Belum tercatat"}
                </dd>
              </div>
              <div>
                <dt>Terakhir diperbarui</dt>
                <dd>{mt ? `${formatExactTime(mt.recordedAt)} (${relativeTime(mt.recordedAt)})` : "Belum ada data dari Fastmart Box"}</dd>
              </div>
            </dl>

            {canOperate && (
              <>
                <div className="vendingCoolerControl">
                  <label htmlFor="cooler-target-input">Target suhu kulkas (0–25 °C)</label>
                  <div className="vendingCoolerRow">
                    <input
                      id="cooler-target-input"
                      type="number"
                      min={0}
                      max={25}
                      value={targetTemp}
                      onChange={(e) => setTargetTemp(e.target.value)}
                      disabled={!device.online || !!busyCmd}
                    />
                    <button
                      type="button"
                      className="secondaryButton"
                      disabled={!device.online || !!busyCmd}
                      onClick={handleCoolerSubmit}
                    >
                      {busyCmd === "SET_COOLER" ? "Mengatur…" : "Atur Suhu Kulkas"}
                    </button>
                  </div>
                </div>

                <div className="vendingQuickControls">
                  <button
                    type="button"
                    className="secondaryButton"
                    disabled={!device.online || !!busyCmd}
                    onClick={() => void sendCommand("QUERY_ALL_SLOTS")}
                  >
                    {busyCmd === "QUERY_ALL_SLOTS" ? "Memindai…" : "Pindai Semua Jalur"}
                  </button>
                  <button
                    type="button"
                    className="secondaryButton"
                    disabled={!device.online || !!busyCmd}
                    onClick={() => void sendCommand("SYNC_SNAPSHOT")}
                  >
                    {busyCmd === "SYNC_SNAPSHOT" ? "Menyinkronkan…" : "Sinkronkan Data"}
                  </button>
                  <button
                    type="button"
                    className="secondaryButton"
                    disabled={!device.online || !!busyCmd}
                    onClick={() => void sendCommand("SET_LED", { enabled: !(mt?.ledOn ?? false) })}
                  >
                    {mt?.ledOn ? "Matikan LED" : "Nyalakan LED"}
                  </button>
                  <button
                    type="button"
                    className="secondaryButton"
                    disabled={!device.online || !!busyCmd}
                    onClick={() => void sendCommand("SET_GLASS_HEATER", { enabled: !(mt?.glassHeaterOn ?? false) })}
                  >
                    {mt?.glassHeaterOn ? "Matikan Pemanas Kaca" : "Nyalakan Pemanas Kaca"}
                  </button>
                </div>
              </>
            )}
          </div>
        </div>
      </div>

      {/* Recent Phase 2 Commands Log */}
      {commands.length > 0 && (
        <div className="vendingCommandHistory">
          <h3>Riwayat Perintah Kontroler Vending Terakhir</h3>
          <div className="vendingCommandList">
            {commands.slice(0, 6).map((cmd) => (
              <div className="vendingCommandItem" key={cmd.id}>
                <div>
                  <strong>{vendingCommandLabel(cmd.commandType)}</strong>
                  {cmd.payload && Object.keys(cmd.payload).length > 0 && (
                    <span className="vendingCmdPayload"> {JSON.stringify(cmd.payload)}</span>
                  )}
                  {cmd.resultMessage && <small>{cmd.resultMessage}</small>}
                </div>
                <div className="vendingCmdMeta">
                  <span className={`vendingPill tone-${cmd.status === "SUCCEEDED" ? "good" : cmd.status === "FAILED" || cmd.status === "EXPIRED" ? "bad" : "muted"}`}>
                    {cmd.status}
                  </span>
                  <small>{relativeTime(cmd.completedAt || cmd.requestedAt)}</small>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {confirmAction && (
        <ConfirmDialog
          title={confirmAction.title}
          description={confirmAction.description}
          confirmLabel={confirmAction.confirmLabel}
          disabled={!!busyCmd}
          onCancel={() => setConfirmAction(null)}
          onConfirm={() => void sendCommand(confirmAction.commandType, confirmAction.payload)}
        />
      )}
    </article>
  );
}
