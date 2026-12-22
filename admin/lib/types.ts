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

export interface MachineTelemetry {
  recordedAt: string;
  source: "HOST_CALLBACK";
  doorStatus?: "OPEN" | "CLOSED" | "UNKNOWN";
  temperatureDisplay?: string;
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

