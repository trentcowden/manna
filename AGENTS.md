# AGENTS.md

## What this repo is

Read-only Mealie client for the Light Phone III. The repo is a fork of [lightphone/light-sdk](https://github.com/lightphone/light-sdk) (the same layout as `scorekeeper-light`, `things-light`, and `audiobookshelf-light`). Everything outside `tool/` is the inherited SDK. The tool is the `:tool` Gradle module, package `com.trentcowden.mealie`. Keep SDK changes out of this repo unless they're truly needed.

## Commands

Needs JDK 17 or newer and the Android SDK (API 36). Always pass `-DlightSdk.toolOnly=true`.

```bash
./gradlew :tool:assembleDebug -DlightSdk.toolOnly=true        # build
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true    # unit tests
./gradlew :tool:lintDebug -DlightSdk.toolOnly=true            # lint
adb install -r tool/build/outputs/apk/debug/tool-debug.apk    # sideload
```

`local.properties` holds machine-specific paths and a GitHub package token copied from a sibling repo. It is git-ignored. Don't commit it, and replace the token with your own if the build needs one.

## Testing against the Pi

The Mealie instance runs on the Pi (see `~/pi/pi-CLAUDE.md`, "Mealie"). Port 9925 is reachable over Tailscale (`100.113.173.100`), on the LAN (`raspberrypi.local`), and publicly as `https://recipes.trentcowden.com`, which the Cloudflare tunnel exposes for `/api/*` only. Auth is in `~/.config/mealie/` (`password`, `token`). Read the file contents into a variable and never print them. Note that `curl --data-urlencode password@file` keeps a trailing newline, so strip it first.

Endpoints in use (all GET, plus one POST for login):

- `POST /api/auth/token` (form: `username`, `password`, `remember_me=true`) returns `access_token`.
- `GET /api/households/mealplans?start_date&end_date&page&perPage`
- `GET /api/recipes?search&orderBy=name&orderDirection=asc&page&perPage`
- `GET /api/recipes/{slug}`

Mealie answers 401 for a bad password and for a bad or missing bearer token.

## Architecture

- `api/MealieApi.kt`: `MealieClient` (open for tests) wraps Ktor. Login trades username and password for a token. Every other call sends `Authorization: Bearer`. A 401 becomes `SignedOutException`. Pagination is capped.
- `api/Models.kt`: kotlinx-serialization models for only the fields the tool reads. Unknown fields are ignored.
- `storage/MealieStore.kt`: the one sign-in, in `filesDir/mealie-sign-in.json` (written atomically). The token is sealed by `KeystoreTokenCipher` (`storage/TokenCipher.kt`).
- `data/MealieDb.kt`: Room database `mealie.db`, holding `recipes` (list fields plus the full recipe as JSON in `detailJson`), `plan_entries`, and `synced_days`. `synced_days` separates "nothing planned" from "never downloaded". `RoomStore` implements `LocalStore`.
- `sync/SyncEngine.kt`: the sync rules, behind `MealieSource` and `LocalStore` interfaces so `SyncEngineTest` runs on the JVM with fakes. Recipe sync fetches the list and downloads details only where `updatedAt` changed (4 at a time). It runs single-flight, at most once per 5 minutes unless forced. Plan sync replaces a date range. A 401 sets `status.signedOut`.
- `sync/Sync.kt`: the process-wide engine wired to the real API and database. The plan syncs the visible week ± 1 week.
- `AppInit.kt`: loads the sign-in and opens the database. Called by every screen before use, because tools have no Application class.
- `Logic.kt`: pure functions for grouping the plan by day, entry labels, filtering, and formatting. Tested on the JVM in `LogicTest`.
- `screens/`: `PlanScreen` is the initial screen. `RecipesScreen`, `RecipeScreen`, and `SettingsScreen` are reached from it. `Common.kt` holds the shared scaffold, the back bar, and the text editor. All screens extend `MealieScreen`.

Screens read only from the database (Room `Flow`s) and ask `Sync` to refresh. They never render network results directly, so a sync updates whatever is on screen. `PlanScreen.onScreenShow` (launch, and every return, including from Settings) refreshes the plan and starts a background recipe sync. `RecipeScreen` fetches a single recipe only if its details aren't saved yet.

The database is a pure cache of the server. Nothing user-owned lives in it, so schema changes just bump `MealieDb.VERSION` (destructive migration, re-synced on next open). Keep it that way. Signing out clears it.

## Conventions

- Follow `TOOL_GUIDELINES.md` (Light's Tool Library rules): read only, no analytics or ads, talk only to the user's server, LightOS design (monochrome, stock Light components).
- Use stock Light components. There's no spinner, no toggle, and no dialog, so loading is text and confirmations are separate screens.
- Bottom bars take at most 3 items when any is text.
- `README.md` is user-facing. Update it when behavior it describes changes.
