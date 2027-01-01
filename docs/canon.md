# How a Canon EOS talks over Wi-Fi

These notes come from the projects in the README. **Nobody has tested the driver with a real Canon yet.** `tools/fake_eos.py` is written from
these notes. The names in brackets are the cameras of the projects that saw a thing.

## Link

PTP over TCP on port 15740, as with Nikon: one connection for commands and one for events. The camera asks its user about a new phone and
answers the first packet only after OK, so the app waits a minute for it. Nothing useful comes on the event connection. The app asks for the events.

## Start

| Step | Command | Value |
|---|---|---|
| Control by the app | `0x9114` | `0x15` as the app of Canon on a phone, or 1 as the program for a computer |
| Events | `0x9115` | 2 after `0x15`, 1 after 1 |
| All values | `0x9116`, again and again until the answer is empty | |

The app tries `0x15` first. A camera that refuses it gets 1. After this, `GetDeviceInfo` lists more commands. `0x9114` with 0 ends the control.
`0x911D` each 20 seconds keeps the camera on.

If `0xD11C` says that photos go to the link (4), the app writes the value for the card (2), so that no photo gets lost.

## Events

The answer to `0x9116` is a list of records: size (4 bytes), code (4 bytes), data. A record of 8 bytes is the last.

| Code | Data |
|---|---|
| `0xC189` | A property has a new value: property, value |
| `0xC18A` | The values that the camera takes now: property, 3, count, values |
| `0xC181`, `0xC1A7`, `0xC1B6` | A new file |
| `0xC1A5` | Facts from the screen of the camera: length (4 bytes), a bit for each fact (2), 2 bytes, then the facts |

`0x9110` sets a property. Its data is the size (4 bytes), the property (4 bytes) and the value (4 bytes). Busy (`0x2019`) and not ready (`0xA102`) are
normal answers, so the app tries again up to 12 times. The tables with the values are in `canon/Settings.kt`. The app offers only the values that the
camera lists.

- Aperture, shutter and ISO go up by 8 for each stop. 3 and 5 are the thirds, and 4 is the half.
- The image format is one or two groups of four numbers.
- On a camera with a dial for the mode, `0x9088` with 1 takes the dial away, and with 0 it comes back.
- `0x913D` chooses the facts of `0xC1A5` by their bits. `0x40` is the exposure meter: its third byte has a sign and counts in tenths of a stop.
  The length of the facts before it depends on the camera, so the app asks for this one alone. From libgphoto2.
- For a value that the camera meters itself, the app shows *Auto*.

## Live view

1. As a phone: `0xD136` to 1, then `0x9127` for `0xD1A6`, `0xD169`, `0xD16A`, `0xD16B` and `0xD1AF`, then `0xD136` to 0 (6D Mark II).
2. `0xD1B1` to 1 if it is 0. If it stays 0, the next step breaks the link.
3. `0xD1B0` says where the picture goes. The bits add up: 1 is the screen of the camera, 2 a computer, 8 a phone.
4. `0x9153` with `0x200000`, 1, 0 gives a picture. `0xA102` means that there is none yet.

The app starts with the bit that belongs to the start. If no picture comes for 5 seconds, it tries the other one.

The answer is a list of pieces: size, number, data. The JPEG has a different number on different cameras, so the app looks for its first bytes.

| Number | Data |
|---|---|
| 5 | Left and top of the magnified part |
| 8 | Count, then for each focus frame: state, kind, left, top, width, height. Bit 0 of the state means in focus |
| 14 | Width and height of the sensor. All places count in its points |

`0x9158` magnifies 1, 5 or 10 times, and `0x9159` moves the part. `0x915B` with 3, x, y moves the focus point. `0x9154` focuses, and `0x9160` ends that.

## Photos and video

- As a phone, `0x9128` with 3, 0 presses the button all the way, and `0x9129` with 3 lets it go. As a computer, 1 is the first half and 2 the second.
- `0xD1B8` with 4 records to the card, and 0 stops. The live picture must run.

## Files

`0x9101` lists the cards. `0x9173` (long sizes), `0x9109` or the standard commands list the files, whichever the camera has. `0x9107` reads a part of a
file, and `0x9174` does so above 4 GB. `0x9105` deletes a file.

In CR3 files, the app finds the thumbnail, the preview and the large JPEG in the boxes `THMB`, `PRVW` and in the first track. The focus point is in the notes
of Canon (tag `0x26`), and counts from the middle of the photo, with y up. ExifTool found the same focus point as the app in a photo of an M50.

## Not there

The level, the sound, the size of a video, Canon Log as a setting, the location, and recipes in the camera.
