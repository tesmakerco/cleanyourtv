# TV home screen

A home screen for Android TV and Google TV. The sky follows your real sun and weather, what you were watching is right
there, and it can turn the lights off so you don't have to get up.

It's built on the [CleanYourTV](https://github.com/Gathin23/cleanyourtv) launcher by Gathin and its contributors, with a
lot more piled on top. If you want the simple launcher, or help clearing the ads and junk off your TV, go there. This
is a separate copy, so please don't send problems with this one to them.

What's in it:

- **Home** with a layered countryside behind it that follows the sun and the weather, a big glass clock, and Plex's
  Continue watching as a deck of posters.
- **Discover**: search, trending and upcoming titles from Seerr, with what is already in Plex marked. Title pages
  with cast, seasons, trailers that play in the launcher, requests, and how far a download has got.
- **Lights**: a house in 3D whose rooms light up as the real ones do, through Home Assistant.
- **An idle screen** with artwork from your own library.

Each part is optional. Without Plex, Seerr or Home Assistant the rest still works.

It runs on Android 8 and up. The swaying wheat needs Android 10; on an older TV the field stays still.

I've only used it on one TCL Google TV and an emulator. If something breaks, write to hello@tesmakerco.com.

## Build

You need a JDK (17 or 21) and the Android SDK (platform 34).

```bash
export JAVA_HOME=/path/to/jdk ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The app is `app/build/outputs/apk/debug/app-debug.apk`. Before building, set these in
[`app/src/main/res/values/config.xml`](app/src/main/res/values/config.xml):

| Setting | What |
| --- | --- |
| `plex_url` | Your Plex server, such as `http://192.168.1.10:32400`. Empty: no Plex rows. |
| `latitude`, `longitude` | Where the TV is, for sunrise, sunset and the weather (Open-Meteo, no account). Empty: fixed times and no weather. |
| `dock_apps` | The apps in the bottom row, in order. |

## Install

Switch on developer options and network debugging on the TV. It has the same package name as the original launcher
(`com.gathin.tvhome`), so it replaces that one if it was signed with the same key.

```bash
adb connect TV-ADDRESS:5555
adb -s TV-ADDRESS:5555 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s TV-ADDRESS:5555 shell cmd package set-home-activity com.gathin.tvhome/.MainActivity
```

Do not disable the TV's own launcher until this one works for you. The guides in
[CleanYourTV](https://github.com/Gathin23/cleanyourtv) say how to do that, and how to go back.

## Connect your servers

An address may be plain `http` only on a home network or a Tailscale network, and needs its port. Anything else must
be `https` with a name. Keys and tokens stay in the app's private storage on the TV.

- **Seerr:** open Discover and type the address and an API key. A key from an admin account means that Request on
  the TV is approved at once. Make a Seerr user named `TV` to keep the TV's requests apart.
- **Home Assistant:** open Lights and type the address and a long-lived access token.
  - A light finds its room by a word in its area, name or id: living, kitchen, dining, bedroom, bathroom, office,
    laundry or porch.
  - The buttons under the house start `script.all_auto`, `script.movie`, `script.cozy`, `script.goodnight` and
    `script.night_light`. Make the ones you want.
  - Auto on a light uses `input_boolean.<room>_light_auto`, if there is one. It only switches that on; what
    happens then is up to your automations.
  - All on and All off cover the living room, kitchen and dining lights, and leave the other rooms alone.
- **Plex:** there is no screen for the token yet. With a debug build, put
  [your token](https://support.plex.tv/articles/204059436-finding-an-authentication-token-x-plex-token/) in a file
  `tv_plex.xml` on your computer:

  ```xml
  <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
  <map><string name="token">YOUR-TOKEN</string></map>
  ```

  Then stop the launcher, copy the file in, and delete your copy:

  ```bash
  adb -s TV-ADDRESS:5555 shell am force-stop com.gathin.tvhome
  adb -s TV-ADDRESS:5555 shell "run-as com.gathin.tvhome sh -c 'mkdir -p shared_prefs && cat > shared_prefs/tv_plex.xml'" < tv_plex.xml
  ```

## The house on the Lights page

It is a made-up house. To draw your own, change `tools/house/example-house.py` and `tools/house/lights.json`, then:

```bash
cd tools/house && python3 example-house.py && python3 make-house.py    # needs g++ and ImageMagick; --draft is quick
```

Think before you publish a picture of your real floor plan.

## Links from other apps

`tvhome://title/movie/<tmdb id>` and `tvhome://title/tv/<tmdb id>` open that title's page. Nothing plays and nothing
is requested until somebody presses the button. A link in any other shape is ignored.

## Credits

- The launcher underneath: [CleanYourTV](https://github.com/Gathin23/cleanyourtv), MIT. Its notice is kept in [`LICENSE`](LICENSE).
- The glass clock, the choice of scene and the weather follow [Couch TV](https://github.com/Seagey/couch-tv), MIT.
  Its notice and the story of the pictures are in `app/src/main/assets/scenes/NOTICE.txt` and
  `app/src/main/assets/layers/NOTICE.txt`.
- The Outfit typeface, SIL Open Font License, see [`FONT-LICENSE-OFL.txt`](FONT-LICENSE-OFL.txt).
