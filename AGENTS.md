# VendGuard project guidance

- Preserve the Go API, PostgreSQL schema, authentication, role checks, Android enrollment, synchronization, telemetry, screen capture consent, remote input, and allowlisted actions when changing the UI.
- Use the established VendGuard design system in [DESIGN.md](DESIGN.md). Use Fastmart navy (#101579) for brand actions. Keep primary operations on the light workspace and the Android video display dark.
- Keep the Web design playground at `admin/app/design-playground` restricted to development builds. Use representative fixture data in previews.
- Keep Android server URLs in build configuration (vendguardBaseUrl for both standard demos). Never show bearer credentials or enrollment secrets beyond their existing authorized flows.
- Follow native Compose patterns on Android. Run `pnpm exec tsc --noEmit --incremental false`, `pnpm build`, and the SDK unit tests when validating UI changes that touch these areas.
