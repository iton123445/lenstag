<p align="center">
  <img src="docs/logo.svg" alt="LensTag logo" width="160" height="160">
</p>

<h1 align="center">LensTag</h1>
<p align="center"><b>Laser tag with your phone camera</b></p>

LensTag is an Android game that turns your phone into a laser-tag blaster. Aim the camera's crosshair at another player and pull the trigger. The phone detects the person's body, recognises their outfit to work out who they are, and takes health off them. No guns, no lasers: just phones and the clothes you're wearing.

## Install it on your phone

1. On your Android phone, open this repository's **Releases** page (on the repo's main page, in the right-hand column).
2. Download **LensTag.apk** from the newest release.
3. Open the downloaded file and tap **Install**. Android may ask you to allow installing apps from your browser first: allow it, then go back and install.

A new build is made automatically every time the code changes. **Updating is built in:** when a newer build exists, a green **Update available** button appears at the top of the app's start screen. Tap it, and the first time allow LensTag to install apps when Android asks. It downloads the new version and opens the installer. Your name and outfit scan are kept. (Builds 1 and 2 don't have the button yet, so install build 3 or later from Releases once by hand.)

## How to play

1. Open LensTag, type your name and tap **Scan my outfit**. Hold the phone out at arm's length so your shoulders and chest are in view and keep still for a moment (or tap *Flip camera* and let a friend scan you). Any clothes work, including black, white, grey and two-tone tops, but **players must look different from each other**. If two outfits are too alike, the game warns you.
2. Choose a weapon. Rescan whenever you change clothes.
3. Choose how to connect (everyone in the match must choose the same option and room code):

   | Option | When to use it |
   |---|---|
   | **Practice** | Alone: try aiming. Point it at yourself in a mirror, or at a friend, to see how closely the outfit it reads matches your scan. |
   | **Same Wi-Fi / hotspot (LAN)** | Everyone is on the same Wi-Fi, or on one player's phone hotspot. Fastest. |
   | **Bluetooth / Nearby** | No Wi-Fi and no internet: phones link directly over Bluetooth and Wi-Fi Direct. Best for 2 to 4 players close together. |
   | **Internet** | Mobile data or any Wi-Fi. Pick an unusual room code, because the free message server is public. |

4. Tap **START**, hold the phone sideways and play.

**Controls:** the **FIRE** button, the phone's **volume buttons**, or a cheap **Bluetooth selfie remote** all pull the trigger. **RELOAD** reloads and **SWAP** switches between pistol and rifle.

**Rules:**
- Everyone has **100 health** by default.
- **Pistol:** 25 damage, 10 rounds, one shot per tap.
- **Rifle:** 10 damage, 30 rounds, about 6 shots a second, keeps firing while you hold the trigger.
- **Shotgun:** up to 50 damage when the target fills your screen, down to 15 from far away. 6 shells.
- **Sniper:** 80 damage when scoped (half without), so a scoped headshot is an instant kill. 5 rounds, slow to fire.
- **SCOPE** zooms the camera and aims down the sights; the sniper shows a full scope view.
- **Kill streaks:** Double Kill, Triple Kill, Rampage, Unstoppable, Legendary. From 3 kills in a row you're **ON FIRE**: +25% damage for 10 seconds.
- **Hit direction:** a red arrow round the crosshair points to where the shot came from (uses the phone's compass).
- Aim at the **head** (it lights up yellow) for a **headshot**: double damage.
- **Health regenerates:** after 5 seconds without being hit you heal 10 HP per second.
- At 0 health **you die** and respawn after **10 seconds** with full health and ammo, plus 3 seconds of spawn protection.
- **Match rules** in the lobby: kills to win (5, 10 or 20), respawn time (5, 10 or 15 s) and health (100, 150 or 200). The room plays by the rules of whoever opened it first; everyone sees them when they join.
- **Teams (Red vs Blue):** pick a team in the lobby. Teammates show as TEAMMATE with a green crosshair and can't hurt each other. Every kill adds to your team's score at the top of the screen, and the a team needs half as many kills again as a single player (**15** with the default 10). Pick Free-for-all to play every player for themselves.
- In free-for-all, the first player to **10 kills** wins: the winner gets a **VICTORY** screen with confetti and a fanfare, everyone else sees who won. Anyone can tap **PLAY AGAIN** to start a new match for the whole room: scores go back to 0 and everyone gets full health.
- A kill feed at the top shows who eliminated whom, who respawned, joined or left. Your own kills pop up as **ENEMY DOWN**.

## Tips for reliable hits

- The person's **shoulders and chest** must be in view, so the app can read their outfit. A label above the person shows who the app thinks it is.
- Outfits that clearly differ work best (for example red vs black vs white vs blue). Scan in the same kind of light you'll play in.
- The app tracks one person at a time (whoever is most visible), so aim at people one at a time.
- Gun-shaped phone holders for AR games make aiming much more fun.

## Play safely

Only play with people who know they're in the game, in a private space such as a yard or a booked hall. Don't point phones or phone holders that look like weapons at strangers or in public places.

## How it works (for developers)

- `core/`: the game rules in plain Kotlin, with unit tests. Covers health, respawns, weapons, outfit fingerprints and network messages. Run the tests with `./gradlew :core:test` (they also run without the Android SDK: `./gradlew -PcoreOnly :core:test`).
- `app/`: the Android app.
  - **Camera and body detection:** CameraX and ML Kit pose detection run on the phone, offline.
  - **Who was hit:** each player scans their own outfit, a color histogram of the upper and lower chest that includes black, grey and white. Phones share these scans. A shot compares the outfit under the crosshair with every scan, and only counts a hit when one player is clearly the closest.
  - **Fairness:** each phone owns its own health. A shooter sends "I hit Blue"; the victim's phone applies the damage and announces when it dies. This needs no central server.
  - **Connections:** UDP broadcast for LAN, Google Nearby Connections for Bluetooth, and a public MQTT broker for internet play.
- `tools/weapon-render/`: draws the first-person guns and hands in 3D with three.js and saves them as `app/src/main/assets/weapons/*.webp`, plus `weapons.json` with each muzzle's position. To change the art, run `npm install` and then `node render.mjs` there (it uses Playwright's Chromium).
- `.github/workflows/build.yml`: GitHub Actions tests the code, builds the APK and publishes it to Releases on every push to `main`.

`app/debug.keystore` is a throwaway signing key, kept in the repository so that each new build installs over the previous one. Use your own private key if you ever publish to the Play Store.
