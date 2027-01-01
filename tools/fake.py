"""What the cameras made of software share: the network, the scene in front of the lens, and the pieces of a photo."""
import io
import socket
import struct
import threading
import time

import numpy as np


def text(value):
    return b"\0" if not value else bytes([len(value) + 1]) + (value + "\0").encode("utf-16-le")


def codes(values):
    return struct.pack(f"<I{len(values)}H", len(values), *values)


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
    """One directory of a TIFF, with values of four bytes, or of the type that comes last."""
    return (struct.pack("<H", len(entries)) + b"".join(struct.pack("<HHII", tag, *(kind or (4,)), count, value) for tag, count, value, *kind in entries)
            + struct.pack("<I", following))


XMP = "<x:xmpmeta><xmp:Rating>%d</xmp:Rating></x:xmpmeta>"


def jpeg_file(picture, stars, tiff):
    """A photo as a camera writes it: the EXIF, the text with the stars, and the picture."""
    segment = lambda kind, data: bytes([0xFF, kind]) + struct.pack(">H", len(data) + 2) + data
    return (b"\xff\xd8" + segment(0xE1, b"Exif\0\0" + tiff) + segment(0xE1, b"http://ns.adobe.com/xap/1.0/\0" + (XMP % stars).encode())
            + jpeg(picture, 1600)[2:])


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
            news, probed = getattr(camera, "news", []), time.time()
            while True:
                time.sleep(0.02)
                while news:
                    connection.sendall(packet(8, struct.pack("<HI", news.pop(0), 0)))
                if time.time() - probed > 2:  # like a camera does it
                    probed = time.time()
                    connection.sendall(packet(13))
                    if receive(connection)[0] != 14:
                        return
        if kind != 1:
            return
        print("hello from", payload[16:-4].decode("utf-16-le").rstrip("\0"), flush=True)
        connection.sendall(packet(2, struct.pack("<I", 1) + bytes(16) + (camera.greeting + "\0").encode("utf-16-le") + struct.pack("<I", 0x10000)))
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


def serve(camera, options):
    server = socket.create_server(("", options.port))
    print("port", server.getsockname()[1], flush=True)
    while True:
        connection, _ = server.accept()
        threading.Thread(target=talk, args=(connection, camera, options.delay), daemon=True).start()


def common_options(options):
    options.add_argument("--port", type=int, default=15740)
    options.add_argument("--delay", type=float, default=0.002, help="seconds before each answer")
