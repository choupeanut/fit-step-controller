# Unreleased

## Fixed

- The walking foreground service now stops after completion or failure even if the speed was changed during the session. Previously it stayed alive, kept its notification, used up the Android 15 `dataSync` time quota, and its eventual timeout rewrote a completed session as failed. A completed or stopped session can no longer be marked failed.
- Consecutive Mode 1 records now join end-to-start, so write latency and retries no longer leave gaps or compress steps into a shorter interval.
- Health Connect permissions are re-checked whenever the app resumes, so granting or revoking access in system settings is reflected immediately. The banner no longer contradicts the permission state, and a failed permission check no longer crashes the app.
- Added the `ACTION_SHOW_PERMISSIONS_RATIONALE` entry point that Health Connect requires on Android 13 and lower.
- Rotation and other configuration changes keep inputs and any in-flight Mode 2 batch (state moved to a ViewModel).
- An unparsable stride no longer silently falls back to 0.75 m. Comma decimals are accepted, and invalid targets, strides, or plans over five hours are explained and disable Start.
- A double tap on direct entry no longer writes two records.
- Mode 1 progress now advances in the UI. The service sent the percentage as a `Long`, the UI read it as an `Int`, and it always showed 0%.
- Opening the keyboard no longer pans the window under the status bar (`adjustResize`).
- Failed sessions show a Chinese label, and the banner reports completion.

## Changed

- The notification is in Traditional Chinese, opens the app when tapped, and uses a paw icon. The launcher icon supports Android 13+ themed icons.
- Edge-to-edge layout with IME padding. The Mode 2 card now matches the theme instead of the baseline lavender, and times show as `HH:mm`.
- CI runs lint, uses a read-only token except in the tag-only release job, checks the tag against `versionName`, publishes the matching `RELEASE_NOTES.md` section, and can sign releases with a private key from repository secrets. Actions are pinned to commit SHAs, and Dependabot is enabled.
- Removed unused legacy code. `FakeStepWriter` moved to the test source set.

# v1.2.1

## Fixed

- Mode 2's default 12-hour limit is now clamped to the device-local day start, preventing availability planning and writes from crossing into the previous local date.
- Scan and pre-write re-scan continue to share the same range, and the UI now states that the limit applies only after today's `00:00` boundary.

## Validation

- Unit tests, Android lint, debug APK, and release APK builds pass locally.

# v1.2.0

Added a configurable recent-window limit for Mode 2 empty-window backfill.

## Added

- Mode 2 now defaults to scanning and backfilling only the previous 12 hours.
- Added an option to restore the original local-midnight-to-now scan range.
- Changing the range option clears stale availability data and rescans before writing.
- Updated the Mode 2 documentation and range-planner unit tests.

## Validation

- Unit tests, Android lint, debug APK, and release APK builds pass locally.

# v1.1.2

Corrected Mode 2's daily availability window.

## Fixed

- Empty-window scanning now covers the device-local calendar day from `00:00` (midnight) through the scan instant, instead of starting at noon.
- Updated the Mode 2 UI, documentation, and timezone-boundary test to match the midnight start.

## Validation

- Unit tests, Android lint, debug APK, release APK, and connected Android tests pass.

# v1.1.1

Interactive speed-slider fix and refreshed app presentation.

## Fixed

- Replaced the interrupted Material3 speed slider gesture with a dedicated horizontal drag surface that works inside the vertically scrollable screen.
- Speed changes now continue while the thumb is dragged and are committed when the user releases it; track taps and the 3–10 km/h quick choices remain available.
- Prevented progress broadcasts from overwriting the locally dragged speed until the gesture finishes.

## Changed

- Refined the Chinese walking/backfill layout and updated the cat-paw app icon assets.
- Updated release metadata to version `1.1.1` / version code `9`.

## Validation

- Unit tests, Android connected tests, debug APK build, and emulator drag/release validation passed.

# v1.1.0

Documentation, release-readiness, and AI-agent safety update.

## Changed

- Rewrote the README around the current Mode 1, Mode 2, Advanced direct-entry, Health Connect, validation, and platform-limit behavior.
- Added `AI_USAGE.md` with architecture invariants, Health Connect correctness rules, safe AI-agent workflow, and release checklist.
- Documented that Mode 2 empty windows describe missing step records, not proof of physical inactivity.
- Updated release metadata to version `1.1.0` / version code `8`.

## Validation

- Unit tests, Android lint, debug APK, and release APK builds are required before the `v1.1.0` tag is published.

# v1.0.6

Availability-aware backfill and live pacing controls.

## Added

- Mode 2 scans all granted Health Connect step sources for empty local 12:00-to-now windows, shows a theoretical `10 km/h + 0.35 m` capacity, and fills requested steps oldest-first with re-scans and idempotent record IDs.
- Mode 1 shows remaining duration and estimated finish time, and applies speed-slider changes live while preserving the old rate for already elapsed time.

## Limits

- Empty windows mean no `StepsRecord` was found; they do not prove the user was physically inactive. Health Connect/Google Fit source priority can still change displayed aggregates.

# v1.0.5

Cat-paw branding and resilient background pacing.

## Fixed

- Mode 1 now keeps the CPU awake with a bounded partial wake lock while its persistent `dataSync` foreground service is running, continues after the app task is removed, and restores a sticky session after service recreation.
- Launcher and round icons now use the friendly “活力步步” cat-paw mark.

## Limits

- Android battery managers, user force-stop, and the Android 15 `dataSync` foreground-service limit can still stop work; paced sessions remain capped at five hours.

# v1.0.4

Health Connect write verification and session recovery.

## Fixed

- Direct step entry writes a unique manual `StepsRecord` ending at the current time and verifies the exact app-origin record before reporting success.
- Repeated writes use stable client record IDs so retries do not duplicate a pending record.
- Paced walking persists pending chunks, retries provider failures, restores state after service recreation, excludes paused time, and reports failures instead of silently stopping.
- Android 15 `dataSync` timeout is handled safely and sessions are limited to five hours.

## Changed

- Google Sign-In was removed because it did not authorize Google Fit writes; Health Connect is now the explicit data boundary.
- Google Fit totals are documented as a separately synchronized, source-prioritized aggregate.

# v1.0.3

Step interval and walking progress fix.

## Fixed

- Direct step entry now allocates non-overlapping historical time windows. Repeated submissions no longer write 1,000 steps into the same recent minutes, which caused Health Connect and Google Fit aggregation to dedupe or normalize the apparent increase.
- Direct entry now reports both this app's raw step records and Health Connect aggregate totals for the written interval.
- Paced walking no longer writes a chunk immediately at start. It writes after each real elapsed interval, so paused time is not counted.

## Added

- Paced walking progress bar on the main screen.
- Paced walking Pause, Resume, and Stop controls on the main screen.

# v1.0.2

Foreground service and direct-entry feedback fix.

## Fixed

- Paced walking no longer starts a `health` foreground service. Android 14/15 require extra sensor or activity-recognition permissions for that type, so the service now uses `dataSync`, which matches periodic Health Connect writes.
- Direct step entry now immediately displays a writing state and shows the final success/error message inside the direct-entry card.

# v1.0.1

Google Sign-In diagnostics release.

## Changed

- Debug APK now uses package `com.choupeanut.fitstepcontroller` instead of `com.choupeanut.fitstepcontroller.debug`.
- Debug and release APKs now use a stable test signing key for repeatable OAuth setup.
- Google Sign-In failures now show the concrete Google status code on screen and write details to Logcat.
- This makes OAuth package/SHA-1 misconfiguration visible instead of reporting every failure as cancellation.

## OAuth Reminder

If the app reports `DEVELOPER_ERROR (10)`, create or update an Android OAuth client with:

- Package: `com.choupeanut.fitstepcontroller`
- SHA-1: `C0:4B:CB:08:06:37:66:4F:3B:0F:7C:B8:6C:A2:EA:01:D4:2A:B8:75`

This committed key is for test APKs only and must not be used for Play Store production signing.

# v1.0.0

Initial Android release for device testing.

## Included

- Kotlin + Jetpack Compose Android app.
- Google Sign-In account linking with profile/email scope.
- Health Connect permission flow for reading and writing steps.
- Mode 1 paced walking at 3-12 km/h with a step target.
- Mode 2 direct step entry with immediate Health Connect write and aggregate read-back.
- Unit tests for step planning, chunking, completion, and aggregate behavior.
- GitHub Actions build for debug and release APK artifacts.

## Test APKs

- `app-debug.apk` is signed with the Android debug key and is the recommended APK for first device testing.
- `app-release.apk` is signed with the committed test key and is produced for device testing only. It is not Play Store production signed.

## OAuth Note

No `google-services.json`, Android OAuth client, Web OAuth client, or keystore was found in the original local folders. This release uses Google Sign-In basic profile/email linking without requesting a server auth code or ID token. Add a configured Android OAuth client later if server-side account verification becomes required.

## Health Connect Note

Google Fit display depends on the Android device syncing Google Fit with Health Connect. The app verifies Health Connect aggregate totals after writes; Google Fit dashboard display may lag or require enabling sync in Google Fit settings.
