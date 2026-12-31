#!/usr/bin/env python3
"""A Nikon Z f made of software, to test Sightline without the camera.

It speaks PTP/IP on port 15740 and has live view, settings, video, focus, events and a card with files.
It is written from the protocol notes in docs/nikon.md, and not from the code of the app.

    tools/fake_zf.py                 a camera that knows the phone
    tools/fake_zf.py --pair          a camera on its pairing screen
"""
import argparse
import io
import math
import socket
import struct
import threading
import time

import numpy as np
from PIL import Image, ImageDraw

OK, UNSUPPORTED, BAD_PROP, DENIED, BUSY, BAD_VALUE, BAD_PARAMETER, NOT_LIVE = 0x2001, 0x2005, 0x200A, 0x200F, 0x2019, 0x201C, 0x201D, 0xA00B
FORMATS = {1: "b", 2: "B", 3: "h", 4: "H", 5: "i", 6: "I", 8: "Q"}
WIDTH, HEIGHT = 6048, 3400
FOCUS = 1210, 2040  # where a photo is sharp


def text(value):
    return b"\0" if not value else bytes([len(value) + 1]) + (value + "\0").encode("utf-16-le")


def codes(values):
    return struct.pack(f"<I{len(values)}H", len(values), *values)


def fraction(top, bottom):
    return top << 16 | bottom


def size(width, height, fps):
    return width << 48 | height << 32 | fps << 16


class Prop:
    def __init__(self, kind, value, choices=(), span=None, writable=True, dial=False):
        self.kind, self.value, self.choices, self.span = kind, value, list(choices), span
        self.writable, self.dial = writable, dial

    def pack(self, value):
        return text(value) if self.kind == 0xFFFF else struct.pack("<" + FORMATS[self.kind], value)

    def unpack(self, data):
        if self.kind == 0xFFFF:
            return data[1:].decode("utf-16-le").rstrip("\0")
        return struct.unpack("<" + FORMATS[self.kind], data)[0]

    def describe(self, code):
        head = struct.pack("<I" if code > 0xFFFF else "<H", code) + struct.pack("<HB", self.kind, self.writable)
        body = self.pack(self.value) * 2
        if self.span:
            return head + body + b"\1" + b"".join(map(self.pack, self.span))
        if self.choices:
            return head + body + b"\2" + struct.pack("<H", len(self.choices)) + b"".join(map(self.pack, self.choices))
        return head + body + b"\0"

    def takes(self, value):
        if self.span:
            return self.span[0] <= value <= self.span[1]
        return not self.choices or value in self.choices


APERTURES = [280, 320, 350, 400, 450, 500, 560, 630, 710, 800, 900, 1000, 1100, 1300, 1400, 1600]
ISOS = [100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400,
        8000, 10000, 12800, 16000, 20000, 25600, 32000, 40000, 51200]
SPEEDS = [fraction(1, n) for n in (25, 30, 40, 50, 60, 80, 100, 125, 160, 200, 250, 320, 400, 500, 1000, 2000, 4000, 8000)]
THIRDS = [sign * (whole * 1000 + part) for sign in (-1, 1) for whole in range(4) for part in (0, 333, 666)
          if whole * 1000 + part <= 3000]
H265_10, H265_8, H264 = 0x010A00, 0x010800, 0x000801
SAME_AS_PHOTO = 0x8015
BALANCES = [2, 0x8016, 4, 0x8010, 0x8011, 6, 5, 7, 0x8012, 0x8013]
AREAS = [0x8010, 0x8018, 0x8019, 0x801E, 0x801F, 0x8033, 0x8011]


def properties():
    return {
        0x5001: Prop(2, 80, span=(0, 100, 1), writable=False),
        0x500E: Prop(4, 1, [2, 4, 3, 1, 0x8010], dial=True),
        0xD1A6: Prop(2, 1, [0, 1]),
        0xD1A4: Prop(6, 0, writable=False),
        0xD1A5: Prop(2, 0, [0, 1]),
        0xD0A4: Prop(6, 0, writable=False),
        0xD1F1: Prop(6, 1204, writable=False),
        0xD1AC: Prop(2, 2, [1, 2, 3]),
        0xD1BC: Prop(2, 0, [0, 1, 2, 3, 4, 5]),
        # Video
        0xD1A9: Prop(4, 400, APERTURES),
        0xD1A8: Prop(6, fraction(1, 60), SPEEDS, dial=True),
        0xD1AA: Prop(6, 1600, ISOS, dial=True),
        0xD0AD: Prop(2, 0, [0, 1], dial=True),
        0xD1AB: Prop(3, 0, sorted(set(THIRDS)), dial=True),
        0xD23A: Prop(4, 0x8012, BALANCES + [SAME_AS_PHOTO]),
        0xD21A: Prop(4, 5260, span=(2500, 10000, 10)),
        0xD0AF: Prop(6, H265_10, [H265_10, H265_8, H264]),
        0xD0A0: Prop(8, size(3840, 2160, 60), [size(3840, 2160, f) for f in (60, 50, 30, 25, 24)]
                     + [size(1920, 1080, f) for f in (120, 100, 60, 50, 30, 25, 24)]),
        0x1D001: Prop(2, 1, [0, 1, 2]),
        0xD237: Prop(4, 1, [100, 8, 1, 2, 3, 4, 9, 10, 5, 11, 6, 7]),
        0xD20F: Prop(2, 0, [0, 2]),
        0xD1FA: Prop(2, 2, [0, 1, 2, 4]),
        0xD1F8: Prop(4, 0x8010, AREAS),
        0x1D006: Prop(2, 2, [0, 1, 2, 3, 4, 6]),
        0xD1AF: Prop(4, 3, [3, 2, 0x8010]),
        0xD1F9: Prop(2, 2, [0, 1, 2, 100]),
        0xD0A2: Prop(2, 0, [0, 1, 2]),
        0xD0AA: Prop(2, 0, [0, 1]),
        # Photo
        0x5007: Prop(4, 280, APERTURES),
        0xD100: Prop(6, fraction(1, 250), SPEEDS + [fraction(10, 25), fraction(1, 1), fraction(30, 1), 0xFFFFFFFF], dial=True),
        0xD0B4: Prop(6, 400, ISOS, dial=True),
        0xD054: Prop(2, 1, [0, 1], dial=True),
        0x5010: Prop(3, 333, sorted(set(THIRDS)), dial=True),
        0x5005: Prop(4, 2, BALANCES),
        0xD01E: Prop(4, 5000, span=(2500, 10000, 10)),
        0x5004: Prop(2, 12, [7, 12, 10, 4, 2, 0]),
        0x5003: Prop(0xFFFF, "Size L", ["Size L", "Size M", "Size S"]),
        0x1D01C: Prop(2, 0, [0, 2]),
        0xD200: Prop(4, 1, [8, 1, 2, 3, 4, 9, 10, 5, 11, 6, 7]),
        0xD030: Prop(2, 0, [0, 2, 4, 5]),
        0xD061: Prop(2, 0, [0, 1, 4]),
        0xD05D: Prop(4, 0x8010, [0x8017, 2, 0x8013, 0x8014, 0x8012] + AREAS),
        0x1D005: Prop(2, 1, [0, 1, 2, 3, 4, 5, 6]),
        0x500B: Prop(4, 3, [3, 2, 4, 0x8010]),
        0xD138: Prop(2, 1, [0, 1, 2]),
        0x5013: Prop(4, 1, [1, 2, 0x8010, 0x8011, 0x8019, 0x810F, 0x811E]),
        0x5018: Prop(4, 1, span=(1, 65535, 1)),
        0xD20D: Prop(2, 2, [0, 1, 2]),
        0x1D011: Prop(2, 0, [0, 1]),
        0xD1BD: Prop(4, 0, [0, 256, 512, 1024, 2048]),
    }


def picture_control(base, name, sharp=12, saturation=0, custom=False, curve=False):
    """36 bytes, and a tone curve of 20 points at most with its table of 257 numbers. Most values count in quarters."""
    data = bytes([base, 0]) + name.encode().ljust(20, b"\0") + bytes([0, not custom, 0, sharp, 8, 4, 0, 0, saturation, 0, 0, 0, 0, curve])
    if curve:
        bend = lambda x: x + 0.08 * math.sin(2 * math.pi * (x - 0.5))
        points = bytes(int(255 * v) for x in (0, 0.25, 0.5, 0.75, 1) for v in (x, bend(x)))
        data += (b"\x49\x30\x00\xff\x00\xff\x01\x00\x05" + points).ljust(64, b"\0") + struct.pack(">257H", *(int(32767 * min(1, max(0, bend(i / 256)))) for i in range(257)))
    return data


LOOKS = {number: picture_control(number, name) for number, name in enumerate(
    "STANDARD NEUTRAL VIVID MONOCHROME PORTRAIT LANDSCAPE FLAT AUTO FLAT_MONO DEEP_MONO RICH_PORTRAIT".split(), 1)}

TO_BT2020 = np.array([[0.6274, 0.3293, 0.0433], [0.0691, 0.9195, 0.0114], [0.0164, 0.0880, 0.8956]], np.float32)


def n_log(light):
    """The colors and the curve of Nikon's N-Log specification, for light where gray is 0.18."""
    light = light @ TO_BT2020.T
    return np.where(light < 0.328, 650 * np.cbrt(light + 0.0075), 150 * np.log(np.maximum(light, 1e-6)) + 619) / 1023


def rec709(light):
    light = np.clip(light, 0, 1)
    return np.where(light < 0.018, 4.5 * light, 1.099 * light ** 0.45 - 0.099)


def scene(width=1024, height=576):
    """A table at a window, in linear light: gray steps, colored balls, and a sky that is too bright for Rec.709."""
    y, x = np.mgrid[0:height, 0:width].astype(np.float32)
    u, v = x / width, y / height
    light = np.zeros((height, width, 3), np.float32)
    wall = 0.10 + 0.22 * np.exp(-((u - 0.75) ** 2 * 6 + (v - 0.3) ** 2 * 4))
    light[:] = wall[..., None] * np.array([1.05, 1.0, 0.9])
    window = (u > 0.60) & (u < 0.93) & (v > 0.08) & (v < 0.52)
    sky = (3.2 - 3.4 * v)[..., None] * np.array([0.75, 0.95, 1.2])
    light[window] = sky[window]
    light[window & ((abs(u - 0.765) < 0.006) | (abs(v - 0.30) < 0.009))] = 0.05
    table = v > 0.66
    grain = 0.13 + 0.035 * np.sin(v * 260 + 5 * np.sin(u * 9)) * np.sin(u * 31)
    light[table] = (grain[..., None] * np.array([1.5, 0.95, 0.55]))[table]
    for cx, cy, r, color in ((0.20, 0.62, 0.13, (0.55, 0.06, 0.04)), (0.40, 0.68, 0.10, (0.06, 0.22, 0.45)),
                             (0.545, 0.71, 0.075, (0.62, 0.42, 0.08))):
        dx, dy = (u - cx) * width / height / r, (v - cy) / r
        inside = dx ** 2 + dy ** 2 < 1
        z = np.sqrt(np.maximum(0, 1 - dx ** 2 - dy ** 2))
        shade = 0.12 + np.maximum(0, dx * 0.5 - dy * 0.55 + z * 0.67)
        shine = np.clip(dx * 0.32 - dy * 0.36 + z * 0.87, 0, 1) ** 60 * 2.5
        light[inside] = (shade[..., None] * np.array(color) + shine[..., None])[inside]
    for step in range(11):
        box = (u > 0.05 + step * 0.045) & (u < 0.05 + (step + 1) * 0.045) & (v > 0.9) & (v < 0.97)
        light[box] = 0.18 * 2.0 ** (step - 6)
    return light


def jpeg(picture, width, quality=92):
    data = io.BytesIO()
    picture.resize((width, width * picture.height // picture.width)).save(data, "JPEG", quality=quality)
    return data.getvalue()


def directory(entries, following=0):
    """One directory of a TIFF, with values of four bytes."""
    return (struct.pack("<H", len(entries)) + b"".join(struct.pack("<HHII", tag, 4, count, value) for tag, count, value in entries)
            + struct.pack("<I", following))


def jpeg_file(picture, stars, orientation):
    """The thumbnail and the place of the focus are in the EXIF, the stars are in the XMP, and two previews are behind the picture."""
    thumb, small, large, whole = (jpeg(picture, width) for width in (160, 640, 1024, 1600))
    focus = b"0401".ljust(0x3E, b"\0") + struct.pack("<7H", WIDTH, HEIGHT, *FOCUS, 300, 298, 1) + bytes(4)
    notes = b"Nikon\0\2\x11\0\0" + b"II*\0" + struct.pack("<I", 8) + directory([(0x00B7, len(focus), 26)]) + focus
    exif = (b"Exif\0\0II*\0" + struct.pack("<I", 8) + directory([(0x0112, 1, orientation), (0x8769, 1, 68)], 38)
            + directory([(0x0201, 1, 86 + len(notes)), (0x0202, 1, len(thumb))]) + directory([(0x927C, len(notes), 86)]) + notes + thumb)
    xmp = b"http://ns.adobe.com/xap/1.0/\0<x:xmpmeta><xmp:Rating>%d</xmp:Rating></x:xmpmeta>" % stars
    segment = lambda kind, data: bytes([0xFF, kind]) + struct.pack(">H", len(data) + 2) + data
    front = b"\xff\xd8" + segment(0xE1, exif) + segment(0xE1, xmp)
    base = len(front) + 8  # the places count from here
    end = base + 8 + 18 + 48 + len(whole) - 2 - base
    pictures = struct.pack("<12I", 0x30000, end + base, 0, 0, 0x10001, len(small), end, 0, 0x10002, len(large), end + len(small), 0)
    return front + segment(0xE2, b"MPF\0II*\0" + struct.pack("<I", 8) + directory([(0xB002, 48, 26)]) + pictures) + whole[2:] + small + large


def raw_file(picture, stars):
    thumb, small, large = (jpeg(picture, width) for width in (160, 640, 1024))
    xmp = b"<xmp:Rating>%d</xmp:Rating>" % stars
    first = 8 + 42 + 8 + 30 + 30 + len(xmp)
    return (b"II*\0" + struct.pack("<I", 8) + directory([(0x014A, 2, 50), (0x0201, 1, first), (0x0202, 1, len(thumb))]) + struct.pack("<2I", 58, 88)
            + directory([(0x0201, 1, first + len(thumb) + len(small)), (0x0202, 1, len(large))])
            + directory([(0x0201, 1, first + len(thumb)), (0x0202, 1, len(small))]) + xmp + thumb + small + large + bytes(range(256)) * 6000)


def video_file(picture):
    box = lambda kind, data: struct.pack(">I", len(data) + 8) + kind + data
    nikon = box(b"NCDT", box(b"NCHD", bytes(10)) + box(b"NCTH", jpeg(picture, 160)) + box(b"NCVW", jpeg(picture, 1024)))
    return box(b"ftyp", b"qt  " + bytes(12)) + box(b"moov", box(b"mvhd", bytes(100)) + box(b"udta", nikon)) + box(b"mdat", bytes(range(256)) * 12000)


class Camera:
    def __init__(self, pair):
        self.pair, self.props = pair, properties()
        self.live = self.recording = self.remote = self.app = False
        self.focus, self.focused_at, self.started = (WIDTH // 2, HEIGHT // 2), 0.0, time.time()
        self.events, self.log, self.scene = [], [], scene()
        self.files, self.number, self.series = {}, 0, False
        # The Picture Controls by menu (0 photo, 1 video) and number: the values now, and the stored ones
        self.looks = {(menu, number): [look, look] for menu in (0, 1) for number, look in LOOKS.items()}
        for number, (base, name, curve) in enumerate([(3, "Velvet", True), (2, "Soft Portrait", False), (4, "Dark Mono", True)]):
            look = picture_control(base, name, sharp=16, saturation=0 if base == 4 else 4, custom=True, curve=curve)
            self.looks[0, 201 + number] = [look, look]
        self.list_looks()
        for number, (name, mark) in enumerate([("DSC_0412.JPG", 0), ("DSC_0412.NEF", 0), ("DSC_0413.MOV", 0), ("DSC_0414.JPG", 5),
                                               ("DSC_0415.MOV", 0), ("DSC_0416.JPG", 0), ("DSC_0417.JPG", 3), ("DSC_0418.MOV", 0),
                                               ("DSC_0419.JPG", 0), ("DSC_0420.JPG", 0)]):
            day = 28 + number // 4
            self.add(name, f"202612{day}T1{number}2100", mark)
        self.events.clear()  # these files are old

    def list_looks(self):
        """The camera offers only the custom slots that are not empty."""
        for menu, prop in enumerate((0xD200, 0xD237)):
            self.props[prop].choices = [n for n in self.props[prop].choices if n < 201] + sorted(n for m, n in self.looks if m == menu and n > 200)

    def add(self, name, date, stars=0):
        """Photos go to both cards, and videos to the first one. The handle has the kind, the folder, the number and the card."""
        self.number = int(name[4:8])
        tint = np.array([1 + 0.5 * math.sin(self.number), 1.0, 1 + 0.5 * math.cos(self.number * 1.7)])
        picture = Image.fromarray((rec709(self.scene * tint * 0.9) * 255).astype(np.uint8))
        kind = name[9:]
        data = video_file(picture) if kind == "MOV" else raw_file(picture, stars) if kind == "NEF" else jpeg_file(picture, stars, 8 if self.number == 419 else 1)  # one stands on its side
        for card in (1,) if kind == "MOV" else (1, 2):
            handle = {"NEF": 0x08, "JPG": 0x28, "MOV": 0x58}[kind] + card << 24 | 100 << 14 | self.number
            self.files[handle] = dict(kind=kind, date=date if card == 1 else date[:-1] + "1", data=data, card=card)
            self.events.append((0x4002, [handle]))

    def shoot(self):
        self.add(f"DSC_{self.number + 1:04}.JPG", time.strftime("20261230T%H%M%S"))
        self.props[0xD1F1].value -= 1
        self.events.append((0x4006, [0xD1F1]))

    def shoot_series(self, count):
        while self.series and count > 0:
            self.shoot()
            count -= 1
            time.sleep(0.1)
        self.series = False

    def picture(self):
        """One live picture: a header with big-endian numbers, then a JPEG."""
        now = time.time() - self.started
        video = self.props[0xD1A6].value == 1
        light = np.roll(self.scene, int(14 * math.sin(now)), axis=1)
        iso, speed, stop = (self.props[c].value for c in ((0xD1AA, 0xD1A8, 0xD1A9) if video else (0xD0B4, 0xD100, 0x5007)))
        seconds = (speed >> 16) / (speed & 0xFFFF)
        if video or self.props[0xD1A5].value:  # else photos get a picture that is easy to see
            light = light * min(8, iso / 1600 * seconds * 60 * (400 / stop) ** 2 * (1 if video else 8))
        tone = self.props[0x1D001].value if video and self.props[0xD0AF].value == H265_10 else 0
        pixels = np.clip((n_log(light) if tone == 1 else rec709(light)) * 255, 0, 255).astype(np.uint8)
        # A magnified picture shows a part around the focus
        part = self.props[0xD1BD].value or WIDTH
        wide, high = part, part * HEIGHT // WIDTH
        x, y = (min(max(at, size // 2), whole - size // 2) for at, size, whole in zip(self.focus, (wide, high), (WIDTH, HEIGHT)))
        pixels = Image.fromarray(pixels)
        if part < WIDTH:
            one = WIDTH / pixels.width
            pixels = pixels.resize(pixels.size, box=((x - wide / 2) / one, (y - high / 2) / one, (x + wide / 2) / one, (y + high / 2) / one))
        jpeg = io.BytesIO()
        pixels.save(jpeg, "JPEG", quality=(60, 75, 90)[self.props[0xD1BC].value // 2])
        jpeg = jpeg.getvalue()
        head = bytearray(1024)
        struct.pack_into(">I", head, 12, len(jpeg))
        struct.pack_into(">6H", head, 16, WIDTH, HEIGHT, wide, high, x, y)
        head[42] = 2 if time.time() - self.focused_at < 2 or video else 1
        if part == WIDTH:
            head[44] = 1
            struct.pack_into(">4H", head, 48, 420, 420, *self.focus)
        level = [int(7 + 4 * math.sin(now * 5 + side) + 2 * math.sin(now * 13)) for side in (0, 1)]
        head[824:829] = bytes([min(14, level[0] + 2), min(14, level[1] + 2), *level, self.recording])
        struct.pack_into(">I", head, 816, 2_700_000)
        struct.pack_into(">i", head, 840, int(1.8 * math.sin(now / 3) * 65536))
        return bytes(head) + jpeg

    def run(self, op, p, data):
        """An answer: a code, and data if there is any."""
        self.log.append((op, p, data))
        if self.pair and op not in (0x1001, 0x1002, 0x1003, 0x952B, 0x935A):
            return UNSUPPORTED, None
        if op == 0x1001:
            pairing = [0x1001, 0x1002, 0x1003, 0x952B, 0x935A]
            more = [0x100B, 0x1014, 0x1015, 0x1016, 0x90CC, 0x90CD, 0x90CF, 0x9201, 0x9202, 0x9205, 0x9207, 0x920A, 0x920B, 0x920C, 0x9421, 0x9428, 0x9431, 0x9434, 0x9435, 0x943A, 0x943C]
            return OK, (struct.pack("<HIH", 100, 10, 100) + text("") + b"\0\0" + codes(pairing if self.pair else pairing + more)
                        + codes([]) * 4 + text("Nikon Corporation") + text("Z f") + text("V3.01") + text("3000001"))
        if op in (0x1002, 0x90C1):
            if op == 0x90C1:
                self.focused_at = time.time()
            return OK, None
        if op == 0x1003:
            self.live = self.remote = self.app = False
            return OK, None
        if op == 0x952B:
            return OK, b"\4\0\0\0" + bytes([4, 7, 1, 1])
        if op == 0x935A:
            self.pair = False
            return OK, None
        if op == 0x9435:
            self.app = p[0] == 1
            return OK, None
        if op == 0x90C2:
            self.remote = p[0] == 1
            return OK, None
        if op == 0x90C8:
            return BUSY if self.series else OK, None
        if op in (0x1014, 0x1015, 0x943A):
            prop = self.props.get(p[0]) if (p[0] > 0xFFFF) == (op == 0x943A) else None
            if prop is None:
                return BAD_PROP, None
            return OK, prop.pack(prop.value) if op == 0x1015 else prop.describe(p[0])
        if op in (0x1016, 0x943C):
            prop = self.props.get(p[0]) if (p[0] > 0xFFFF) == (op == 0x943C) else None
            if prop is None:
                return BAD_PROP, None
            if not prop.writable or prop.dial and not self.remote:
                return DENIED, None
            value = prop.unpack(data)
            if not prop.takes(value):
                return BAD_VALUE, None
            prop.value = value
            self.events.append((0x4006, [p[0]]))
            return OK, None
        if op == 0x90CC:
            look = self.looks.get((p[2] if len(p) > 2 else 0, p[0]))
            if look is None:
                return (OK, bytes(36)) if 201 <= p[0] <= 209 else (BAD_PARAMETER, None)
            return OK, look[p[1]]
        if op == 0x90CD:
            key = (p[2] if len(p) > 2 else 0, p[0])
            old, custom = self.looks.get(key), p[0] > 200
            if len(data) != (614 if data[35] else 36) or not 1 <= data[0] <= 11 or data[35] and not custom or (old is None if p[1] else not custom):
                return BAD_PARAMETER, None
            if p[1]:
                if data[0] != old[0][0]:
                    return DENIED, None
                self.looks[key] = [data, old[1]]
            else:
                self.looks[key] = [data, data]
            self.list_looks()
            return OK, None
        if op == 0x90CF:
            mono = self.looks.get((0, p[0]), [b"\1"])[0][0] in (4, 9, 10)
            return OK, bytes([0, 0x81, 0x80, 0x80, 0x80, 0x81, 0x80] + ([0, 0, 0x80, 0x80, 0x80] if mono else [0x81, 0x80, 0, 0, 0])) + bytes(16)
        if op == 0x9201:
            self.live = True
            return OK, None
        if op == 0x9202:
            self.live = False
            return OK, None
        if op == 0x9428:
            return (OK, self.picture()) if self.live else (NOT_LIVE, None)
        if op == 0x9205:
            self.focus = tuple(p[:2])
            return OK, None
        if op == 0x920A:
            if self.props[0xD1A6].value == 0 or self.props[0xD1BD].value:
                self.props[0xD0A4].value = 1 << (12 if self.props[0xD1BD].value else 13)
                return DENIED, None
            self.recording = True
            self.events.append((0xC10A, []))
            return OK, None
        if op == 0x920B:
            self.recording = False
            self.events.append((0xC108, []))
            self.add(f"DSC_{self.number + 1:04}.MOV", time.strftime("20261230T%H%M%S"))
            return OK, None
        if op == 0x9207:
            if self.props[0x5013].value in (1, 0x8011):
                self.shoot()
            else:
                self.series = True
                threading.Thread(target=self.shoot_series, args=(self.props[0x5018].value,), daemon=True).start()
            return OK, None
        if op == 0x920C:
            self.series = False
            return OK, None
        if op == 0x941C:
            events, self.events = self.events, []
            return OK, struct.pack("<I", len(events)) + b"".join(
                struct.pack(f"<HH{len(params)}I", code, len(params), *params) for code, params in events)
        if op == 0x9209:
            return OK, struct.pack("<3I", 2, 0x10001, 0x20001)
        if op == 0x9434:
            kind = {0x3801: "JPG", 0x300D: "MOV", 0x3000: "NEF", 0: None}.get(p[1], "none")
            files = [(handle, file["date"]) for handle, file in list(self.files.items())
                     if file["card"] == p[0] >> 16 and kind in (None, file["kind"])]
            return OK, struct.pack("<II", 100, len(files)) + b"".join(
                struct.pack("<IIB5BH", handle, 0, 0, *(int(d[i:i + 2]) for i in (13, 11, 9, 6, 4)), int(d[:4])) for handle, d in files)
        if op in (0x1007, 0x1008, 0x1009, 0x100A, 0x101B, 0x90C4, 0x920F, 0x9803):
            return DENIED, None  # the Z f gives its files to a phone only in the two ways below
        file = self.files.get(p[0]) if p else None
        if file is None:
            return UNSUPPORTED, None
        if op == 0x100B:
            del self.files[p[0]]
            return OK, None
        if op == 0x9421:
            return OK, struct.pack("<Q", len(file["data"]))
        if op == 0x9431:
            at = p[1] | p[2] << 32
            return OK, file["data"][at:at + p[3]]
        return UNSUPPORTED, None


def packet(kind, payload=b""):
    return struct.pack("<II", 8 + len(payload), kind) + payload


def receive(connection):
    def exactly(count):
        data = b""
        while len(data) < count:
            part = connection.recv(count - len(data))
            if not part:
                raise ConnectionError
            data += part
        return data
    length, kind = struct.unpack("<II", exactly(8))
    return kind, exactly(length - 8)


def talk(connection, camera, delay):
    connection.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    try:
        kind, payload = receive(connection)
        if kind == 3:
            connection.sendall(packet(4))
            while True:  # a probe, like a camera sends it
                time.sleep(2)
                connection.sendall(packet(13))
                if receive(connection)[0] != 14:
                    return
        if kind != 1:
            return
        print("hello from", payload[16:-4].decode("utf-16-le").rstrip("\0"), flush=True)
        connection.sendall(packet(2, struct.pack("<I", 1) + bytes(16) + "Z_f_3000001\0".encode("utf-16-le") + struct.pack("<I", 0x10000)))
        while True:
            kind, payload = receive(connection)
            phase, op, transaction = struct.unpack_from("<IHI", payload)
            params = struct.unpack_from(f"<{(len(payload) - 10) // 4}I", payload, 10)
            data = None
            if phase == 2:
                receive(connection)
                data = receive(connection)[1][4:]
            time.sleep(delay)
            code, reply = camera.run(op, params, data)
            if reply is not None:
                connection.sendall(packet(9, struct.pack("<IQ", transaction, len(reply)))
                                   + packet(12, struct.pack("<I", transaction) + reply))
            connection.sendall(packet(7, struct.pack("<HI", code, transaction)))
    except (ConnectionError, OSError):
        pass
    finally:
        connection.close()


def main():
    options = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    options.add_argument("--port", type=int, default=15740)
    options.add_argument("--pair", action="store_true", help="start on the pairing screen, with the code 4711")
    options.add_argument("--photo", action="store_true", help="start with the selector on photo")
    options.add_argument("--delay", type=float, default=0.002, help="seconds before each answer")
    options = options.parse_args()
    camera = Camera(options.pair)
    if options.photo:
        camera.props[0xD1A6].value = 0
    server = socket.create_server(("", options.port))
    print("port", server.getsockname()[1], flush=True)
    while True:
        connection, _ = server.accept()
        threading.Thread(target=talk, args=(connection, camera, options.delay), daemon=True).start()


if __name__ == "__main__":
    main()
