# VendGuard design system

## Product direction

VendGuard uses a light operational workspace with dark live-device displays. The visual language is intended for technicians and operators who check fleet health, find a kiosk, and act on its current state.

## Core tokens

| Use | Value |
| --- | --- |
| Canvas | `#FFFFFF` |
| Primary surface | `#FFFFFF` |
| Main text | `#14172D` |
| Supporting text | `#505975` |
| Brand action | `#101579` |
| Warning | `#814508` on `#FFEBC9` |
| Main border | `#DCE0EF` |
| Remote display | `#101228` |
| Standard radius | `8px` |
| Keyboard focus | `3px` outline in #304BC8 |

The account role and device state remain text labels. A warning does not rely on color alone. The dark remote canvas makes the device boundary recognizable in the light workspace. OS appearance, privacy model, authentication, route authorization, API calls, polling and action lifecycle retain their established behavior.

## Web

- Desktop fleet uses compact device rows for scanning connection, location, RAM, storage and battery at once.
- Fleet search covers device, store and location names. Connection filters restrict rows locally.
- Detail uses Ringkasan, Remote layar and Telemetri. Keep the session mounted across section changes and show its open state. Only the screen canvas and controls use a dark background.
- Inventory groups the existing forms for stores, locations and single-use enrollment codes into distinct surfaces.
- Users and audit use the same signed-in workspace, side navigation and surface tokens.
- Login uses the operational light palette with the Fastmart navy action.
- At 801–1000px navigation uses a horizontal header. Smaller widths use a collapsible menu. At phone widths content and controls reflow to one column.

## Android

Compose uses three Material 3 sections named Status, Setup and Dukungan. It uses the shared Fastmart navy and white palette, respects system light or dark appearance, follows system insets, and preserves native buttons, fields, tabs, accessibility labels, enrollment, telemetry, maintenance, notification, accessibility and battery-setting flows. The server address remains supplied through build configuration and can be applied to the same deployment after the SDK verifies the existing registration.

The XML demo keeps a single scrolling page with navy header, registration and support. Both apps use the vendguardBaseUrl build property. New Compose styling does not alter the SDK or remote operation contract.

## Design playground

The development route `/design-playground` shows sample data and explores three layout variations: Meja Operasi, Kartu Lokasi and Fokus Perangkat. The live application defaults to Meja Operasi. Build production hides the playground route. Never use sample chart history as operational telemetry.

## Accessibility and motion

Default text and action color pairs exceed 4.5:1 on their surfaces. Focus remains visible. Native form controls, labels, table semantics, and status text should be kept with their existing interactions. The Web glass preview turns off blur when reduced transparency is requested. Transitions stop when reduced motion is requested. Continue checking contrast for user-selected primary and accent values.

## Boundaries

Do not use the style layer to change API payloads, RBAC, device registration, screen-capture consent, remote touch behavior, notification behavior, host action allowlists, or database state. Do not make device video or kiosk content translucent.
