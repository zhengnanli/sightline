#!/usr/bin/env python3
"""A Canon EOS made of software, to test Sightline without the camera.

It speaks PTP/IP on port 15740 and has live view, settings, video, focus, events and a card with files.
It is written from the protocol notes in docs/canon.md, and not from the code of the app.

    tools/fake_eos.py            a mirrorless camera that is connected as to a phone, with CR3 files
    tools/fake_eos.py --old      a DSLR that takes only the way of a computer, with CR2 files
    tools/fake_eos.py --movie    starts with the dial on movie
    tools/fake_eos.py --dial     the mode is on a dial until the phone turns that off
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

OK, UNSUPPORTED, BAD_HANDLE, DENIED, BUSY, BAD_VALUE, NOT_READY = 0x2001, 0x2005, 0x2009, 0x200F, 0x2019, 0x201C, 0xA102
FOLDER, WIDTH, HEIGHT = 0x3001, 6000, 4000
AV, TV, ISO, COMP, MODE, DRIVE, AF, WB, KELVIN, FORMAT = 0xD101, 0xD102, 0xD103, 0xD104, 0xD105, 0xD106, 0xD108, 0xD109, 0xD10A, 0xD120
GATE, OUTPUT, LIVE, RECORD, SHOTS, TARGET = 0xD136, 0xD1B0, 0xD1B1, 0xD1B8, 0xD11B, 0xD11C
MOVIE = 0x14

thirds = lambda first, last: [code for code in range(first, last + 1) if code % 8 in (0, 3, 5)]
FINE, RAW = (0x10, 1, 0, 3), (0x10, 6, 0, 4)


def properties():
    """The value and the values that the camera takes."""
    return {
        AV: (0x30, thirds(0x20, 0x50)), TV: (0x70, thirds(0x10, 0xA0)), ISO: (0x58, [0] + thirds(0x48, 0x90)),
        COMP: (0, [code & 0xFF for code in thirds(-24, 24)]), MODE: (3, [0, 1, 2, 3, 4, 0x37]), DRIVE: (0, [0, 5, 4, 0x12, 0x10, 0x11]),
        0xD107: (3, [3, 4, 1, 5]), AF: (0, [0, 1, 3]), WB: (0, [0, 23, 1, 8, 2, 3, 4, 5, 6, 9]), KELVIN: (5200, []),
        0xD110: (0x81, [0x87, 0x81, 0x82, 0x83, 0x88, 0x84, 0x85, 0x86, 0x21, 0x22, 0x23]), FORMAT: ((2, *RAW, *FINE), [(1, *FINE), (1, *RAW), (2, *RAW, *FINE), (1, 0x10, 6, 0, 3)]),
        0xD111: (4, []), SHOTS: (812, []), TARGET: (4, [2, 4]), GATE: (1, []), OUTPUT: (0, []), LIVE: (0, [0, 1]), RECORD: (0, []),
        0xD1BA: (1, [10, 1, 5, 6, 4, 14]), 0xD229: (1, [0, 4, 1, 2, 3]), 0xD21A: (0, [0, 3]), 0xD1D3: (0, []),
    }


words = lambda value: value if isinstance(value, tuple) else (value,)
box = lambda kind, data: struct.pack(">I", len(data) + 8) + kind + data


def notes(sharp):
    """The focus points, the second of three is sharp. They count from the middle, and up."""
    x, y = int(sharp[0] - WIDTH / 2), int(HEIGHT / 2 - sharp[1])
    points = struct.pack("<8H", 56, 2, 3, 3, WIDTH, HEIGHT, WIDTH, HEIGHT) + struct.pack("<12h", 400, 400, 400, 300, 300, 300, 0, x, 900, 0, y, 700) + struct.pack("<2H", 2, 2)
    return points


def tiff(orientation, points, thumb):
    """The EXIF of a JPEG: the notes of Canon are a directory without a head, and their places count from the start of the TIFF."""
    return (b"II*\0" + struct.pack("<I", 8) + directory([(0x0112, 1, orientation), (0x8769, 1, 68)], 38)
            + directory([(0x0201, 1, 104 + len(points)), (0x0202, 1, len(thumb))]) + directory([(0x927C, 18 + len(points), 86)]) + directory([(0x26, len(points) // 2, 104, 3)]) + points + thumb)


def cr2_file(picture, stars, orientation, sharp):
    thumb, large, points, xmp = jpeg(picture, 160), jpeg(picture, 1600), notes(sharp), (XMP % stars).encode()
    first = 16
    second = first + 2 + 12 * 6 + 4
    exif = second + 30
    maker = exif + 18
    data = maker + 18
    places = np.cumsum([data, len(points), len(xmp), len(thumb)])
    return (b"II*\0" + struct.pack("<I", first) + b"CR\2\0" + bytes(4)
            + directory([(0x0103, 1, 6), (0x0111, 1, places[3]), (0x0112, 1, orientation), (0x0117, 1, len(large)), (0x02BC, len(xmp), places[1]), (0x8769, 1, exif)], second)
            + directory([(0x0201, 1, places[2]), (0x0202, 1, len(thumb))]) + directory([(0x927C, 18 + len(points), maker)])
            + directory([(0x26, len(points) // 2, places[0], 3)]) + points + xmp + thumb + large + bytes(range(256)) * 6000)


def cr3_file(picture, stars, orientation, sharp):
    points, thumb, screen, large = notes(sharp), jpeg(picture, 160), jpeg(picture, 1200), jpeg(picture, 1600)
    head = b"II*\0" + struct.pack("<I", 8)
    canon = (bytes.fromhex("85c0b687820f11e08111f4ce462b6a48") + box(b"CNCV", b"CanonCR3_001/00.11.00/00.00.00")
             + box(b"CMT1", head + directory([(0x0112, 1, orientation)])) + box(b"CMT3", head + directory([(0x26, len(points) // 2, 26, 3)]) + points)
             + box(b"THMB", struct.pack(">I2HI2H", 0, 160, 120, len(thumb), 1, 0) + thumb))

    def track(size, place):
        table = box(b"stbl", box(b"stsd", bytes(8)) + box(b"stsz", struct.pack(">4I", 0, 0, 1, size)) + box(b"free", b"") + box(b"co64", struct.pack(">2IQ", 0, 1, place)))
        return box(b"trak", box(b"tkhd", bytes(84)) + box(b"mdia", box(b"mdhd", bytes(24)) + box(b"minf", box(b"vmhd", bytes(12)) + table)))

    raw = b"\xff\x01" + bytes(range(256)) * 6000
    behind = (box(b"uuid", bytes.fromhex("be7acfcb97a942e89c71999491e3afac") + (XMP % stars).encode().ljust(2000))
              + box(b"uuid", bytes.fromhex("eaf42b5e1c984b88b9fbb7dc406e4d16") + struct.pack(">2I", 0, 1)
                    + box(b"PRVW", struct.pack(">I3HI", 0, 1, 1200, 675, len(screen)) + bytes(2) + screen)))
    front = lambda place: box(b"ftyp", b"crx \0\0\0\1crx isom") + box(b"moov", box(b"uuid", canon) + box(b"mvhd", bytes(100)) + track(len(large), place) + track(len(raw), place + len(large)))
    return front(len(front(0)) + len(behind) + 8) + behind + box(b"mdat", large + raw)


def video_file(picture):
    canon = bytes.fromhex("85c0b687820f11e08111f4ce462b6a48") + box(b"CNCV", b"CanonMP4") + box(b"CNTH", box(b"CNDA", jpeg(picture, 160)))
    return box(b"ftyp", b"mp42" + bytes(12)) + box(b"moov", box(b"uuid", canon) + box(b"mvhd", bytes(100))) + box(b"mdat", bytes(range(256)) * 12000)


class Camera:
    greeting = "EOSR6m2_1A2B3C"

    def __init__(self, old, movie, dial):
        self.old, self.dial, self.has_dial, self.scene, self.started = old, dial, dial, scene(), time.time()
        self.props = {code: value for code, (value, _) in properties().items()}
        self.lists = {code: choices for code, (_, choices) in properties().items() if choices}
        if movie:
            self.props[MODE], self.props[LIVE] = MOVIE, 2
        if dial:
            self.lists[MODE] = []
        if old:
            del self.props[GATE]
        self.remote = self.way = 0
        self.events, self.fresh, self.asked, self.turned = [], False, set(), False
        self.zoom, self.corner, self.focus, self.focused_at = 1, (0, 0), (WIDTH // 2, HEIGHT // 2), 0.0
        self.pressed, self.pressed_at, self.taken, self.polls = 0, 0.0, 0, 0
        self.facts, self.meter = 0, None
        self.files, self.number = {}, 0
        self.folders = {(card, 0x80000000 + card): [(0x90000000 + card, "100CANON")] for card in (1, 2)}
        raw = "CR2" if old else "CR3"
        for number, (name, stars) in enumerate([("IMG_0411.HIF", 0), ("IMG_0412.JPG", 0), (f"IMG_0412.{raw}", 4), ("MVI_0413.MP4", 0), ("IMG_0414.JPG", 5),
                                                (f"IMG_0415.{raw}", 0), ("IMG_0416.JPG", 0), ("IMG_0417.JPG", 0)]):
            self.add(name, (2026, 12, 28 + number // 4, 10 + number, 21, 0), stars)
        self.events.clear()  # these files are old

    # The card

    def add(self, name, date, stars=0):
        self.number = int(name[4:8])
        tint = np.array([1 + 0.5 * math.sin(self.number), 1.0, 1 + 0.5 * math.cos(self.number * 1.7)])
        picture = Image.fromarray((rec709(self.scene * tint * 0.9) * 255).astype(np.uint8))
        kind, orientation = name[9:], 8 if self.number == 416 else 1  # one stands on its side
        sharp = 1500, 1000
        data = (jpeg_file(picture, stars, tiff(orientation, notes(sharp), jpeg(picture, 160))) if kind == "JPG" else cr2_file(picture, stars, orientation, sharp) if kind == "CR2"
                else cr3_file(picture, stars, orientation, sharp) if kind == "CR3" else video_file(picture) if kind == "MP4"
                else box(b"ftyp", b"heix" + bytes(12)) + box(b"meta", bytes(400)) + box(b"mdat", bytes(range(256)) * 2000))
        code = {"JPG": 0x3801, "CR2": 0xB103, "CR3": 0xB108, "MP4": 0xB982, "HIF": 0xB10B}[kind]
        for card in (1, 2) if kind != "MP4" else (1,):
            handle = 0x91000000 + card * 0x100000 + self.number * 16 + len(kind) + ord(kind[-1]) % 8
            self.files[handle] = dict(name=name, code=code, seconds=calendar.timegm(date), data=data, card=card, thumb=jpeg(picture, 160))
            self.event(0xC1A7, struct.pack("<2I", handle, card << 16 | 1) + struct.pack("<HHIQI", code, 0, 0, len(data), 0) + name.encode().ljust(16, b"\0"))

    def shoot(self):
        raw = "CR2" if self.old else "CR3"
        kinds = [{1: "JPG", 6: raw}[self.props[FORMAT][2 + 4 * at]] for at in range(self.props[FORMAT][0])]
        number = self.number + 1
        for kind in kinds:
            self.add(f"IMG_{number:04}.{kind}", time.gmtime())
        self.taken += 1
        self.put(SHOTS, self.props[SHOTS] - 1)

    # The properties and the events

    def event(self, code, payload):
        self.events.append(struct.pack("<2I", len(payload) + 8, code) + payload)

    def put(self, code, value):
        self.props[code] = value
        self.event(0xC189, struct.pack(f"<I{len(words(value))}I", code, *words(value)))

    def offer(self, code):
        choices = self.lists.get(code, [])
        self.event(0xC18A, struct.pack("<3I", code, 3, len(choices)) + b"".join(struct.pack(f"<{len(words(c))}I", *words(c)) for c in choices))

    def write(self, code, value):
        if self.fresh:
            return BUSY  # it still wants to tell its values
        if code not in self.props:
            return 0x200A
        if code == OUTPUT and value and not self.props[LIVE]:
            raise ConnectionError  # as a 6D Mark II does
        if code == MODE and self.dial or code in self.lists and value not in self.lists[code]:
            return BAD_VALUE
        if code == RECORD:
            if value == 4 and not (self.live and self.props[MODE] == MOVIE):
                return BUSY
            if value == 0 and self.props[RECORD] == 4:
                self.add(f"MVI_{self.number + 1:04}.MP4", time.gmtime())
        if code == GATE and not value and self.asked >= {0xD1A6, 0xD169, 0xD16A, 0xD16B, 0xD1AF}:
            self.turned = True
        if code == GATE and value:
            self.asked, self.turned = set(), False
        self.put(code, value)
        if code == MODE:
            self.lists[AV] = [] if value in (0, 1) else thirds(0x20, 0x50)
            self.lists[TV] = [] if value in (0, 2) else thirds(0x10, 0xA0)
            self.offer(AV), self.offer(TV)
        return OK

    @property
    def live(self):
        return bool(self.props[OUTPUT] & (2 if self.way == 1 else 8)) and (self.way == 1 or self.turned)

    def picture(self):
        """Pieces with their size and number. The JPEG is number 1 for a computer, and 11 for a phone."""
        now = time.time() - self.started
        light = np.roll(self.scene, int(14 * math.sin(now)), axis=1)
        stops = (self.props[ISO] or 0x58) - 0x58 - (self.props[TV] - 0x70) - (self.props[AV] - 0x30) if self.props[MODE] in (3, MOVIE) else struct.unpack("b", bytes([self.props[COMP] & 0xFF]))[0]
        meter = max(-30, min(30, round(stops * 10 / 8)))
        if self.facts and meter != self.meter:
            self.meter = meter
            sizes = {0x01: 2, 0x02: 7, 0x04: 9, 0x08: 7, 0x10: 4, 0x20: 6, 0x40: 8}
            facts = b"".join(bytes(size) if bit < 0x40 else struct.pack("<2Bb5x", 1, 1, meter) for bit, size in sizes.items() if self.facts & bit)
            self.event(0xC1A5, struct.pack("<I2H", len(facts) + 8, self.facts, 0) + facts)
        pixels = Image.fromarray((rec709(light * 2.0 ** min(3, stops / 8)) * 255).astype(np.uint8)).resize((960, 640))
        if self.zoom > 1:
            one = pixels.width / WIDTH
            x, y = self.corner[0] * one, self.corner[1] * one
            pixels = pixels.resize(pixels.size, box=(x, y, x + pixels.width / self.zoom, y + pixels.height / self.zoom))
        data = io.BytesIO()
        pixels.save(data, "JPEG", quality=85)
        piece = lambda number, payload: struct.pack("<2I", len(payload) + 8, number) + payload
        x, y = self.focus
        state = 1 if time.time() - self.focused_at < 2 else 0x10
        return (piece(0xFFFFFFFF, bytes(52)) + piece(1 if self.way == 1 else 11, data.getvalue()) + piece(4, struct.pack("<I", self.zoom)) + piece(5, struct.pack("<2I", *self.corner))
                + piece(8, struct.pack("<13I", 2, state, 1, x - 200, y - 150, 400, 300, 0, 1, 0, 0, 0, 0)) + piece(14, struct.pack("<2I", WIDTH, HEIGHT)))

    @property
    def seconds(self):
        """The time of the shutter, if it is long enough to wait for it."""
        seconds = 2 ** ((0x38 - self.props[TV]) / 8)
        return seconds if seconds >= 1 else 0

    def press(self):
        """The button is down. It takes 0.4 seconds to focus, and then the photo comes."""
        if self.pressed & 2 and time.time() - self.pressed_at > 0.4 + self.seconds + 0.1 * self.taken and (self.props[DRIVE] in (4, 5, 0x12) or not self.taken):
            self.shoot()

    def run(self, op, p, data):
        """An answer: a code, and data if there is any."""
        self.press()
        few = [0x1001, 0x1002, 0x1003, 0x1007, 0x1008, 0x100A, 0x100B, 0x101B, 0x9101, 0x9107, 0x9110, 0x9114, 0x9115, 0x9116]
        more = [0x911D, 0x9127, 0x9128, 0x9129, 0x9153, 0x9154, 0x9158, 0x9159, 0x915B, 0x9160] + ([0x9109] if self.old else [0x9105, 0x910A, 0x913D, 0x9173, 0x9174]) + ([0x9088] if self.has_dial else [])
        if op == 0x1001:
            return OK, (struct.pack("<HIH", 100, 11, 100) + text("") + b"\0\0" + codes(few + more if self.remote else few) + codes([]) * 4
                        + text("Canon.Inc") + text("Canon EOS 6D Mark II" if self.old else "Canon EOS R6m2") + text("3-1.5.0") + text("0123456789"))
        if op in (0x1002, 0x1003):
            self.remote = self.way = 0
            return OK, None
        if op == 0x9114:
            if p[0] == 0x15 and self.old:
                return UNSUPPORTED, None
            self.remote = p[0]
            self.way = {0: 0, 1: 1}.get(p[0], 2)
            return OK, None
        if not self.remote or op not in few + more:
            return UNSUPPORTED, None
        if op == 0x9115:
            self.fresh = True
            for code in self.props:
                self.put(code, self.props[code])
                self.offer(code)
            self.event(0xC1A5, bytes(40))  # one that nobody knows
            return OK, None
        if op == 0x9116:
            now, self.events = self.events[:30], self.events[30:]
            self.fresh = self.fresh and bool(now)
            return OK, b"".join(now) + struct.pack("<2I", 8, 0)
        if op == 0x9110:
            size, code = struct.unpack_from("<2I", data)
            value = struct.unpack_from(f"<{(size - 8) // 4}I", data, 8)
            return (self.write(code, value if code == FORMAT else value[0]) if size == len(data) else BAD_VALUE), None
        if op == 0x9127:
            if self.props.get(GATE) == 1:
                self.asked.add(p[0])
            return OK, None
        if op == 0x911D:
            return OK, None
        if op == 0x9088:
            self.dial = not p[0]
            self.lists[MODE] = [] if self.dial else [0, 1, 2, 3, 4, 0x37]
            self.offer(MODE)
            return OK, None
        if op == 0x913D:
            self.facts, self.meter = p[0], None
            return OK, None
        if op == 0x9153:
            self.polls += 1
            exposes = self.seconds and self.pressed & 2 and not self.taken and time.time() - self.pressed_at > 0.4
            if exposes or not self.live or not p[1] or self.polls % 8 == 0:
                return NOT_READY, None
            return OK, self.picture()
        if op == 0x9158:
            self.zoom = p[0]
            return (OK if p[0] in (1, 5, 10) and self.live else BAD_VALUE), None
        if op == 0x9159:
            self.corner = p[0], p[1]
            return OK, None
        if op == 0x915B:
            self.focus = p[1], p[2]
            return (OK if p[0] == 3 and p[1] < WIDTH and p[2] < HEIGHT else BAD_VALUE), None
        if op == 0x9154:
            self.focused_at = time.time()
            return OK, None
        if op == 0x9160:
            return OK, None
        if op == 0x9128:
            if self.props[TARGET] == 4 or self.props[MODE] == MOVIE:
                return DENIED, None
            self.pressed, self.pressed_at, self.taken = self.pressed | p[0], time.time(), 0
            return OK, None
        if op == 0x9129:
            self.pressed &= ~p[0]
            return OK, None
        if op == 0x9101:
            return OK, struct.pack("<4I", 3, 0x10001, 0x20001, 0x30000)  # and a slot without a card
        if op in (0x9109, 0x9173, 0x1007):
            card, folder = p[0] >> 16, p[2] if op == 0x1007 else p[1]
            top = folder == 0xFFFFFFFF
            inside = ([(0x80000000 + card, "DCIM", FOLDER, 0, 0), (0x81000000 + card, "MISC", FOLDER, 0, 0)] if top else [(0x90000000 + card, "100CANON", FOLDER, 0, 0)] if folder == 0x80000000 + card
                      else [(handle, file["name"], file["code"], len(file["data"]), file["seconds"]) for handle, file in self.files.items() if file["card"] == card] if folder == 0x90000000 + card else [])
            if op == 0x1007:
                return OK, struct.pack(f"<{1 + len(inside)}I", len(inside), *(one[0] for one in inside))
            entries = []
            for handle, name, code, size, seconds in inside:
                long = op == 0x9173
                body = struct.pack("<2IH2xI4x", handle, p[0], code, 0) + struct.pack("<Q" if long else "<I", size) + struct.pack("<I4x", 0 if top else folder)
                entries.append(struct.pack("<I", len(body) + 4 + 20) + body + name.encode().ljust(16, b"\0") + struct.pack("<I", seconds))
            return OK, struct.pack("<I", len(entries)) + b"".join(entries)
        file = self.files.get(p[0]) if p else None
        if file is None:
            return BAD_HANDLE, None
        if op == 0x1008:
            when = time.strftime("%Y%m%dT%H%M%S", time.gmtime(file["seconds"]))
            return OK, struct.pack("<IHHI", file["card"] << 16 | 1, file["code"], 0, len(file["data"])) + bytes(40) + text(file["name"]) + text(when) + text(when) + text("")
        if op in (0x9105, 0x100B):
            del self.files[p[0]]
            return OK, None
        if op == 0x9107:
            return OK, file["data"][p[1]:p[1] + p[2]]
        if op == 0x910A:
            return OK, tiff(1, b"", file["thumb"])
        return UNSUPPORTED, None


def main():
    options = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    common_options(options)
    options.add_argument("--old", action="store_true")
    options.add_argument("--movie", action="store_true")
    options.add_argument("--dial", action="store_true")
    options = options.parse_args()
    serve(Camera(options.old, options.movie, options.dial), options)


if __name__ == "__main__":
    main()
