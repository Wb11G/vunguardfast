export type Role = "ADMIN" | "OPERATOR" | "VIEWER";
export type ActionType =
  | "OPEN_MAINTENANCE" | "REFRESH_STATUS" | "DEVICE_OWNER_REBOOT"
  | "KIOSK_HOME" | "KIOSK_BACK" | "KIOSK_DIAGNOSTICS";

export interface User {
  id: string;
  username: string;
  role: Role;
}

export interface Store {
  id: string;
  code: string;
  name: string;
  address?: string;
  timezone: string;
}

export interface Location {
  id: string;
  storeId: string;
  storeName: string;
  code: string;
  name: string;
  description?: string;
}

export interface Telemetry {
  recordedAt: string;
  memoryFreeBytes: number;
  memoryTotalBytes: number;
  storageFreeBytes: number;
  storageTotalBytes: number;
  batteryLevelPercent?: number;
  batteryTemperatureC?: number;
  charging?: boolean;
  batteryPresent?: boolean;
  cpuTemperatureC?: number;
  cpuTemperatureSource?: "ANDROID_CPU" | "SYSFS_CPU" | "SYSFS_SOC";
}

export type CheckupStatus = "NOT_RUN" | "PASSED" | "FAILED" | "DETECTED" | "SKIPPED" | "UNAVAILABLE";
export interface HardwareCheckup {
  receivedAt: string;
  results: { test: string; status: CheckupStatus; detail?: string }[];
}

export interface StorageDiagnostic {
  checkedAt: string;
  source: "SYSFS_ROOT" | "SYSFS_USER" | "UNAVAILABLE";
  lifeTimeAUsedPercent?: number;
  lifeTimeBUsedPercent?: number;
  preEolInfo?: number;
  detail?: string;
}

export type VendingSlotHealth = "GREEN" | "YELLOW" | "RED" | "UNKNOWN";

export interface VendingSlotStatus {
  slotNo: number;
  productName?: string;
  stock?: number;
  active?: boolean;
  boardStatus?: number;
  successCount: number;
  failureCount: number;
  health: VendingSlotHealth;
  lastSuccessAt?: string;
  lastFailureAt?: string;
  lastEventAt?: string;
  lastEventType?: string;
  lastErrCode?: number;
  lastErrLabel?: string;
}

export interface VendingDispenseEvent {
  slotNo: number;
  status: "SUCCESS" | "FAILURE" | "SHIPPING" | string;
  errCode?: number;
  message?: string;
  source?: string;
  at?: string;
  productName?: string;
}

export type VendingCommandType =
  | "QUERY_ALL_SLOTS"
  | "QUERY_SLOT"
  | "TEST_SLOT"
  | "SET_COOLER"
  | "SET_LED"
  | "SET_GLASS_HEATER"
  | "SYNC_SNAPSHOT";

export interface VendingCommand {
  id: string;
  commandType: VendingCommandType;
  payload: Record<string, unknown>;
  status: "PENDING" | "DELIVERED" | "SUCCEEDED" | "FAILED" | "EXPIRED";
  requestedAt: string;
  expiresAt: string;
  completedAt?: string;
  resultMessage?: string;
}

export interface MachineTelemetry {
  recordedAt: string;
  source: "HOST_CALLBACK";
  doorStatus?: "OPEN" | "CLOSED" | "UNKNOWN";
  temperatureDisplay?: string;
  temperatureC?: number;
  temperatureSensorOk?: boolean;
  boardConnected?: boolean;
  serialPort?: string;
  baudRate?: string;
  dropSensorEnabled?: boolean;
  driveBoardVersion?: string;
  coolerMode?: "COOL" | "HEAT" | "OFF" | "UNKNOWN";
  targetTemperatureC?: number;
  glassHeaterOn?: boolean;
  ledOn?: boolean;
  totalSlots?: number;
  greenSlots?: number;
  yellowSlots?: number;
  redSlots?: number;
  slots?: VendingSlotStatus[];
  lastDispense?: VendingDispenseEvent;
  lastSerialError?: string;
}

export interface DeviceAction {
  id: string;
  type: ActionType;
  status: "PENDING" | "DELIVERED" | "SUCCEEDED" | "FAILED" | "EXPIRED";
  requestedAt: string;
  expiresAt: string;
  resultMessage?: string;
}

export interface Device {
  id: string;
  name: string;
  installationId: string;
  locationId: string;
  locationName: string;
  storeId: string;
  storeName: string;
  sdkVersion?: string;
  androidVersion?: string;
  model?: string;
  allowedActions: ActionType[];
  lastSeen?: string;
  remoteReadiness?: {
    apiLevel: number;
    deviceOwner: boolean;
    touchEnabled: boolean;
    batteryExempt: boolean;
    notificationsEnabled: boolean;
    monitorRunning: boolean;
    deviceLocked: boolean;
    captureTier?: "PRIVILEGED_ROOT" | "PRIVILEGED_SYSTEM" | "AUTO_CONSENT" | "ANDROID_CONSENT";
    hasRoot?: boolean;
    homeSelected?: boolean;
    screenInteractive?: boolean;
    touchReady?: boolean;
    requestNotifications?: boolean;
    sessionNotifications?: boolean;
    pollAgeSeconds?: number;
    uptimeSeconds?: number;
    sharing?: boolean;
    hostView?: "HOME" | "BACKGROUND" | "SETUP" | "SUPPORT" | "DIAGNOSTICS" | "MAINTENANCE";
  };
  online: boolean;
  connectionOnline?: boolean;
  connectionRealtime?: boolean;
  recoveryPending?: boolean;
  telemetry?: Telemetry;
  storageDiagnostic?: StorageDiagnostic;
  machineTelemetry?: MachineTelemetry;
  vendingCommands?: VendingCommand[];
  hardwareCheckup?: HardwareCheckup;
  deviceType?: "KIOSK" | "VENDING" | "UNSPECIFIED";
  lastAction?: DeviceAction;
}

export interface AuditEntry {
  id: number;
  actorUsername?: string;
  action: string;
  targetType: string;
  targetId?: string;
  details: string;
  createdAt: string;
}

