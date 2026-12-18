# Sound

The game plays two things: a **soundtrack** (music) and an **ambient sound** (the sound of the place). Both are `.ogg` files (Ogg Vorbis) that you drop into the repo. Nothing else needs to be done: the build puts them in the desktop jar and the Android app.

## Where the files go

```
app/src/main/assets/audio/
    music/      the soundtrack
    ambient/    the ambient sound
```

The file name decides where a file plays. A file that does not exist is simply silent, so you can add them one at a time. Run

```
python3 tools/check_audio.py
```

to see which of the 44 files exist, how big they are, and to catch typos in names.

### Soundtrack: `audio/music/`

| File | Plays |
|---|---|
| `menu.ogg` | title screen and menus |
| `level_0.ogg` | soundtrack, Level 0: Threshold |
| `level_1.ogg` | soundtrack, Level 1: Habitable Zone |
| `level_2.ogg` | soundtrack, Level 2: Abandoned Utility Halls |
| `level_3.ogg` | soundtrack, Level 3: Electrical Station |
| `level_4.ogg` | soundtrack, Level 4: Abandoned Office |
| `level_5.ogg` | soundtrack, Level 5: Terror Hotel |
| `level_6.ogg` | soundtrack, Level 6: Lights Out |
| `level_11.ogg` | soundtrack, Level 11: The City |
| `level_23.ogg` | soundtrack, Level 23: Petrified Garden |
| `level_37.ogg` | soundtrack, Level 37: Sublimity |
| `level_75.ogg` | soundtrack, Level 75: Liminality |
| `level_139.ogg` | soundtrack, Level 139: Warriors Trial |
| `level_165.ogg` | soundtrack, Level 165: Lying Bliss |
| `level_182.ogg` | soundtrack, Level 182: Aromatherapy |
| `level_201.ogg` | soundtrack, Level 201: Aesthetic |
| `level_414.ogg` | soundtrack, Level 414: Hortus Aeturnus |
| `level_grave.ogg` | soundtrack, The Grave |

`menu.ogg` plays on the title screen and in the menus. A level's file plays while you are in that level and fades into the next one (about 2 seconds) when you change level.

### Ambient sound: `audio/ambient/`

| File | Plays |
|---|---|
| `level_0.ogg` | ambient, Level 0: Threshold |
| `level_1.ogg` | ambient, Level 1: Habitable Zone |
| `level_2.ogg` | ambient, Level 2: Abandoned Utility Halls |
| `level_3.ogg` | ambient, Level 3: Electrical Station |
| `level_4.ogg` | ambient, Level 4: Abandoned Office |
| `level_5.ogg` | ambient, Level 5: Terror Hotel |
| `level_6.ogg` | ambient, Level 6: Lights Out |
| `level_11.ogg` | ambient, Level 11: The City |
| `level_23.ogg` | ambient, Level 23: Petrified Garden |
| `level_37.ogg` | ambient, Level 37: Sublimity |
| `level_75.ogg` | ambient, Level 75: Liminality |
| `level_139.ogg` | ambient, Level 139: Warriors Trial |
| `level_165.ogg` | ambient, Level 165: Lying Bliss |
| `level_182.ogg` | ambient, Level 182: Aromatherapy (used for any area without its own file) |
| `level_182_entrance.ogg` | ambient, Level 182: Aromatherapy, entrance area |
| `level_182_outdoor.ogg` | ambient, Level 182: Aromatherapy, outdoor area |
| `level_182_floral.ogg` | ambient, Level 182: Aromatherapy, floral area |
| `level_182_tropical.ogg` | ambient, Level 182: Aromatherapy, tropical area |
| `level_182_fungi.ogg` | ambient, Level 182: Aromatherapy, fungi area |
| `level_182_forest.ogg` | ambient, Level 182: Aromatherapy, forest area |
| `level_201.ogg` | ambient, Level 201: Aesthetic (used for any area without its own file) |
| `level_201_city.ogg` | ambient, Level 201: Aesthetic, city area |
| `level_201_desert.ogg` | ambient, Level 201: Aesthetic, desert area |
| `level_201_coast.ogg` | ambient, Level 201: Aesthetic, coast area |
| `level_414.ogg` | ambient, Level 414: Hortus Aeturnus |
| `level_grave.ogg` | ambient, The Grave |

`level_<id>.ogg` is the ambient sound of a whole level. Level 201 and Level 182 also change with the area you stand in (the files ending in `_city`, `_desert`, `_coast` and so on). When an area has no file of its own, `level_<id>.ogg` plays there instead, so you can start with one file per level and add the areas later. The area names are fixed by the code, see `LevelSpec.ambient`.

## How to make the files

- **Ogg Vorbis** (`.ogg`). Not Opus, not MP3, and not WAV renamed to `.ogg`.
- **Loops.** Every file plays in a loop, so make the end meet the start (no silence at the ends, no fade out). Soundtracks of 1 to 3 minutes and ambient sounds of 30 to 90 seconds work well.
- **44.1 kHz** is safest. Stereo for music; **mono is fine for ambient sound** and makes the file half the size.
- Quality 4 (about 128 kbit/s) is plenty, for example `ffmpeg -i in.wav -c:a libvorbis -q:a 4 out.ogg`.
- **Size matters**: everything is inside the app. At about 2 MB per soundtrack and 1 MB per ambient file, all 44 files come to roughly 45 MB.
- Leave some headroom: the soundtrack and ambient sound have their own volume setting (Options > Sound), but they play on top of each other.

## Volume

Options > **Sound** has two settings, **Music** and **Ambient**, in steps of 10%. They are saved with the rest of the settings. The sound is lowered while the game is paused and while you are dead.

## What the code does

- `Sound.kt` (shared) decides what should play, cross-fades, and applies the volume.
- `desktop/DesktopSound.kt` plays it with `javax.sound`. Java cannot read Ogg Vorbis by itself, so the build adds a decoder (VorbisSPI and JOrbis, from Ubuntu's `libvorbisspi-java` and `libjorbis-java`; both are LGPL) to the jar. Run from source without them and the game is silent, with a message on the console.
- `AndroidSound.kt` plays it with `MediaPlayer`, which reads Ogg Vorbis itself. It pauses when the app goes to the background.
- Without a sound card or output device the game is silent and says so once on the console.
