# Mealie

A read-only Mealie client for the Light Phone III. Look at this week's meal plan and your recipes, and nothing else.

It talks only to the Mealie server you give it. No analytics, no ads, no other network calls.

## Features

- **Meal plan:** one week at a time, Sunday to Saturday, laid out like Light's calendar. The arrows in the top bar move between weeks. Tap a recipe in the plan to open it.
- **Recipes:** all recipes sorted by name. Tap the search field to filter by title.
- **Recipe:** description, ingredients (grouped under their section headings), numbered steps, and notes.
- **Settings:** server address, username, and password. Only the API token Mealie issues is kept, sealed with the Android Keystore. The password is never stored. Once you're signed in, Settings shows when the saved copy was last updated.

## How sync works

The tool keeps a copy of your recipes and nearby weeks of the meal plan on the phone, so screens open instantly and recipes you've already downloaded work without a connection.

- **Recipes:** on first sign-in, every recipe downloads. After that, the tool checks the recipe list when it opens (at most every 5 minutes) and downloads only recipes that were added or changed. Recipes deleted on the server are removed from the phone.
- **Meal plan:** every time the meal plan is shown, the visible week and the weeks on either side are fetched again. Weeks you've never opened show "Loading…" until they arrive.
- **Signing out** removes everything saved on the phone.

## Setup

1. Open Settings (gear icon on the meal plan).
2. Enter your server address, for example `https://recipes.trentcowden.com`. A bare `host:port` gets `http://` added.
3. Enter your Mealie username and password, then SIGN IN.

The phone has to be able to reach the server. Use the public `recipes.trentcowden.com` address (the server exposes only its API there). A home-network or Tailscale address only works when the phone is on that network.

## Not in this version

- Photos. The phone's display is monochrome, so this is left for a later decision.
- Editing the meal plan, recipes, or anything else on the server.
- Shopping lists, cooking mode, and timers.

## Building

See `AGENTS.md` for the build, test, and sideload commands.
