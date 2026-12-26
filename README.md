<img src="docs/icon.png" width="96" height="96" alt="">

# FreeTV

Live TV from around the world for Android TV: the channels listed on
[TV Garden](https://tvgarden.world), in a guide made for a remote control and a
big screen. Not affiliated with TV Garden or any broadcaster.

About 6,750 channels from 172 countries. Radio, YouTube-only channels and the
site's adult category are not included.

![Watching a channel, with its banner](docs/images/watch.jpg)

| | |
| --- | --- |
| ![The guide with a live picture](docs/images/guide.jpg) | ![The channel list over the picture](docs/images/channels.jpg) |
| ![Moving a channel to another number](docs/images/move.jpg) | ![Selecting several channels](docs/images/select.jpg) |
| ![Choosing the colors](docs/images/colors.jpg) | ![The interface in Arabic, from right to left](docs/images/right-to-left.jpg) |

## Features

- Browse by country, category or language, or search all of them at once, by
  voice too if the TV can.
- Your own country has its place in the side menu.
- The channel keeps playing in the corner while you look around the guide.
- **Your order.** Move channels up and down or straight to a number, one or
  several at a time, in any list. Numbers follow.
- **Favorites** one by one, several at once, or a whole country, category or
  search result. Sort them by name or country, or by hand.
- **Hide** channels, whole countries, categories and languages, and entries of
  the side menu. Settings brings them back.
- Eight color themes, a pure black background and a colorful selection.
- In English, Hebrew, Arabic, Russian, Spanish, French, German and Portuguese,
  mirrored where the language is written from the right.
- Up to 4K, with picture shape, quality, sound track, subtitles and sleep timer.
- Starts on the last channel, tries a channel's other addresses when one fails,
  steps over channels that don't play, and marks blocked and offline ones.
- Evens out the volume between channels.
- "Surprise me" picks a random channel.

## The remote

| Button | Watching | Guide |
| --- | --- | --- |
| OK | Channel banner | Watch, open |
| Hold OK | Add to or remove from Favorites | More: favorite, move, select several, the whole list, preview, hide |
| Up, Down | Next, previous channel (Settings can swap them) | Move |
| Left | Channel list over the picture | Side menu |
| Right | Options: sleep timer, sound, subtitles, picture, quality, source | Full screen |
| Back | Guide (the channel keeps playing) | Back; twice in the side menu leaves |
| CH+, CH– | Next, previous channel | Page up, page down |
| 0 | Previous channel | Previous channel |
| 1–9 | Channel by its number in the list | Go to that number |
| Play/Pause | Pause, go on | Preview in the corner |
| Rewind, Forward | 15 seconds, if the channel keeps a buffer | Previous, next letter |
| Red, Green, Yellow, Blue | Favorite, previous channel, options, search | Favorite, previous, more, search |

Left and right are swapped in Hebrew and Arabic, like the screen.

## Install

You need a TV or box with Android 8 or later. Made and tested on a Sony TV with
Android 11.

1. Download `FreeTV-v1.0.0.apk` from the
   [latest release](https://github.com/roieeedouek/freetv/releases/latest) and
   open it on the TV with a file manager, or install it from a computer:

       adb connect <tv address>:5555
       adb install -r FreeTV-v1.0.0.apk

2. With adb, also run this once. Without it Android runs a freshly installed
   app uncompiled for a while, and it stutters:

       adb shell cmd package compile -m speed -f com.douek.freetv

## Privacy

There is no account, no advertising and no tracking. Favorites and settings stay
on the TV (Android may include them in your own backup). The app talks to the
channels' own servers, to the servers that hold their logos, and to tvgarden.world,
from where it refreshes the channel list every 12 hours. A copy of the list is built
in.

## Build

Needs JDK 17 and the Android SDK (platform 35), with `sdk.dir` in
`local.properties`.

    ./gradlew testReleaseUnitTest assembleRelease

The APK ends up in `app/build/outputs/apk/release` and is signed with the debug
key of the computer that built it, so it can only update an app built on the
same one.

    tools/build_catalog.py   # refresh the built-in list and the logos
    tools/draw_icons.py      # redraw the banner and icons (needs Pillow)

`adb logcat -s FreeTV` shows how long each channel took to start, why channels
failed, and any dropped frames.

### Another language

Copy `app/src/main/res/values/strings.xml` to a folder for the language,
translate it, and add the language to `LANGUAGES` in
[Words.kt](app/src/main/java/com/douek/freetv/ui/Words.kt) and to
`resourceConfigurations` in [app/build.gradle.kts](app/build.gradle.kts). A test
checks that nothing is missing. Android itself knows the names of countries and
languages. The translations so far haven't been checked by native speakers;
corrections are welcome.

### How it is put together

| | |
| --- | --- |
| `data/Catalog*.kt` | The channel list: reading, searching, downloading |
| `data/Store.kt` | Settings, favorites, order, hidden channels |
| `data/HealthChecker.kt` | Asks servers whether a channel would play |
| `player/Tuner.kt` | ExoPlayer: opening, failing over, stalls, tracks |
| `player/Leveler.kt` | Volume between channels |
| `ui/AppModel.kt` | Everything on screen and what each button does; plain Kotlin, unit tested |
| `ui/Menus.kt` | The menus and settings |
| `ui/RowList.kt` | The list that every screen uses |

What keeps it fast on a TV:

- The video is a `SurfaceView` under the interface, so it never passes through
  the app's drawing.
- One object handles all keys. There is no focus system to search or repair.
- A list keeps nine rows and reuses the one that scrolls out. Selection and
  scrolling only redraw, and never lay anything out again.
- The guide stays built while you watch.
- The neighbors of the current channel are contacted ahead of time, so
  changing to them doesn't wait for a new connection.

## Good to know

- FreeTV hosts nothing. Channels are public links run by others, and may stop,
  move or be limited to a country at any time. In a sample of 500, 69% answered
  at the first try; most of the rest timed out, and about half of those answered
  on another try.
- There is no programme guide: TV Garden doesn't have one.
- Logos come from [iptv-org](https://github.com/iptv-org/database)'s public
  database and are loaded from their original addresses. Names and logos belong
  to their owners.
- The interface font is [Figtree](https://github.com/erikdkennedy/figtree),
  under the [SIL Open Font License](licenses/Figtree-OFL.txt).
