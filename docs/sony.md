# How a Sony Alpha talks over Wi-Fi

These notes come from the projects in the README. **Nobody has tested the driver with a real Sony yet.** `tools/fake_sony.py` is written from these notes.
The driver also read two lists of properties and one live picture that other projects recorded from an a6700, without an error. The names in
brackets are the cameras of the projects that saw a thing.

## Safety

A wrong command can crash a Sony until somebody takes out its battery. `0x923C` with guessed parameters did it (a6700), and so did a place for a zoom
that does not exist (a6700). So the driver sends only values that the camera lists itself, and only the commands on this page. The camera in software
breaks the link at any other one, so that the tests find it.

## Link

PTP over TCP on port 15740, as with Nikon: one connection for commands and one for events. The camera opens the port only while *PC Remote* is on. With
*Access Authentication* on, it opens only port 22 and wants a login over SSH. The app cannot do that, so the user has to turn it off.

Sony says that some models may drop these commands from 2027 on.

## Start

| Step | Command | Value |
|---|---|---|
| Hello | `0x9201` | 1, 0, 0, then 2, 0, 0 |
| Version | `0x9202` | 300. A camera that refuses it gets 200 |
| Ready | `0x9201` | 3, 0, 0 |
| All properties | `0x9209` | 0 for all, 1 for those that changed |

With version 200, the camera changes aperture, shutter and ISO only in steps. The app shows them there and does not change them.

If `0xD222` says that photos go to the phone (1) or to both (`0x11`), the app writes the value for the card (`0x10`), and brings the old one back at the end.

## Properties

The answer to `0x9209` is a count (8 bytes), then for each property: code (2 bytes), type (2 bytes), writable (1 byte), state (1 byte), the value of the factory, the
value now, form (1 byte). The state is 0 for off, 1 for on and 2 for a value that the camera only shows. Form 1 has the first value, the last
one and the step. Form 2 has two lists on newer cameras, each after its count (2 bytes): the values that the camera takes now, and all that it can have. Older
cameras have one list.

`0x9205` sets a property. The camera answers before it has done so, and the app waits until it reads the new value back. The tables with the values are in
`sony/Settings.kt`.

- While `0xD25A` is 0, the dials of the camera decide. With 1, the phone does. The app writes 0 at the end.
- In mode P, the a6700 takes ISO and exposure compensation from the phone also while the dials decide.
- `0xD1B5` (2 bytes with a sign) is the exposure meter in thousandths of a stop. From sony-alpha-python.
- The codes for file types depend on `0xD287`: 2 and 3 with JPEG, 4 and 5 with HEIF (a6700).

## Live view

The camera has the live picture all the time. `0x1008` with the handle `0xFFFFC002` comes once before the first picture, and `0x1009` gives a picture. `0x2009` and
`0x200F` mean that there is none yet. The answer starts with four numbers of 4 bytes: place and size of the JPEG, place and size of the facts.

The facts start with a version. From byte `0x28` on come four blocks: unknown, focus, faces, tracking. Each has the width and the height of its grid (4 bytes each), a
count (2 bytes), 6 empty bytes, and 24 bytes for each frame: kind, state (2 is in focus), 4 empty bytes, x and y of the middle, height, width.

`0xD254` magnifies. Its high 4 bytes are ten times the ratio, and the low ones the middle of the part on a grid of 640 by 480. `0xFFFFFFFF` there leaves the middle as it is, and
alone it shows all again. The a6700 magnifies 6.1 and 12.1 times.

## Photos and video

`0x9207` presses the buttons. 2 is down, and 1 is up.

| Code | What it does |
|---|---|
| `0xD2C1` | Half press. `0xD213` then says 2 or 6 for focus, and 3 or 7 for none |
| `0xD2C2` | Full press. Without focus, the camera takes no photo and does not say so. The app then says it |
| `0xD2C8` | Starts and ends a video with down and up (a6700). On others it records while the button is down (FX3). The app tries the first way, then the second |
| `0xD2DC` | Moves a spot or a zone on the grid of 640 by 480 |
| `0xD2E4` | A touch on the same grid, for the other AF areas, while `0xD284` is 1. The camera then follows what is there |

The event `0xC206` says that the camera took a photo. `0xD21D` is 1 while it records.

## Files

Newer cameras list their files at any time:

| Command | Parameters | Answer |
|---|---|---|
| `0x923B` | Card (1 or 2) | A count, then a time for each photo. The app stops here if the count is 0, because the next command then gets no answer |
| `0x923C` | Time (8 bytes), 100, card, 0 | Up to 100 photos after this time. A RAW and a JPEG are two files of one photo |
| `0x923D` | Photo, card and file, place (8 bytes), size | A part of a file. The highest bit of the size marks the last part |
| `0x923E` | Photo, card and file, 1 | The thumbnail |
| `0x9250` | Photo, card | Deletes a photo with all its files |

So the app deletes the RAW and the JPEG of a photo only together.

Other cameras show their files only after `0x9212` with 2, 1, 0. Their screen is then locked, and the live picture stops. The app uses the standard commands to list the files
and `0x9211` to read them. It leaves this mode with 2, 0, 1 five seconds after the last file. With the switch for photos with
stars on, the live picture therefore stops for a moment when the app looks for them.

The focus point of a photo is in the notes of Sony, tag `0x2027`: width, height, x, y. Tag `0x2037` has the size of the frame.

## Not there

The level, the sound, S-Log and picture profiles as settings, brackets, a preview for HEIF, the location, and recipes in the camera.
