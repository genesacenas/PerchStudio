# Perch

Floating "Dynamic Island" pill and glass dock for Android. Native Java, no Gradle, no libraries.

![Perch poster](docs/perch-poster.png)

*Perch at work: the pill carries the music, the dock carries the working apps — one tap away, over whatever else is on screen.*

![Perch dock standing vertical](docs/perch-vertical.jpg)

*Docked to the edge, the dock stands vertical. Dragged to the middle, it lies horizontal again.*

![Perch dock paging with arrowheads](docs/perch-paging.jpg)

*When the dock holds more apps than fit, arrowhead buttons page through them — dimmed at the end of travel, gone when everything fits.*

---

Swiping the screen is time consuming. Perch answers that: a floating
pill and a glass dock that ride over the work, so the apps you use
all day are one tap away instead of screens away. It is native Java,
built without Gradle and without libraries, and it holds no
INTERNET permission — everything happens on the phone.

## What it does

- **Floating pill** — tap to expand, tap outside to collapse. Its
  distance from the top is adjustable, so it never hides under the
  camera.
- **Music tab** — now playing, artwork, progress, and
  prev / play-pause / next for any app that publishes a media
  session. Perch has no music of its own; it borrows whatever is
  playing elsewhere on the phone.
- **Notes tab** — add and delete notes, stored in SQLite on the
  phone.
- **Glass dock** — your chosen apps, picked from everything
  installed; ChatGPT, Claude and Gemini are the defaults if
  installed. Icons shrink to fit as the dock grows.
- **Draggable dock** — drag it anywhere; it remembers where you
  left it. Drop it in the outer edge zones and it stands vertical,
  like the old side docks; drag it back to the middle and it lies
  horizontal again.
- **Arrowhead paging** — icons shrink first; only when the count
  still cannot fit do ◀ ▶ (or ▲ ▼ standing) appear, paging instead
  of clipping. The arrow at the end of travel dims, and the arrows
  vanish when everything fits — standing vertical, nine apps ride
  in one column.

## Setup on the phone

1. Display over other apps
2. Notification access (lets Perch read the active media session;
   the listener itself is empty on purpose — Perch does not read
   your notifications)
3. Notifications (Android 13+)
4. Start Perch

## Build

Local: `ANDROID_HOME=/path/to/sdk ./build.sh` -> `build/Perch.apk`

GitHub: push to main (artifact "Perch-apk"), or tag `vX.Y.Z` to
publish a release — the version code is derived from the tag, and
the asset is named `Perch-vX.Y.Z.apk`.

Signing: releases are signed with a permanent key, so updates
install in place and your dock, notes, and pill position survive.
The road is four repository secrets — `KEYSTORE_B64`,
`KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASS` — with the key struck on
the phone and its twin sealed in a vault, never pasted in the open.

## License

GPL-3.0. Study it, build it, make it yours.

Developed by Bain Amigo
