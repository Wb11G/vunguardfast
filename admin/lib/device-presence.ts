import type { Device } from "./types";

export type DevicePresence = { id: string; online: boolean; realtime: boolean };
export type PresenceSnapshot = Record<string, DevicePresence>;

export function isConnectionOnline(device: Device): boolean {
  return device.connectionOnline ?? device.online;
}

export function withDevicePresence(device: Device, snapshot: PresenceSnapshot): Device {
  const presence = snapshot[device.id];
  if (!presence) return device;
  return { ...device, connectionOnline: presence.online, connectionRealtime: presence.realtime };
}
