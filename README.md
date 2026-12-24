# Manna

An unofficial [Mealie](https://mealie.io) client for the Light Phone III. Look at your meal plan, find a recipe, and cook from it.

It talks only to the Mealie server you give it. No analytics, no ads, no other network calls.

Manna is an independent project. It isn't made by, affiliated with, or endorsed by the Mealie project.

## Features

- **Meal plan:** one week at a time, Sunday to Saturday, laid out like Light's calendar. The arrows in the top bar move between weeks. Tap a recipe in the plan to open it.
- **Recipes:** all recipes sorted by name. Start typing and the list narrows to matching titles. Scrolling puts the keyboard away.
- **Recipe:** description, ingredients (grouped under their section headings), numbered steps, and notes. The screen stays on while a recipe is open.
- **Scale a recipe:** ☰ on a recipe, from ½× to 4×. Changes the ingredient amounts on screen, not the recipe in Mealie. Amounts mentioned in the steps stay as written, and unit names are only adjusted in English.
- **Add to the meal plan:** ☰ on a recipe, then a day between today and the end of next week. It's added as dinner. This needs a connection, and it's the only thing the tool changes on your server.
- **Settings:** server address, username, and password. Only the API token Mealie issues is kept, sealed with the Android Keystore. The password is never stored. Once you're signed in, Settings shows when the saved copy was last updated.

## How sync works

The tool keeps a copy of your recipes and nearby weeks of the meal plan on the phone, so screens open instantly and recipes you've already downloaded work without a connection.

- **Recipes:** on first sign-in, every recipe downloads. After that, the tool checks the recipe list when it opens (at most every 5 minutes) and downloads only recipes that were added or changed. Recipes deleted on the server are removed from the phone.
- **Meal plan:** every time the meal plan is shown, the visible week and the weeks on either side are fetched again. Weeks you've never opened show "Loading…" until they arrive.
- **Signing out** removes everything saved on the phone.

## Setup

1. Open Settings (gear icon on the meal plan).
2. Enter your server address, for example `https://mealie.example.com`. A bare `host:port` gets `http://` added.
3. Enter your Mealie username and password, then SIGN IN.

The phone has to be able to reach the server. A home-network or Tailscale address only works when the phone is on that network.

## Not in this version

- Photos. The phone's display is monochrome, so this is left for a later decision.
- Removing or moving meals, meals other than dinner, and editing recipes.
- Shopping lists, cooking mode, and timers.

## Building

See `AGENTS.md` for the build, test, and sideload commands.
