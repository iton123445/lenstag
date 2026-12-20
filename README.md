# LensTag: laser tag with your phone camera

LensTag is an Android game that turns your phone into a laser-tag blaster. Aim the camera's crosshair at another player and pull the trigger. The phone detects the person's body, reads the color of their shirt to work out who they are, and takes health off them. No guns, no lasers: just phones and colored shirts.

## Install it on your phone

1. On your Android phone, open this repository's **Releases** page (on the repo's main page, in the right-hand column).
2. Download **LensTag.apk** from the newest release.
3. Open the downloaded file and tap **Install**. Android may ask you to allow installing apps from your browser first: allow it, then go back and install.

A new build is made automatically every time the code changes. To update, install the newer APK over the old one.

## How to play

1. Every player wears a **plain shirt or vest in a strong color**, a different color for each player (red, orange, yellow, green, cyan, blue, purple or pink). Cheap colored sports bibs work great.
2. Open LensTag, type your name, tap your shirt color and choose a weapon.
3. Choose how to connect (everyone in the match must choose the same option and room code):

   | Option | When to use it |
   |---|---|
   | **Practice** | Alone: try aiming and check that the app reads your friends' shirt colors. |
   | **Same Wi-Fi / hotspot (LAN)** | Everyone is on the same Wi-Fi, or on one player's phone hotspot. Fastest. |
   | **Bluetooth / Nearby** | No Wi-Fi and no internet: phones link directly over Bluetooth and Wi-Fi Direct. Best for 2 to 4 players close together. |
   | **Internet** | Mobile data or any Wi-Fi. Pick an unusual room code, because the free message server is public. |

4. Tap **START**, hold the phone sideways and play.

**Controls:** the **FIRE** button, the phone's **volume buttons**, or a cheap **Bluetooth selfie remote** all pull the trigger. **RELOAD** reloads and **SWAP** switches between pistol and rifle.

**Rules:**
- Everyone has **100 health**.
- **Pistol:** 25 damage, 10 rounds, one shot per tap.
- **Rifle:** 12 damage, 30 rounds, keeps firing while you hold the trigger.
- At 0 health you're **tagged** and come back after **10 seconds**, with 3 seconds of spawn protection.
- The first player to **10 tags** wins.

## Tips for reliable hits

- The person's **shoulders and chest** must be in view, so the app can read the shirt color. A label above the person shows what the app sees.
- Plain, bright shirts work best. Avoid black, white, grey and busy patterns. Play in good light.
- The app tracks one person at a time (whoever is most visible), so aim at people one at a time.
- Gun-shaped phone holders for AR games make aiming much more fun.

## Play safely

Only play with people who know they're in the game, in a private space such as a yard or a booked hall. Don't point phones or phone holders that look like weapons at strangers or in public places.

## How it works (for developers)

- `core/`: the game rules in plain Kotlin, with unit tests. Covers health, respawns, weapons, shirt-color matching and network messages. Run the tests with `./gradlew :core:test` (they also run without the Android SDK: `./gradlew -PcoreOnly :core:test`).
- `app/`: the Android app.
  - **Camera and body detection:** CameraX and ML Kit pose detection run on the phone, offline.
  - **Who was hit:** the color of the torso between the shoulders and hips is matched to the colors of the players in the match.
  - **Fairness:** each phone owns its own health. A shooter sends "I hit Blue"; the victim's phone applies the damage and announces when it's tagged. This needs no central server.
  - **Connections:** UDP broadcast for LAN, Google Nearby Connections for Bluetooth, and a public MQTT broker for internet play.
- `.github/workflows/build.yml`: GitHub Actions tests the code, builds the APK and publishes it to Releases on every push to `main`.

`app/debug.keystore` is a throwaway signing key, kept in the repository so that each new build installs over the previous one. Use your own private key if you ever publish to the Play Store.
