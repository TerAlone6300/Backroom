# Changelog

## Unreleased

### Levels
- **Level 378: The Flooded Complex.** Unlit flooded rooms and corridors (no ambient light, no music, no ambient sound) with rippling water, larger waves now and then, and Frowners (a glowing face) that only watch. Reach it from Level 37 by walking into a patch of black water, or by standing still for 45 seconds. Arrows painted on the walls lead out: blue to Level 37, green with a flower to Level 414. Never follow the red ones. Arrows to Levels 186 and 588 will appear when those levels are added.
- Level 37 has dark patches and still water.

### Fixes
- Vietnamese is now drawn in the same font as English. The game asked each computer and phone for its own default font, and where that font lacked some Vietnamese letters they were drawn in a different one. The game now ships Noto Sans and Noto Serif (SIL Open Font License) and uses them for every language, on Desktop and Android.

## v1.1.3

The game gets sound support, three new or rebuilt levels (165, 23 and 182), and a rebuilt Level 201. The levels are first versions: the world, its look and its ways out are in; their creatures and special rules are still to come.

### Sound
- The game can now play a **soundtrack** and an **ambient sound** (`.ogg` files). Music plays on the title screen and in every level, and each level has its own ambient sound; Level 201 and Level 182 change their ambient sound with the area you are in, for example the city, the desert and the coast. Tracks cross-fade when you change level, and the sound is lowered while the game is paused.
- **Options > Sound** sets the volume of the music and of the ambient sound, in steps of 10%. It is saved with your other settings.
- The sound files themselves are not in this build yet, so the game is still silent. Where each file goes is written in `docs/audio.md`, and `python3 tools/check_audio.py` lists what is there and what is missing.

### New levels
- **Level 165: Lying Bliss.** Endless bright green hills under a blue sky with puffy clouds. It is too beautiful: look closely and some of the ground is a dead grey patch, and the tree trunks are bone-pale. Four landmarks stand near where you arrive and are the way out: the greenhouse (Level 182), the barn (Level 1), the silo (Level 37) and the road sign by the road (Level 11).
- **Level 23: The Petrified Garden.** The inside of a planet-sized tree. Winding dark tunnels open into huge Glow Rooms lit by bioluminescent growth, with ruins and altars standing in the caverns. Hounds hunt here. Ways out lead to Levels 182, 37, 75 and 1.

### Rebuilt levels
- **Level 182: Aromatherapy** (it replaces City of Dusk). A greenhouse the size of a town inside an enormous forest. Five sections in a row: the Entrance hall, the Outdoor Section with a lawn and a pond, the Floral Section with its flower beds, the Tropical Section jungle, and the Fungi Section, where tall Mykitan mushrooms glow yellow, blue and red. Ways out: the EXIT door (Level 4), the seedling in the Floral Section (Level 23), the wishing well (Level 37), and a survey post far out in the forest (Level 165). Saves made in the old Level 182 move to the nearest free spot.
- **Level 201: A E S T H E T I C.** A vast vaporwave world under one fixed sky: the striped sun sets for ever in the east, and a pale moon hangs over a neon skyline in the west. You arrive in the plaza of the Neon City. Walk east through the Cool Desert, with its Greek and Roman ruins, to the Sunset Coast, with a beach, a pier and a glittering sea. The way out is a TV: four pylons on the TV square show the number of the level behind them (Levels 0, 11, 37 and 182).

### Changes
- A level can now place its not-quite-solid walls where it wants them (`noclipCells`). Other levels are unchanged.
- Level 201: towers are low near the arrival plaza and rise further out, so the sky is open where you arrive.

### Behind the scenes
- Desktop sound is decoded by VorbisSPI and JOrbis (LGPL), which the build adds to the jar. Android plays `.ogg` with its own `MediaPlayer`.
- The wall renderers mirror every texture, which only shows on writing. The TV numbers on Level 201 and the EXIT sign on Level 182 are drawn mirrored so they read correctly.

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
