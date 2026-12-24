# AGENTS.md

## What this repo is

Manna, an unofficial Mealie client for the Light Phone III. Only the app is called Manna; "Mealie" in code and text means the server and its API. It reads recipes and the meal plan; the only thing it writes is a new meal plan entry. The repo is a fork of [lightphone/light-sdk](https://github.com/lightphone/light-sdk) (the same layout as `scorekeeper-light`, `things-light`, and `audiobookshelf-light`). Everything outside `tool/` is the inherited SDK. The tool is the `:tool` Gradle module, package `com.trentcowden.manna`. Keep SDK changes out of this repo unless they're truly needed.

## Commands

Needs JDK 17 or newer and the Android SDK (API 36). Always pass `-DlightSdk.toolOnly=true`.

```bash
./gradlew :tool:assembleDebug -DlightSdk.toolOnly=true        # build
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true    # unit tests
./gradlew :tool:lintDebug -DlightSdk.toolOnly=true            # lint
adb install -r tool/build/outputs/apk/debug/tool-debug.apk    # sideload
```

`local.properties` holds machine-specific paths and a GitHub package token copied from a sibling repo. It is git-ignored. Don't commit it, and replace the token with your own if the build needs one.

## Testing against a real server

Server addresses and where the credentials live are in `local/testing.md`, which is git-ignored. This repo is public, so keep those details out of tracked files. Never print a password or token.

Endpoints in use:

- `POST /api/auth/token` (form: `username`, `password`, `remember_me=true`) returns `access_token`.
- `GET /api/households/mealplans?start_date&end_date&page&perPage`
- `POST /api/households/mealplans` (JSON: `date`, `entryType`, `recipeId`) adds an entry. Always send `entryType`: Mealie's default is breakfast.
- `GET /api/recipes?search&orderBy=name&orderDirection=asc&page&perPage`
- `GET /api/recipes/{slug}`

Mealie answers 401 for a bad password and for a bad or missing bearer token.

## Architecture

- `api/MealieApi.kt`: `MealieClient` (open for tests) wraps Ktor. Login trades username and password for a token. Every other call sends `Authorization: Bearer`. A 401 becomes `SignedOutException`. Pagination is capped.
- `api/Models.kt`: kotlinx-serialization models for only the fields the tool reads. Unknown fields are ignored.
- `storage/MannaStore.kt`: the one sign-in, in `filesDir/manna-sign-in.json` (written atomically). The token is sealed by `KeystoreTokenCipher` (`storage/TokenCipher.kt`).
- `data/MannaDb.kt`: Room database `manna.db`, holding `recipes` (list fields plus the full recipe as JSON in `detailJson`), `plan_entries`, and `synced_days`. `synced_days` separates "nothing planned" from "never downloaded". `RoomStore` implements `LocalStore`.
- `sync/SyncEngine.kt`: the sync rules, behind `MealieSource` and `LocalStore` interfaces so `SyncEngineTest` runs on the JVM with fakes. Recipe sync fetches the list and downloads details only where `updatedAt` changed (4 at a time). It runs single-flight, at most once per 5 minutes unless forced. Plan sync replaces a date range. A 401, or a saved token that can't be decrypted, sets `status.signedOut`. Recipe and plan failures are kept separately. `reset()` (sign-out, new sign-in) starts a new `Era`; a sync from an older one can't write to the store or the status. `addToPlan` posts one entry, then syncs that day.
- `Scaling.kt`: scales an ingredient's text rather than its fields, so it works for unparsed ingredients and saved copies. `ScalingTest` has the odd cases, taken from real recipes.
- `sync/Sync.kt`: the process-wide engine wired to the real API and database. The plan syncs the visible week ± 1 week.
- `AppInit.kt`: loads the sign-in and opens the database. Called by every screen before use, because tools have no Application class.
- `Logic.kt`: pure functions for grouping the plan by day, entry labels, filtering, and formatting. Tested on the JVM in `LogicTest`.
- `screens/`: `PlanScreen` is the initial screen. `RecipesScreen`, `RecipeScreen`, and `SettingsScreen` are reached from it. `RecipeScreen`'s ☰ opens a `ChoiceScreen`, which leads to the scale choices or `AddToPlanScreen`. `SearchKeyboard.kt` embeds Light's keyboard in the recipe list, because the SDK's editor takes the whole screen. `Common.kt` holds the shared scaffold, the back bar, and `editLine`. Screens with a view model extend `MannaScreen`.

Screens read only from the database (Room `Flow`s) and ask `Sync` to refresh. They never render network results directly, so a sync updates whatever is on screen. `PlanScreen.onScreenShow` (launch, and every return, including from Settings) refreshes the plan and starts a background recipe sync. `RecipeScreen` fetches a single recipe only if its details aren't saved yet.

The database is a pure cache of the server. Nothing user-owned lives in it, so schema changes just bump `MannaDb.VERSION` (destructive migration, re-synced on next open). Keep it that way. Signing out clears it.

## Conventions

- Follow `TOOL_GUIDELINES.md` (Light's Tool Library rules): no analytics or ads, talk only to the user's server, LightOS design (monochrome, stock Light components).
- Use stock Light components. There's no spinner, no toggle, and no dialog, so loading is text and confirmations are separate screens.
- Bottom bars take at most 3 items when any is text.
- `README.md` is user-facing. Update it when behavior it describes changes.
