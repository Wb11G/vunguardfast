# VendGuard design system

## Product direction

VendGuard uses a light operational workspace with dark live-device displays. The visual language is intended for technicians and operators who check fleet health, find a kiosk, and act on its current state.

## Core tokens

| Use | Value |
| --- | --- |
| Canvas | `#F1F5F3` |
| Primary surface | `#FFFFFF` |
| Main text | `#142A27` |
| Supporting text | `#4B625D` |
| Brand action | `#0B6157` |
| Warning | `#814508` on `#FFEBC9` |
| Main border | `#CCD9D5` |
| Remote display | `#101B20` |
| Standard radius | `12px` |
| Keyboard focus | `3px` visible teal outline |

The account role and device state remain text labels. A warning does not rely on color alone. The dark remote canvas makes the device boundary recognizable in the light workspace. OS appearance, privacy model, authentication, route authorization, API calls, polling and action lifecycle retain their established behavior.

## Web

- Desktop fleet uses compact device rows for scanning connection, location, RAM, storage and battery at once.
- Fleet search covers device, store and location names. Connection filters restrict rows locally.
- Detail keeps the current live session, consent, input and allowlisted action flows, inside a dark device canvas.
- Inventory groups the existing forms for stores, locations and single-use enrollment codes into distinct surfaces.
- Users and audit use the same signed-in workspace, side navigation and surface tokens.
- Login uses the operational light palette with the same teal action.
- At tablet widths navigation becomes a horizontal header. At phone widths content and controls reflow to one column.

## Android

Compose uses three Material 3 sections named Status, Setup and Dukungan. It uses the shared teal and forest palette, respects system light or dark appearance, follows system insets, and preserves native buttons, fields, tabs, accessibility labels, enrollment, telemetry, maintenance, notification, accessibility and battery-setting flows. The server address remains supplied through build configuration and can be applied to the same deployment after the SDK verifies the existing registration.

The XML demo retains its original provisioning layout. New Compose styling does not alter the SDK or remote operation contract.

## Design playground

The development route `/design-playground` shows sample data and explores three layout variations: Meja Operasi, Kartu Lokasi and Fokus Perangkat. The live application defaults to Meja Operasi. Build production hides the playground route. Never use sample chart history as operational telemetry.

## Accessibility and motion

Default text and action color pairs exceed 4.5:1 on their surfaces. Focus remains visible. Native form controls, labels, table semantics, and status text should be kept with their existing interactions. The Web glass preview turns off blur when reduced transparency is requested. Transitions stop when reduced motion is requested. Continue checking contrast for user-selected primary and accent values.

## Boundaries

Do not use the style layer to change API payloads, RBAC, device registration, screen-capture consent, remote touch behavior, notification behavior, host action allowlists, or database state. Do not make device video or kiosk content translucent.
