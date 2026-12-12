# Changelog

## Unreleased

Level 201 is rebuilt as a vaporwave world. This is the first part; its creatures, the VHS tapes and the music are still to come.

### New
- **Level 201: A E S T H E T I C.** A vast world under one fixed sky: the striped sun sets for ever in the east, and a pale moon hangs over a neon skyline in the west. You arrive in a plaza in the **Neon City**, a metropolis of towers, shops and parks at night, with a glowing grid under your feet. Walk east through the **Cool Desert**, with the ruins of Greek and Roman temples, statues and obelisks on lavender and mint dunes, until you reach the **Sunset Coast**: a peach beach, palm trees, huts, a long pier and a sea that glitters toward the sun.
- **The way out is a TV.** On the TV square, one block east of the arrival plaza, four pylons are stacks of TVs. Each shows the number of the level behind it, and you leave by noclipping into one: Level 0, Level 11, Level 37 and Level 182.

### Changes
- Towers are low near the arrival plaza and rise further out, so the sky is open where you arrive.
- A level can now place its not-quite-solid walls where it wants them (`noclipCells`). Other levels are unchanged.

### Behind the scenes
- Only the TV pylons draw writing on a wall, and the wall renderers mirror every texture, so the TV textures are drawn mirrored to read correctly.

## v1.1.0 — 2026-12-10

Everything since the Almond Water model rework.

### New
- **Level 414: Hortus Aeturnus.** A new open-sky level: an endless spring garden with forests, valleys of hydrangeas and bougainvillea, small towns, glasshouses, an iron greenhouse with a glowing cube, a glass dome with a waterfall and a town inside it, and Everspring Atrium, a castle in the middle of the land. Its people, the Ivlania, are friendly plant folk who never attack. Supplies are plentiful and there is no danger.
  - Way in: glowing vines can appear in most levels (not Level 6). Follow them to an arch covered in flowers and walk through. Everyone in a world sees the same vines.
  - Way out: stand still for a few seconds and wish to leave. A flagstone path opens where you face, lined with flowering bushes. Dandelions lead to Level 11, Pansies to 37, Hibiscus to 75, Morning Glories to 182, Roses to 201.
- **Languages.** Options > Language is now a menu. Switching used to do nothing on screen; every text now changes. English and Vietnamese are included, the game starts in your system language when it has it, and the choice is saved. Texts live in `.lang` files (`assets/lang`), so more languages are a file plus one line. Parts of the Vietnamese are still untranslated and show in English.

### Graphics
- Open worlds (Hortus, the Island, the Graveyard, and the City on Android) are drawn from GPU chunk meshes on OpenGL ES and Vulkan instead of the CPU alone.
- Level 414 and other worlds with a sun look much richer: smooth textures, haze that takes the colour of the sky, sun-facing light, light shafts, drifting pollen and falling petals (Quality Medium and High), a sky with clouds, a sun and mountains.
- Hortus planting: trees with thin trunks and rounded or tiered crowns, twice as many of them, plus bushes, ferns, palms and climbing flowers.
- **Android: Options > Graphics > Lamp light** (Off / On / Even). The City's street lamps are drawn on the GPU, and Even blends neighbouring lamps smoothly. Off keeps the old look.
- Trees and bushes are the same in every game and at every Quality. Bushes are solid. Low and Desktop show them as blocks with the same flowers, so you see what blocks you.
- The City, the Warrior's Trial, Hortus Aeturnus and the Grave are the same in every game.

### Windows
- The game folder is `%APPDATA%\.backroom\version`, with your saves in `.backrooms` inside it. The old `~/.backrooms` folder is moved there once, on the first start. Linux and macOS are unchanged.
- A launcher can start the game with `-Dbackrooms.noUpdate=true` (no in-game update check) and `-Dbackrooms.noMove=true` (no save move).

### Fixes
- Hortus ground and plants could differ between devices because of a cache bug; they no longer depend on the order they were asked in.
- Android: a graphics constant from OpenGL ES 3.0 was used in an ES 2.0 build and did not compile.

### Behind the scenes
- New `tools/check_lang.py` (runs in CI) fails on duplicate or missing language keys and broken placeholders. New Simple Compile workflow, and the version is now `1.1.<runs since the bump>`.
- The Vulkan mesh path was checked in software (lavapipe), not yet on a device.

## v1.0.x

Builds 1.0.1 to 1.0.49 numbered by CI run. See the GitHub releases for each build.
