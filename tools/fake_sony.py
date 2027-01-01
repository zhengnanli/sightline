#!/usr/bin/env python3
"""A Sony Alpha made of software, to test Sightline without the camera.

It speaks PTP/IP on port 15740 and has live view, settings, video, focus, events and two cards with files.
It is written from the protocol notes in docs/sony.md, and not from the code of the app. Where a wrong command
could crash a real one, it breaks the link.

    tools/fake_sony.py            a camera that lists its files at any time, with the dials in charge
    tools/fake_sony.py --old      protocol 200: the exposure only in steps, and the files only in a mode of their own
    tools/fake_sony.py --movie    starts in a mode for videos
    tools/fake_sony.py --hold     records while the button is down
"""
import argparse
import calendar
import io
import math
import struct
import time

import numpy as np
from PIL import Image

from fake import XMP, codes, common_options, directory, jpeg, jpeg_file, rec709, scene, serve, text

OK, UNSUPPORTED, BAD_HANDLE, DENIED, NO_CARD, BUSY, BAD_PARAMETER = 0x2001, 0x2005, 0x2009, 0x200F, 0x2013, 0x2019, 0x201D
FOLDER, WIDTH, HEIGHT, LIVE = 0x3001, 7008, 4672, 0xFFFFC002
MODE, AV, TV, ISO, COMP, WB, KELVIN, DRIVE, AF, AREA = 0x500E, 0x5007, 0xD20D, 0xD21E, 0x5010, 0x5005, 0xD20F, 0x5013, 0x500A, 0xD22C
FOCUS, RECORD, SHOTS, TARGET, KEY, LOUPE, TOUCH, FILE = 0xD213, 0xD21D, 0xD249, 0xD222, 0xD25A, 0xD254, 0xD284, 0xD253
P, A, S, M = 0x10002, 0x20003, 0x30004, 1
WIDTHS = {1: "b", 2: "B", 3: "h", 4: "H", 6: "I", 8: "Q"}
SPOTS = {2, 0x101, 0x102, 0x103, 0x104, 0x202, 0x204, 0x205, 0x206, 0x207}
CRASH = ConnectionError("A real camera could crash now")

APERTURES = [280, 320, 350, 400, 450, 500, 560, 630, 710, 800, 900, 1000, 1100, 1300, 1400, 1600, 1800, 2000, 2200]
SPEEDS = ([0] + [int(s * 10) << 16 | 10 for s in (30, 25, 20, 15, 13, 10, 8, 6, 5, 4, 3.2, 2.5, 2, 1.6, 1.3, 1, 0.8, 0.6, 0.5, 0.4)]
          + [1 << 16 | n for n in (3, 4, 5, 6, 8, 10, 13, 15, 20, 25, 30, 40, 50, 60, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000)])
SENSITIVITIES = ([0xFFFFFF, 0x10000032, 0x10000040, 0x10000050]
                 + [int(n) for n in "100 125 160 200 250 320 400 500 640 800 1000 1250 1600 2000 2500 3200 4000 5000 6400 8000 10000 12800 16000 20000 25600 32000".split()] + [0x10000000 | 40000, 0x10000000 | 51200])


def properties(old):
    """The type, the value, and all values that it can have. None is a value that only the camera changes."""
    table = {
        MODE: (6, M, [0x48000, P, A, S, M, 7, 0x58011, 0x58015, 0x58014, 0x78050, 0x78051, 0x78052, 0x78053, 0x98059]), AV: (4, 560, APERTURES),
        TV: (6, 1 << 16 | 125, SPEEDS), ISO: (6, 400, SENSITIVITIES), COMP: (3, 0, [(1 if n > 0 else -1) * (abs(n) // 3 * 1000 + (0, 300, 700)[abs(n) % 3]) for n in range(15, -16, -1)]),
        WB: (4, 2, [2, 4, 0x8011, 0x8010, 6, 0x8001, 0x8002, 0x8003, 0x8004, 7, 0x8030, 0x8012, 0x8020, 0x8021, 0x8022]), KELVIN: (4, 5500, range(2500, 9901, 100)),
        DRIVE: (6, 1, [1, 0x18010, 0x10002, 0x18015, 0x18012, 0x38004, 0x38003, 0x38005, 0x48337, 0x58336]), AF: (4, 2, [2, 0x8005, 0x8004, 0x8006, 1]),
        AREA: (4, 0x102, [1, 2, 3, 0x101, 0x102, 0x103, 0x104, 0x201, 0x202, 0x203, 0x204, 0x205, 0x206, 0x207]), 0x500B: (4, 0x8001, [0x8001, 0x8002, 0x8004, 0x8005, 0x8003, 0x8006]),
        FILE: (2, 2, [1, 2, 3]), 0xD287: (2, 1, [1, 3, 2]), 0xD203: (2, 1, [1, 2, 3]), 0xD211: (2, 1, [1, 3, 2, 4]), 0xD0FA: (4, 1, list(range(1, 13)) + [0x101, 0x102]),
        0xD0D9: (2, 2, [2, 1]), 0xD0DF: (2, 2, [2, 3]), 0xD26A: (2, 2, [1, 2]), KEY: (2, 0, [0, 1]), TARGET: (4, 0x11, [1, 0x11, 0x10]),
        0xD1B5: (3, 0, None), 0xD218: (1, 67, None), SHOTS: (6, 1099, None), RECORD: (2, 0, None), FOCUS: (2, 1, None), TOUCH: (2, 1, None),
        LOUPE: (8, 0x14000F0, [0xFFFFFFFF, 0xAFFFFFFFF, 0x3DFFFFFFFF, 0x79FFFFFFFF]),
    }
    return {code: entry for code, entry in table.items() if not old or code not in (KEY, LOUPE, TOUCH, 0xD0FA, 0xD287)}


def tiff(orientation, sharp, thumb, raw=None):
    """The EXIF of a JPEG, or a whole ARW, which has the preview in its first directory. The notes of a JPEG have a head."""
    preview, stars = raw or (b"", 0)
    xmp = (XMP % stars).encode() if raw else b""
    head = b"" if raw else b"SONY DSC \0\0\0"
    first = [(0x0112, 1, orientation), (0x8769, 1, 0)] if not raw else [(0x0112, 1, orientation), (0x0201, 1, 0), (0x0202, 1, len(preview)), (0x02BC, len(xmp), 0), (0x8769, 1, 0)]
    second = 8 + 2 + 12 * len(first) + 4
    exif = second + 30
    notes = exif + 18
    data = notes + len(head) + 30
    places = np.cumsum([data, 8, 6, len(xmp), len(thumb)])
    fill = {0x8769: exif, 0x0201: places[4], 0x02BC: places[2]}
    return (b"II*\0" + struct.pack("<I", 8) + directory([(tag, count, fill.get(tag, value)) for tag, count, value in first], second)
            + directory([(0x0201, 1, places[3]), (0x0202, 1, len(thumb))]) + directory([(0x927C, len(head) + 44, notes)])
            + head + directory([(0x2027, 4, places[0], 3), (0x2037, 3, places[1], 3)]) + struct.pack("<4H", WIDTH, HEIGHT, *sharp) + struct.pack("<3H", 500, 400, 257)
            + xmp + thumb + preview + (bytes(range(256)) * 6000 if raw else b""))


class Camera:
    greeting = "ILCE-7M5"

    def __init__(self, old, movie, hold):
        self.old, self.hold, self.scene, self.started = old, hold, scene(), time.time()
        self.kinds, self.props, self.choices = {}, {}, {}
        for code, (kind, value, choices) in properties(old).items():
            self.kinds[code], self.props[code], self.choices[code] = kind, value, choices
        if movie:
            self.props[MODE] = 0x78053
        self.changed, self.later, self.news = set(), [], []
        self.phase, self.transfer, self.listed, self.showed, self.polls = 0, False, False, False, 0
        self.half = self.full = None
        self.taken, self.point = 0, (320, 240)
        self.contents, self.number, self.clips = {1: [], 2: []}, 0, 0
        for number in range(110):  # more than fit in one answer
            self.add([f"DSC{number + 1:05}.JPG"], (2026, 11, 2 + number // 8, 9, number % 60, 0), 0, look=number % 3)
        for at, (names, stars) in enumerate([(["DSC00411.HIF"], 0), (["DSC00412.ARW", "DSC00412.JPG"], 4), (["C0001.MP4", "C0001M01.XML"], 0),
                                             (["DSC00414.JPG"], 5), (["DSC00415.ARW"], 0), (["DSC00416.JPG"], 0), (["DSC00417.JPG"], 0)]):
            self.add(names, (2026, 12, 28 + at // 4, 10 + at, 21, 0), stars)

    # The cards

    ready = {}

    def add(self, names, date, stars=0, look=None):
        number = int(names[0][3:8]) if names[0][0] == "D" else 0
        self.number, self.clips = max(self.number, number), self.clips + (not number)
        turned = 8 if number == 416 else 1  # one stands on its side
        kinds = [name[-3:] for name in names]
        if look is None or (look, "JPG") not in self.ready:
            tint = np.array([1 + 0.5 * math.sin(number), 1.0, 1 + 0.5 * math.cos(number * 1.7)])
            picture = Image.fromarray((rec709(self.scene * tint * 0.9) * 255).astype(np.uint8))
            thumb, sharp = jpeg(picture, 160), (1752, 1168)
            box = lambda kind, data: struct.pack(">I", len(data) + 8) + kind + data
            make = {"JPG": lambda: jpeg_file(picture, stars, tiff(turned, sharp, thumb)), "ARW": lambda: tiff(turned, sharp, thumb, (jpeg(picture, 1616), stars)),
                    "HIF": lambda: box(b"ftyp", b"heix" + bytes(12)) + box(b"meta", bytes(400)) + box(b"mdat", bytes(range(256)) * 2000), "XML": lambda: b"<xml/>",
                    "MP4": lambda: box(b"ftyp", b"XAVC" + bytes(12)) + box(b"moov", box(b"mvhd", bytes(100))) + box(b"mdat", bytes(range(256)) * 12000)}
            for kind in kinds:
                self.ready[look, kind] = make[kind](), thumb
        seconds = calendar.timegm(date)
        for slot in (1, 2) if number else (1,):
            self.contents[slot].append(dict(id=0x20001 + number + 1000 * (not number) * self.clips, seconds=seconds, stars=stars, names=names, files=[self.ready[look, kind] for kind in kinds]))

    def shoot(self):
        kinds = {1: ["ARW"], 2: ["ARW", "JPG"], 3: ["JPG"]}[self.props[FILE]]
        if self.props[TARGET] != 1:
            self.add([f"DSC{self.number + 1:05}.{kind}" for kind in kinds], time.gmtime())
        self.taken += 1
        self.put(SHOTS, self.props[SHOTS] - 1)
        self.news.append(0xC206)

    # The properties

    def put(self, code, value):
        self.props[code] = value
        self.changed.add(code)

    def state(self, code):
        """Whether it is off (0), on (1) or only for the eye (2), and the values that it takes now."""
        mode, choices = self.props[MODE], self.choices[code]
        letter = {M: "M", 0x78053: "M", A: "A", 0x78051: "A", S: "S", 0x78052: "S"}.get(mode, "P")
        if choices is None:
            return 2, []
        if code == KELVIN:
            return int(self.props[WB] == 0x8012), choices
        if code == COMP and letter == "M" or code == AREA and self.props[AF] == 1:
            return 0, []
        free = {MODE: True, AV: letter in "MA", TV: letter in "MS"}.get(code)
        if free is not None and not (free and self.props.get(KEY) == 1) or code == LOUPE:
            return 2, []
        return 1, choices

    def describe(self, code):
        kind, (on, now) = "<" + WIDTHS[self.kinds[code]], self.state(code)
        every, value = self.choices[code], struct.pack(kind, self.props[code])
        head = struct.pack("<HHBB", code, self.kinds[code], every is not None, on) + value + value
        if every is None:
            return head + b"\0"
        if isinstance(every, range):
            return head + b"\1" + struct.pack(f"<3{WIDTHS[self.kinds[code]]}", every[0], every[-1], every.step)
        lists = [now] if self.old else [now, every]
        return head + b"\2" + b"".join(struct.pack(f"<H{len(some)}{WIDTHS[self.kinds[code]]}", len(some), *some) for some in lists)

    def write(self, code, data):
        if code not in self.props or len(data) != struct.calcsize(WIDTHS[self.kinds[code]]):
            raise CRASH
        value = struct.unpack("<" + WIDTHS[self.kinds[code]], data)[0]
        if code == LOUPE:
            if value >> 32 not in (0, 0x3D, 0x79) or value & 0xFFFFFFFF != 0xFFFFFFFF and not self.props[LOUPE] >> 32:
                raise CRASH
            if value & 0xFFFFFFFF == 0xFFFFFFFF and value >> 32:
                value = value >> 32 << 32 | self.point[0] << 16 | self.point[1]
        elif value not in self.state(code)[1] or self.old and code in (AV, TV, ISO):
            raise CRASH
        self.later.append((time.time() + 0.08, code, value))  # it answers first
        return OK

    @property
    def seconds(self):
        """The time of the shutter, if it is long enough to wait for it."""
        top, bottom = self.props[TV] >> 16, self.props[TV] & 0xFFFF
        return top / bottom if bottom and top >= bottom else 0

    def tick(self):
        """What happens by itself: values that come late, the focus, and the photos of a button that is down."""
        now = time.time()
        while self.later and self.later[0][0] < now:
            _, code, value = self.later.pop(0)
            self.put(code, value)
            if code in (MODE, KEY, WB, AF):
                self.changed |= {MODE, AV, TV, COMP, KELVIN, AREA}
        if self.half and self.props[AF] != 1 and self.props[FOCUS] == 1 and now - self.half > 0.3:
            self.put(FOCUS, 3 if self.point[0] < 40 else 2)
        if self.full and (self.props[AF] == 1 or self.props[FOCUS] == 2) and now - self.full > 0.05 + self.seconds + 0.1 * self.taken:
            if not self.taken or self.props[DRIVE] in (0x18010, 0x10002, 0x18015, 0x18012):
                self.shoot()

    def control(self, code, data):
        value = int.from_bytes(data, "little")
        if code in (0xD2C1, 0xD2C2, 0xD2C8):
            if len(data) != 2 or value not in (1, 2):
                raise CRASH
        if code == 0xD2C1:
            self.half = time.time() if value == 2 else None
            self.put(FOCUS, 1)
        elif code == 0xD2C2:
            if (value == 2) == bool(self.full):
                raise CRASH
            self.full, self.taken = time.time() if value == 2 else None, 0
        elif code == 0xD2C8:
            if self.props[MODE] >> 16 & 0xF == 7 and (self.hold or value == 1):
                on = value == 2 if self.hold else not self.props[RECORD]
                if self.props[RECORD] and not on:
                    self.add([f"C{self.clips + 1:04}.MP4", f"C{self.clips + 1:04}M01.XML"], time.gmtime())
                self.put(RECORD, int(on))
        elif code in (0xD2DC, 0xD2E4):
            x, y = value >> 16, value & 0xFFFF
            if len(data) != 4 or x >= 640 or y >= 480 or code == 0xD2DC and self.props[AREA] not in SPOTS:
                raise CRASH
            self.point = x, y
        else:
            raise CRASH
        return OK

    def picture(self):
        now = time.time() - self.started
        light = np.roll(self.scene, int(14 * math.sin(now)), axis=1)
        value = self.props
        if value[MODE] in (M, 0x78053):
            top, bottom = value[TV] >> 16, value[TV] & 0xFFFF
            iso = value[ISO] & 0xFFFFFF
            more = math.log2((top / bottom if bottom else 1) * 125) - 2 * math.log2(value[AV] / 560) + math.log2((400 if iso == 0xFFFFFF else iso) / 400)
        else:
            more = value[COMP] / 1000
        meter = int(1000 * max(-5, min(5, more)))
        if meter != value[0xD1B5]:
            self.put(0xD1B5, meter)
        pixels = Image.fromarray((rec709(light * 2.0 ** max(-6, min(3, more))) * 255).astype(np.uint8)).resize((1024, 680))
        ratio = value.get(LOUPE, 0) >> 32
        x, y = self.point
        frames = b""
        if ratio:
            wide, high, middle = 10240 / ratio, 6800 / ratio, value[LOUPE] & 0xFFFFFFFF
            left, top = (middle >> 16) / 640 * 1024 - wide / 2, (middle & 0xFFFF) / 480 * 680 - high / 2
            left, top = min(max(0, left), 1024 - wide), min(max(0, top), 680 - high)
            pixels = pixels.resize(pixels.size, box=(left, top, left + wide, top + high))
        else:
            frames = struct.pack("<2H5I", 8, 2 if value[FOCUS] == 2 else 1, 0, x * 1024, y * 1024, 40960, 65536)
        data = io.BytesIO()
        pixels.save(data, "JPEG", quality=85)
        image = data.getvalue().ljust(len(data.getvalue()) + 127 & ~127, b"\xff")
        block = lambda frames: struct.pack("<2IH6x", 655360, 491520, len(frames) // 24) + frames
        facts = struct.pack("<H14x", 0x68) + struct.pack("<2I3i4x", 2, 0, 0, 0, 32767) + block(b"") + block(frames) + block(b"") + block(b"")
        return struct.pack("<4I", 136 + len(facts), len(image), 136, len(facts)) + bytes(120) + facts + image

    def content(self, one):
        """A photo in the list of a newer camera."""
        when, clip = one["seconds"] * 1000, one["names"][0][0] == "C"
        data = struct.pack("<7I4QiIII", 4 if clip else 1, one["id"], 0 if clip else 100, 0 if clip else one["id"] - 0x20001, 0, 0, 1, when - 7200000, when - 7200000, when, when, one["stars"], 0, 0, 3)
        data += b"abc" + struct.pack("<I", len(one["files"]))
        for number, (name, (body, _)) in enumerate(zip(one["names"], one["files"]), 1):
            path = ("A:/PRIVATE/M4ROOT/CLIP/" if clip else "A:/DCIM/100MSDCF/") + name + "\0"
            data += struct.pack("<H2xI", number, len(path)) + path.encode() + struct.pack("<IQ32x", {"JPG": 0x3801, "ARW": 0xB101}.get(name[-3:], 0xB982), len(body))
            data += struct.pack("<3I", 1, WIDTH, HEIGHT) if not clip else struct.pack("<I", 0)
            data += struct.pack("<20I", 1, *range(19)) + struct.pack("<5I", 1, *range(4)) if name[-3:] == "MP4" else bytes(8)
        return data

    def run(self, op, p, data):
        """An answer: a code, and data if there is any."""
        self.tick()
        few = [0x1001, 0x1002, 0x1003, 0x1004, 0x1007, 0x1008, 0x1009, 0x100A, 0x100B, 0x9201, 0x9202, 0x9205, 0x9207, 0x9209, 0x9211, 0x9212]
        more = [] if self.old else [0x923B, 0x923C, 0x923D, 0x923E, 0x9250]
        if op == 0x1001:
            return OK, (struct.pack("<HIH", 100, 0x11, 100) + text("Sony PTP Extensions") + b"\0\0" + codes(few + more) + codes([]) * 4
                        + text("Sony Corporation") + text("ILCE-7M3" if self.old else self.greeting) + text("3.00") + text("0123456789"))
        if op in (0x1002, 0x1003):
            self.phase, self.showed, self.listed = 0, False, False
            return OK, None
        if op not in few + more:
            return UNSUPPORTED, None
        if op == 0x9201:
            if p[0] != self.phase + 1:
                raise CRASH
            self.phase = p[0]
            return OK, bytes(8)
        if op == 0x9202:
            if self.phase != 2 or self.old and p[0] != 200:
                return BAD_PARAMETER, None
            return OK, struct.pack("<H", p[0]) + codes(list(self.props)) + codes([0xD2C1, 0xD2C2])
        if self.phase != 3:
            return DENIED, None
        if self.transfer and (op in (0x9205, 0x9207) or p[:1] == (LIVE,)):
            return DENIED, None  # its screen says that it is busy with the files
        if op == 0x9209:
            some = sorted(self.changed if p and p[0] else self.props)
            self.changed = set()
            strange = struct.pack("<HHBB", 0xD278, 0xFFFF, 0, 1) + b"\0" + bytes([4]) + "http".encode("utf-16-le") + b"\0"  # a text without its end
            strange += struct.pack("<HHBB", 0xD2FF, 0x4004, 0, 1) + struct.pack("<I", 0) + struct.pack("<I2H", 2, 7, 8) + b"\0"  # and a list
            return OK, struct.pack("<Q", len(some) + 2) + strange + b"".join(self.describe(code) for code in some)
        if op == 0x9205:
            return self.write(p[0], data), None
        if op == 0x9207:
            return self.control(p[0], data), None
        if op == 0x1008 and p[0] == LIVE:
            self.showed = True
            return OK, bytes(60)
        if op == 0x1009 and p[0] == LIVE:
            self.polls += 1
            return (OK, self.picture()) if self.showed and self.polls % 5 else (BAD_HANDLE if self.polls % 2 else DENIED, None)
        if op in more:
            return self.photos(op, p)
        if op == 0x9212:
            self.transfer = p == (2, 1, 0)
            return OK, None
        return self.objects(op, p)

    def photos(self, op, p):
        """The files of a newer camera."""
        if op in (0x923B, 0x923C):
            slot = p[0] if op == 0x923B else p[3]
            some = self.contents.get(slot)
            if some is None:
                return BAD_PARAMETER, None
            if op == 0x923B:
                return OK, struct.pack("<I", len(some)) + b"".join(struct.pack("<Q", one["seconds"] * 1000) for one in some)
            if not some or p[2] != 100 or p[4] != 0:
                raise CRASH
            after = p[0] | p[1] << 32
            page = [one for one in some if one["seconds"] * 1000 - 7200000 > after][:100]
            return OK, struct.pack("<IQ", 100, 0).ljust(0x90, b"\0") + struct.pack("<I", len(page)) + b"".join(map(self.content, page))
        slot = p[1] if op == 0x9250 else p[1] >> 24
        one = next((one for one in self.contents[slot] if one["id"] == p[0]), None)
        if one is None:
            return BAD_PARAMETER, None
        if op == 0x9250:
            self.contents[slot].remove(one)
            return OK, None
        at = (p[1] & 0xFFFFFF) - 1
        body, thumb = one["files"][at]
        if op == 0x923E:
            return OK, b"\0\0\0\x1cftypheix" if one["names"][at].endswith("HIF") else thumb
        start, size = p[2] | p[3] << 32, p[4] & 0x7FFFFFFF
        if start + size > len(body) or (start + size == len(body)) != bool(p[4] >> 31):
            return BAD_PARAMETER, None
        return OK, body[start:start + size]

    def objects(self, op, p):
        """The files in the way of the standard, while the camera shows nothing else."""
        if not self.transfer:
            return NO_CARD, None
        if op == 0x1004:
            return OK, struct.pack("<2I", 1, 0x10001)
        files = {0x8000 + 4 * one["id"] + at: (one, at) for one in self.contents[1] for at in range(len(one["files"])) if one["files"][at]}
        if op == 0x1007:
            self.listed = True
            inside = [1] if p[2] == 0xFFFFFFFF else [2] if p[2] == 1 else list(files) if p[2] == 2 else []
            return OK, struct.pack(f"<I{len(inside)}I", len(inside), *inside)
        if not self.listed:
            raise CRASH
        if p[0] in (1, 2):
            return OK, struct.pack("<IHHI", 0x10001, FOLDER, 0, 0) + bytes(40) + text("DCIM" if p[0] == 1 else "100MSDCF") + text("") * 3
        if p[0] not in files:
            return BAD_HANDLE, None
        one, at = files[p[0]]
        body, thumb = one["files"][at]
        if op == 0x1008:
            when = time.strftime("%Y%m%dT%H%M%S", time.gmtime(one["seconds"]))
            return OK, struct.pack("<IHHI", 0x10001, 0x3801, 0, len(body)) + bytes(40) + text(one["names"][at]) + text(when) + text(when) + text("")
        if op == 0x100A:
            return OK, thumb
        if op == 0x100B:
            one["files"][at] = None
            return OK, None
        if op == 0x9211:
            start = p[1] | p[2] << 32
            return OK, body[start:start + p[3]]
        return UNSUPPORTED, None


def main():
    options = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    common_options(options)
    options.add_argument("--old", action="store_true")
    options.add_argument("--movie", action="store_true")
    options.add_argument("--hold", action="store_true")
    options = options.parse_args()
    serve(Camera(options.old, options.movie, options.hold), options)


if __name__ == "__main__":
    main()
