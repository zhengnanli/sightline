# How a Nikon Z talks over Wi-Fi

These notes come from the projects in the README, and from tests with a real Z f with firmware 3.01. The ones marked *Z f* were
seen on a real Z f.

## Link

PTP over TCP on port 15740, one connection for commands and one for events. The camera keeps the GUID and the name from the
first packet in its profile, so the app must send the same ones each time. The app answers the probes on the event connection.

## Pairing

A camera on its pairing screen offers few operations: `0x952B` (get the code) and `0x935A` (confirm), but not `0x9201`
(start live view). The app asks for the code until there is data. After `0x935A` with `0x2001` and the OK button on the
camera, it closes the session, waits, and connects again. The sources try several forms of the code. The app looks for
four digits as text, then for four digits in the last bytes, and otherwise asks the user without showing a code.

## Control

- `0x9435` with 1 starts the control by an application.
- *Z f*: the dials own the mode (`0x500E`), shutter, ISO and exposure compensation. A new value gets AccessDenied
  (`0x200F`) until `0x90C2` with 1 takes the dials away. With 0 they come back.
- Codes of two bytes use the standard property operations. Codes of four bytes (`0x0001Dxxx`) use `0x943A` to describe and
  `0x943C` to set.
- Photo and video have separate properties for most settings. The tables are in `nikon/Settings.kt`. The app offers only
  the values that the camera lists.
- The app asks for events with `0x941C`.
- *Z f*: the shutter type is `0xD20D` (0 mechanical, 1 electronic front curtain, 2 auto). The fully electronic shutter is the
  silent mode `0x0001D011` (0 off, 1 on). The app shows both as one setting.

- The automatic ISO is a switch beside the ISO: `0xD054` for photos, `0xD0AD` for videos. `0xD0B5` (4 bytes) has the ISO in use, which
  the camera changes without an event. From OpenCine. *Z f*: works for photos in mode A.
- `0xD1B1` (1 byte with a sign) is the exposure meter in sixths of a stop, and `0xD1B3` is 0 while it is lit. While it is not, the value
  means nothing. From OpenCine and libgphoto2. *Z f*: in mode M it went from -5.7 to +5.7 stops with the light. In mode A, `0xD1B3` is 1 all the time.

## Photos

`0x9207` with `0xFFFFFFFE` and 0 takes a photo. *Z f*: in a continuous release mode it takes as many photos as `0x5018` says
(1 when the camera starts). For a series, the app writes 65535 there, and ends the series with `0x920C`, 0, 0. `0x90C8` answers
Busy (`0x2019`) until the series ends. The live picture goes on meanwhile.

## Live view

`0xD1A4` must be 0 (else its bits give the reason), then `0x9201`, then `0x90C8` until the camera is ready. `0x9428` returns a
header and a JPEG. The numbers of the header are big-endian:

| Byte | Meaning |
|---|---|
| 12 | Length of the JPEG, 4 bytes |
| 16, 18 | Width and height of the area for focus points, 2 bytes each |
| 42 | 2 when in focus |
| 44 | Number of focus boxes |
| 48 | The boxes: width, height, middle x, middle y, 2 bytes each |
| 816 | Remaining time of the recording in ms, 4 bytes |
| 824 to 827 | Sound: peak left, peak right, now left, now right, from 0 to 14 |
| 828 | 1 while it records |
| 840 | Roll in degrees, with 16 bits after the point |

`0xD1A5` (1 byte) is the exposure preview in libgphoto2: with 1, the live picture of photos is as bright as the photo will be. The app turns it on
if it is 0, and off again at the end. *Z f*: does not know it (`0x200A`).

The header has 1024 bytes on newer cameras. With 512 bytes, the app reads only the focus boxes.

*Z f*: `0xD1BD` (2 bytes) magnifies. The value is the width of the part that the camera shows, 0 for all. The list depends on the
size of the live picture (2048, 1024, 512 and 256, or 2560, 1280, 1024 and 640). The part follows the focus point. While it magnifies:

- Bytes 20 and 22 of the header are the width and height of the part, and 24 and 26 its middle.
- `0x9205` still takes places in the whole picture.
- There are no focus boxes, and the camera shows AF-S and single point until it goes back.

## Picture Controls

| Operation | What it does |
|---|---|
| `0x90CC` number, 0 or 1, menu | Reads. 0 gives the values now, 1 the stored ones |
| `0x90CD` number, 0 or 1, menu | Writes. 0 is for a new one in a slot, 1 for other values of the one there |
| `0x90CF` number | 28 bytes. From byte 0, one byte for each value below from 22 on without 23. `0x80` means that it can change, and bit 0 that it has Auto |
| `0x90CE` number, menu | Should empty a slot. *Z f*: always Busy (`0x2019`), with and without live view. Not known: if it works for a Picture Control that is not in use, and if the menu belongs there. The app first sets Standard, then tries it with and without the menu |

The menu is 0 for photos and 1 for video, and each has its own slots. The numbers 201 to 209 are C-1 to C-9. The data has 36
bytes, or 614 with a curve:

| Byte | Meaning |
|---|---|
| 0 | Number of the Picture Control it builds on |
| 2 | Name, 19 letters and a zero |
| 22 | Effect of the creative ones |
| 23 | 1 for the ones of the camera, 0 for custom ones. *Z f*: turned a 0 into 1 for one that builds on Vivid, and left 17 others |
| 24 to 31 | Quick sharp, sharpening, mid-range, clarity, contrast, brightness, saturation, hue. Signed quarters, `0x80` is Auto |
| 32 to 34 | Filter, toning, density of the toning |
| 35 | 1 when a curve of 578 bytes follows, as in record 2 of an .NCP file |

An empty slot has 36 zeros. Files for Flexible Color have the base `0x0310`. Their form in this data is unknown.

The curve has 578 bytes: `49 30`, black and white of the input, black and white of the output, gamma (whole, hundredths), the number
of points, then two bytes for each point (20 at most). From byte 64 on, 257 numbers of 16 bits, big-endian, from 0 to 32767, are the table of the curve.

### Files

`NCP` and a zero, then records: a kind and a length of 32 bits, big-endian, and the data. Four zeros end the file. Record 2 is the curve above.
Old files (`0100`) have the rest in record 1. New files (`0300`, and `0310` with more records) have one record for each value, with `0x80` plus
quarters and a byte 4 for the kind of number:

| Record | Meaning |
|---|---|
| `0x100`, `0x200`, `0x300` | Version, name, base (Standard 1, Vivid `0xC3`, Neutral `0x3C2`, Portrait `0x486`, Landscape `0x4C7`, Flat `0x548`, Monochrome `0x64D`) |
| `0x600` to `0xB00` | Sharpening, clarity, contrast, brightness, saturation, hue |
| `0xC00` to `0xE00` | Filter, toning, density |
| `0x1600` | Mid-range |

### What they do to the picture

Measured on the live picture of a Z f, one scene, against Standard. The numbers are in `nikon/PictureControl.kt`.

- Contrast and brightness bend the tones. +3 of contrast takes 6% of the signal from the shadows (at 20%) and gives 7% to the lights (at 80%). +1.5 of
  brightness gives 8% to the middle.
- Saturation changes the colors by 14% for each step.
- Hue turns the colors by 1.8 degrees for each step. More turns red to orange and blue to purple.
- The filters weigh red, green and blue like this: none 0.21, 0.68, 0.12. Yellow 0.37, 0.64, -0.01. Orange 0.57, 0.41, 0.03. Red 0.83, 0.15, 0.02. Green 0.12, 0.89, -0.02.

## Files

*Z f*: the usual operations for files (`0x1008`, `0x100A`, `0x101B`, `0x90C4`, `0x920F`, `0x9803`) get AccessDenied (`0x200F`) while the
camera is connected this way. Three others work:

| Operation | What it gives |
|---|---|
| `0x9434` storage, format | All files. After 4 bytes and a count of 4 bytes, 16 bytes for each file: handle (4), zero (4), hundredths, seconds, minutes, hour, day, month (1 each), year (2) |
| `0x9421` handle | The size |
| `0x9431` handle, place (low, high), length (low, high) | A part of the file |

The format is 0 for all files, `0x3801` JPEG, `0x3000` NEF, `0x300D` MOV, `0xB982` MP4. The low 14 bits of a handle are the number of
the file, and the next 10 bits the number of the folder. With backup on the second card, each photo is there twice. The two
times can differ by a second.

The camera gives no small pictures, so the app reads those inside the files:

| File | Where the pictures are |
|---|---|
| JPEG | A thumbnail in the EXIF segment, and two larger pictures that the MPF segment points to |
| NEF | A thumbnail in the first directory, and two larger pictures in the sub-directories (`0x014A`) |
| MOV | `moov`, `udta`, `NCDT`: `NCTH` is a thumbnail, `NCVW` a large picture |

`0x100B` with a handle deletes the file. The camera counts each card, so a photo with a backup needs two calls.

The place of the focus is in the maker note of the EXIF part, tag `0xB7`: from byte `0x3E` the width and height of the picture, the
middle x and y, and the width and height of the box, 2 bytes each.

The stars are in the XMP part near the start of the JPEG or NEF (`xmp:Rating`).

## Not clear

- Active D-Lighting (`0xD14E`, `0xD23B`): libgphoto2 has two tables for two generations, in opposite order. The app leaves
  the setting out, because a wrong table would set the wrong strength.
- Whether the stars that somebody gives on the camera arrive in `xmp:Rating` at once. It was read as 0 for photos without stars.
- When the camera goes to standby. The Z f stayed on Wi-Fi for at least nine minutes after the app closed the link, and did not
  connect over Bluetooth in that time.
- Whether other Z cameras know `0x9434`. Without it, the gallery stays empty.

## Location over Bluetooth

The camera takes a location only from a "smart device", over Bluetooth Low Energy. No operation of PTP for it is known. All facts
here come from furble, Zync and nsg, and none was checked with a Z f yet. `nikon/Location.kt` has the messages, and
`LocationService.kt` the way through Android.

The service is `0000de00-3dd4-4255-8d62-6dc7b9bd5561`, and its characteristics have the same end:

| Characteristic | Use |
|---|---|
| 2000 | The handshake: write, and indications for the answers |
| 2002 | The name of the phone |
| 2007 | The location, 41 bytes |
| 2008 | Notification `01 00` when the handshake is done |

**Who calls.** In "Start pairing", the camera advertises the service, without data of the maker. Later it advertises data for the
maker 0x0399: the 4 bytes of the number of the phone that it wants, and a zero. Its address may change, so only the number and the
name count.

**Handshake**, with each connection. A message has 17 bytes: the step, 8 bytes of time, 8 bytes of content.

1. Phone: any time, and its identity (8 bytes that never change, the first one is 1, and the first 4 are the number above).
2. Camera: its own time, and hash(salt + camera time + phone time). The salt is one of 8, and the phone tries all.
3. Phone: its time again, and hash(salt + phone time + camera time).
4. Camera: its serial number. Then `01 00` on 2008, which some cameras send only after the name.

The hash is the last block of Blowfish in CBC mode with a fixed key and start value.

**The first time**, the phone then writes its name and ends the connection. The camera now shows itself in classic Bluetooth under
the same name, with another address, and wants the usual pairing with a number on both screens. Before that it refuses the location.
A later refusal has the status 0x80. Then a new connection with a new handshake helps.

**Location**, little-endian:

| Bytes | |
|---|---|
| 0-1 | 0x007F |
| 2-6 | `N` or `S`, degrees, minutes, hundredths of a minute, ten-thousandths |
| 7-11 | `E` or `W`, and the same |
| 12 | Number of satellites |
| 13-15 | `P` above the sea or `M` below it, and the height in meters |
| 16-23 | UTC: year (2 bytes), month, day, hour, minute, second, hundredths |
| 24 | 1 |
| 25-40 | `WGS-84` and ten zeros |

How long the camera uses a location is not known. The app sends one about once in 8 seconds.
