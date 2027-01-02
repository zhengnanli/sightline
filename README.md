# Sightline

**Turn your phone into a field monitor, remote control and color lab for your Nikon Z, Canon EOS or Sony Alpha.** One app shows the live picture with
the tools of a cinema monitor, changes the settings of the camera, brings the photos home, and shows you a new look before you
send it to the camera. In five languages, dark or light. No account and no ads.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/hero-dark.webp">
  <img alt="The live picture in N-Log with a LUT, a waveform, frame lines, the level, the sound and the exposure meter" src="docs/hero-light.webp">
</picture>

- **See what you shoot.** LUTs, false color, zebra, focus peaking, waveform, RGB parade and histogram run on the graphics chip
  of the phone.
- **Get the exposure right.** A meter shows how many stops the picture is too bright or too dark, and how much of it is black or clipped. The live picture
  follows while you turn a dial.
- **Try a look before you use it.** 30 recipes for Picture Controls come with the app. The left half shows the original, the right
  half the simulation, on the live picture or on a photo.
- **Know that it is sharp.** Magnify the live picture at the focus point, or open a photo at 100% where the camera focused.
- **Keep the phone in your pocket.** The app stops the live picture when nobody looks, to save both batteries.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screens-dark.webp">
  <img alt="Four screens: recipes, quick settings with peaking, the gallery by day, and a focus check" src="docs/screens-light.webp">
</picture>

## Three brands, one app

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/brands-dark.webp">
  <img alt="The same page with a Nikon Z f, a Canon EOS and a Sony Alpha" src="docs/brands-light.webp">
</picture>

The app finds out which camera it talks to, and uses the words of that brand. It offers only what the camera lists.

| | Nikon Z | Canon EOS | Sony Alpha |
|---|---|---|---|
| Live picture with all monitor tools | Yes | Yes | Yes |
| Settings, photos, series and video | Yes | Yes | Yes |
| Exposure meter of the camera | Yes | Yes | Yes |
| Focus with a tap | Yes | Yes | Yes |
| Magnifier | 3, 6 and 12 times (Z f) | 5 and 10 times | As the camera offers: 6.1 and 12.1 times on an a6700 |
| Gallery, focus check, copies of rated photos | Yes | Yes | Yes. A RAW and its JPEG can only be deleted together |
| Level and sound | Yes | No | No |
| The ISO that the camera chose | Yes | No | No |
| Recipes in the camera, values of the look | Yes | No | No |
| Location for photos | Over Bluetooth, from Android | No | No |
| Tested with a real camera | Z f | Not yet | Not yet |

**Do you have a Canon or a Sony?** The app has not been tested with a real one yet. [Tell us](../../issues) what works and what does not.

## Light and dark, in five languages

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/pages-dark.webp">
  <img alt="Five pages: Connect in English, Recipes in Chinese, Control in Spanish, the gallery in Norwegian and the settings in Dutch" src="docs/pages-light.webp">
</picture>

The app follows the phone, or you choose both under Settings. The photos, the editor and the controls on the live picture stay dark, because brightness
beside a picture changes how the eye sees it. The texts are in plain files, so [you can correct one or add a language](docs/languages.md).

## Recipes

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/recipes-dark.jpg">
  <img alt="30 recipes, each with the original on the left and the simulation on the right" src="docs/recipes-light.jpg">
</picture>

Nikon Imaging Cloud sends looks to the camera through Nikon's servers. Sightline does it directly over Wi-Fi:

1. Open **Recipes** and choose one. The phone simulates it on the live picture as you move the camera, or on one of five photos.
2. Tap **Try on the camera** and choose one of the nine custom slots, C-1 to C-9. Now the camera makes the look itself.
3. Tap **Keep it**, or **Put the old one back**. The phone keeps a copy of each recipe that a new one replaced.

*Japanese light* is a set of nine, most of them for bright, soft pictures: lifted shadows, low contrast and clear colors. *Color* and *Black and
white* have 21 more. The app also opens .NP3 and .NCP files from the internet, for example from
[nikonpc.com](https://nikonpc.com), and shares your own recipes as .NP3 files.

**Add yours to the collection:** it has [a place of its own](https://github.com/zhengnanli/sightline-recipes), and all you need is a browser. After your
recipe is in, all users get it with **Look for new recipes**.

The simulation uses measurements of the live picture of a Z f. For the five color Picture Controls, contrast, brightness, saturation and hue,
it differs from the camera by 0.6 to 2.9 levels of 255 on average, in one scene. Sharpening and clarity are not simulated, and own curves were not
compared.

## All features

| Feature | What it does |
|---|---|
| **View** | Live picture with LUT (.cube files too), false color, zebra, peaking, waveform, RGB parade, histogram, grid, frame lines, and on a Nikon the level and the sound. Tap to focus. The exposure meter is there while the camera meters, which a Z f does in mode M. It goes from −3 to +3 stops, and beside it is how much of the picture is black or clipped. A switch in the settings turns it off. Drag the scope and the other small windows to where you want them |
| **Shoot** | Photo and video. In a continuous release mode, the camera takes photos for as long as the button is down. A self-timer waits 2, 5 or 10 seconds. The ring around the button counts it down, and then the time of an exposure of a second or more |
| **Control** | All settings that the camera offers now, for photo or video, with the shutter type. Each value on the picture opens a dial or a menu that the picture shines through. While you turn the dial for shutter, aperture, ISO or exposure compensation, the live picture shows the new exposure. *Auto* is the first value of the ISO dial, and a Nikon also tells which ISO it chose |
| **Picture Controls** | On a Nikon: sharpening, contrast, saturation and the other values, changed on the live picture. Reset takes all changes back |
| **Recipes** | Try one on the live picture or on a photo, put it into a slot of the camera, or share it as a file. *Adjust* changes its values while the picture follows, and saves your version. Delete what you do not need, on the phone and on the camera |
| **Focus** | Magnifies 3, 6 and 12 times on the Z f, 5 and 10 times on a Canon, and as often as the camera offers on a Sony. The focus check opens a photo at 100% with a box around the focus point |
| **Gallery** | The cards by day. Copy a day, a selection or one file to the phone. Delete files on the camera after a question |
| **Editor** | Exposure, contrast, highlights, shadows, warmth, color, straighten, crop and turn. It saves a new file in full size with the camera data |
| **Connect** | Finds cameras in the network, pairs, and connects again when the link breaks. One switch copies all photos that you give stars on the camera |
| **Location** | The phone sends its place to a Nikon over Bluetooth while you do not use the app (Android, see below) |
| **Power** | Without a touch for two minutes, the live picture stops, and the app asks the camera nothing |
| **Language** | English, Chinese, Spanish, Norwegian and Dutch, with the words of the camera menus |
| **Look of the app** | Dark, light, or like the phone. *Night, all in red* shows all pages and pictures in dark red, so that your eyes stay used to the dark under the stars |
| **About** | The version and the commit under Settings, for a report |

## State

Sightline is young. It works with one real camera, a Z f with firmware 3.01, and one phone, a OnePlus 8.

| Status | What |
|---|---|
| Works with the Z f | Pairing, live view, settings, single photos and series, video, gallery, copy, delete, editor, magnifier, focus check, values of a Picture Control, simulated recipes on the live picture, exposure meter, automatic ISO |
| Tested in parts | The Z f took the first 18 recipes into a slot and gave them back with the same values and curves. The twelve newer ones have not been in a camera yet. The way there through the screens of the app was tested only with a camera in software |
| Tested only with a camera in software | Copying rated photos automatically, the location, the exposure on the live picture while a dial turns, the countdown of a long exposure, deleting a recipe on the camera |
| Canon, Sony | Written from the notes of other projects, and tested only with cameras in software. No real Canon or Sony has seen it yet. For Sony, the app also reads what other projects recorded from an a6700 |
| Tested only on a computer | The languages other than English. The translations still need a look by people who speak these languages |
| Not tested | The hotspot of the phone, HEIF, MP4 and N-RAW files, a shared .NP3 file on the card of a camera, other Nikon Z cameras |
| iPhone | Tested in a simulated iPhone with the camera in software: the live picture, leaving the app and coming back, copying a photo, the gallery of the phone and the editor. Not tested with a real camera |
| Does not work | The location with the Z f, which did not connect over Bluetooth in the nine minutes after the app let it go. Flexible Color recipes over Wi-Fi, because their form there is unknown. The camera loads them only from a card |

Not there: recipes in the slots of a Canon or a Sony, USB, Active D-Lighting, two cameras at a time.

## Get it

Download the app from the [latest release](../../releases/latest). The APK is for Android 13 or later. The IPA is for an iPhone or iPad with iOS 16.4 or
later. It has no signature, so the tool that installs it, for example [AltStore](https://altstore.io), signs it with your Apple Account.

When you copy the first file to an iPhone, allow full access to your photos. With *Add photos only*, the app copies files, but it cannot show them again.

To build the APK, you need a JDK 21 and the Android SDK:

    git clone https://github.com/zhengnanli/sightline
    cd sightline
    ./gradlew :androidApp:assembleRelease     # androidApp/build/outputs/apk/release

GitHub also builds an APK for each push. Open the latest run under [Actions](../../actions) and download *Sightline-apk*. Its key is not the key of the
releases, so Android does not install one over the other. The IPA needs a Mac, and GitHub has one: `gh workflow run build.yml` makes *Sightline-ipa*.

### Connect a Z f

1. Put the phone and the camera in one network, or turn on the hotspot of the phone.
2. On the camera: Network menu, Connect to computer, Network settings, Create profile. Choose the network.
3. In the same menu, set Connection type to Camera control.
4. In the app, tap Find cameras and choose the camera. Compare the code, and press OK on the camera.

The dials of the Z f decide mode, shutter, ISO and exposure compensation. The app offers to take them over when you change
one of these. While it has them, the dials do nothing. They come back when you turn this off or disconnect.

Outdoors, the hotspot of the phone is the network, and no internet is needed. Make a second profile on the camera for it. The
camera has a new address there, so tap Find cameras if the saved one does not answer.

### Connect a Canon

1. On the camera, open the Wi-Fi or Bluetooth menu, choose Connect to smartphone, then Add a device to connect to. Skip the QR code. The words differ
   between cameras.
2. Join the Wi-Fi of the camera with the phone. The camera can also join the network or the hotspot that the phone is in.
3. In the app, tap Find cameras and choose the camera. Press OK on the camera when it asks about the phone.

### Connect a Sony

1. On the camera, open the Network menu, Wi-Fi, Access Point Set., and join the network or the hotspot that the phone is in.
2. In the same menu, open Cnct./PC Remote, PC Remote Function, and turn PC Remote on.
3. In Network Option, turn Access Authentication off. With it, the camera wants a login that the app cannot do. The words differ between cameras.
4. In the app, tap Find cameras and choose the camera.

The dials of a Sony decide until the phone takes them, as on the Z f.

### Location for photos

1. In the app, open Connect and turn on Location for photos.
2. On the camera: Network menu, Connect to smart device, Pairing (Bluetooth), Start pairing.
3. In the app, tap Pair with a camera. Compare the number on both screens, and confirm it on both.

The camera talks to one device at a time, so the location pauses while the app uses the camera. Others report that the same protocol works
with the Z50 II, Z7 II and Z8. With the Z f it did not work yet (see State).

## For developers

Kotlin and Compose Multiplatform: one code for Android, the iPhone and a window on a computer.

    ./gradlew jvmTest                         # needs python3 with numpy and pillow. Screenshots in shared/build/screens
    ./gradlew :shared:run                     # the app in a window on a computer

No camera at hand? `tools/fake_zf.py` is a Z f in software, `tools/fake_eos.py` a Canon, and `tools/fake_sony.py` a Sony. They answer as
[docs/nikon.md](docs/nikon.md), [docs/canon.md](docs/canon.md) and [docs/sony.md](docs/sony.md) say, and the tests run the whole app against them. For the iPhone, on a Mac: `cd iosApp && xcodegen generate`,
then open the project in Xcode. Its test walks through the app in a simulated iPhone while `tools/fake_zf.py --photo` runs, and
`gh workflow run build.yml` does the same on GitHub. If a camera refuses something, the app writes the command and the answer to the log:
`adb logcat -s System.out`.

The texts are in `.po` files, one for each language. [docs/languages.md](docs/languages.md) tells how to correct one, how to add a language, and how to write a
text in the code.

The app brings a copy of the [recipe collection](https://github.com/zhengnanli/sightline-recipes), for phones without internet. Before a release, bring the
copy up to date:

    cp ../sightline-recipes/recipes/* shared/src/commonMain/composeResources/files/recipes/
    python3 tools/languages.py                # adds the new lines about the recipes to the texts

Each brand is a module of its own. It sees only `camera`, and neither the app nor another brand:

| Module | What it knows |
|---|---|
| `camera` | No brand. The protocol PTP and its form over TCP (`ptp`), and what all drivers share (`camera`): the interfaces `Camera` and `Brand`, the settings with their names, the loop for the live picture, the button, the dials, the list of files, and the previews inside of photos |
| `brands/nikon`, `brands/canon`, `brands/sony` | What is special about one brand: its commands, its values, and its notes in the files |
| `shared` | The app: LUTs, the shader, the scopes and the simulation of recipes (`picture`), the screens (`ui`), and what the app does by itself (`Model.kt`) |

**Add a brand:** make a module under `brands` with a `Brand`, and with a driver on top of `PtpCamera`. Then add it to `settings.gradle.kts`, to
`shared/build.gradle.kts` and to `Brands.kt`. `Brands.kt` is the only file of the app that names the brands, except for `LocationService` on Android, which speaks the
Bluetooth of Nikon. A test checks this. A camera with another protocol needs its own link.

## Sources

The code is new. The facts about the protocol come from [OpenZCine](https://github.com/erik-sutton95/OpenZCine) and
[OpenCine](https://github.com/erik-sutton95/OpenCine) (Apache 2.0),
[zf-capture-one-helper](https://github.com/open-nikonz/zf-capture-one-helper) (Apache 2.0),
[Zync](https://github.com/sa1to-asuka/Zync) (MIT),
[nikon-flexible-color-picture-control](https://github.com/ssssota/nikon-flexible-color-picture-control) (MIT),
[Nikon-Picture-Control-NCP-Analysis](https://github.com/Pinksert/Nikon-Picture-Control-NCP-Analysis) and
[nikon-pc](https://github.com/tvgenious89/nikon-pc) for the recipe files,
[notes about the D750](https://github.com/ThomasHMD/retro-ingenierie-boitiers) for the Picture Controls, [furble](https://github.com/gkoh/furble) (MIT), the notes of
[nsg](https://github.com/hurui200320/nsg) about the location, [libgphoto2](https://github.com/gphoto/libgphoto2) (LGPL), and Nikon's
specification of N-Log.

For Canon: libgphoto2, [openeos-android](https://github.com/ghpu/openeos-android), [rivet](https://github.com/sequelcore/rivet) (MIT),
[canon-eos-wifi-keepalive](https://github.com/LuckyNoS7evin/canon-eos-wifi-keepalive) (MIT),
[notes about CR3 files](https://github.com/lclevy/canon_cr3), and [ExifTool](https://exiftool.org).

For Sony: libgphoto2, ExifTool, [alpha2go](https://github.com/Knallli/alpha2go) (Apache 2.0),
[simple-camera-remote](https://github.com/MarecekW/simple-camera-remote) (MIT),
[companion-module-sony-ptpip](https://github.com/d0m1n1c/companion-module-sony-ptpip) (MIT),
[alphawire](https://github.com/watsonmw/alphawire) (MIT), [sony-alpha-python](https://github.com/jakkuh/sony-alpha-python), and [sony-pm-alt](https://github.com/falk0069/sony-pm-alt).

The font of the aperture has the *f* of [Libre Caslon Text](https://github.com/thundernixon/Libre-Caslon) and the digits of
[Routed Gothic](https://github.com/dse/routed-gothic), with changes. It is under the [SIL Open Font License](https://openfontlicense.org), as they are.

The photos in the app and on this page are from [NASA](https://images.nasa.gov) and in the public domain: wildlife and a sunset at Kennedy Space Center.
The software camera made the screens on this page. NASA, Nikon, Canon and Sony have no part in this app. Nikon, Z f and N-Log are names of Nikon. Canon and EOS are names of Canon. Sony and Alpha are names of Sony.

[MIT license](LICENSE)
