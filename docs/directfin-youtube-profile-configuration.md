# Phase 3a.0a — Profile YouTube configuration

- Directfin origin/key remain encrypted and device-local, scoped by profile. No credential migration or upload.
- Standalone and SponsorBlock URL edits now write only the active adult profile's local override. Missing override reads the old shared/cloud/deployment default for compatibility; explicitly saving or disabling pins that profile's value independently. This is not a migration of the global Cloud schema. A later Cloud restore can still change the compatibility default for untouched profiles.
- Selecting or disabling standalone atomically saves its profile override and removes only that profile's Directfin credential, preserving prior backend-switch semantics.
- Player fullscreen, quality and comments defaults are isolated per profile on this device, seeded once from legacy shared preferences. Children retain independent presentation preferences, and existing comments restrictions.
- Existing kids routing and library policy remain unchanged until 3a.0b. No inherited Directfin credential, account requests, or watch-history sync in this patch.
- Validate two adult profiles using distinct Directfin keys and/or standalone URLs; disable one and verify the other still plays. Test sponsor overrides and independent fullscreen/quality across adult and child profiles, switching profiles while dialogs are open, restart, global search and native playback on mobile/TV. No cloud schema changes in this increment.
