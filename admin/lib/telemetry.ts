import type { Telemetry } from "./types";

export const CPU_WARNING_C = 80;

export function batteryDisplay(metric?: Telemetry) {
  return metric?.batteryPresent === false || metric?.batteryLevelPercent == null ? "–" : `${metric.batteryLevelPercent}%`;
}

export function cpuTemperatureDisplay(metric?: Telemetry) {
  return metric?.cpuTemperatureC == null ? "–" : `${metric.cpuTemperatureC.toFixed(1)} °C`;
}

export function cpuTemperatureSource(metric?: Telemetry) {
  switch (metric?.cpuTemperatureSource) {
    case "ANDROID_CPU": return "CPU · Android";
    case "SYSFS_CPU": return "CPU · sensor kernel";
    case "SYSFS_SOC": return "SoC · sensor kernel";
    default: return "–";
  }
}
