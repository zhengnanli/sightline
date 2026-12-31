#!/usr/bin/env python3
"""A Nikon camera that asks a phone for its location over Bluetooth, on this computer (BlueZ, and pycryptodome for Blowfish).

    fake_zf_bluetooth.py             wants to be paired
    fake_zf_bluetooth.py 01aabbcc    looks for the phone with this number again

It prints each message. It hides the place unless SHOW=1 is set. It has no classic Bluetooth pairing.
"""
import os
import sys

import dbus
import dbus.mainloop.glib
import dbus.service
from Crypto.Cipher import Blowfish
from gi.repository import GLib

UUID = "0000%s-3dd4-4255-8d62-6dc7b9bd5561"
KEY = bytes.fromhex("ffffaa5511223300")
SALT = bytes.fromhex("24471f118b5ea1fc")
NAME = "Z f_0000001"
PROPERTIES, MANAGER = "org.freedesktop.DBus.Properties", "org.freedesktop.DBus.ObjectManager"
THEIRS = os.urandom(8)
number = bytes.fromhex(sys.argv[1]) if len(sys.argv) > 1 else None


def seal(message):
    return Blowfish.new(KEY, Blowfish.MODE_CBC, bytes(range(1, 9))).encrypt(message)[-8:]


class Thing(dbus.service.Object):
    def __init__(self, bus, path, interface, properties):
        super().__init__(bus, path)
        self.path, self.interface, self.properties = path, interface, properties

    @dbus.service.method(PROPERTIES, in_signature="s", out_signature="a{sv}")
    def GetAll(self, _):
        return dbus.Dictionary(self.properties, signature="sv")

    @dbus.service.signal(PROPERTIES, signature="sa{sv}as")
    def PropertiesChanged(self, interface, changed, gone):
        pass

    @dbus.service.method("org.bluez.LEAdvertisement1")
    def Release(self):
        pass


class Characteristic(Thing):
    def __init__(self, bus, short, flags, written=None):
        super().__init__(bus, "/fake/s/c" + short, "org.bluez.GattCharacteristic1",
                         {"UUID": UUID % short, "Service": dbus.ObjectPath("/fake/s"), "Flags": dbus.Array(flags, signature="s")})
        self.written = written

    def say(self, message):
        self.PropertiesChanged(self.interface, {"Value": dbus.Array(message, signature="y")}, [])
        return False

    @dbus.service.method("org.bluez.GattCharacteristic1", in_signature="aya{sv}")
    def WriteValue(self, value, options):
        self.written(bytes(value))

    @dbus.service.method("org.bluez.GattCharacteristic1")
    def StartNotify(self):
        print("listens to", self.path[-4:], flush=True)

    @dbus.service.method("org.bluez.GattCharacteristic1")
    def StopNotify(self):
        pass


class Everything(dbus.service.Object):
    def __init__(self, bus, things):
        super().__init__(bus, "/fake")
        self.things = things

    @dbus.service.method(MANAGER, out_signature="a{oa{sa{sv}}}")
    def GetManagedObjects(self):
        return {dbus.ObjectPath(t.path): {t.interface: dbus.Dictionary(t.properties, signature="sv")} for t in self.things}


def handshake(message):
    global ours
    print("handshake", message[0], len(message), "bytes, number", message[9:13].hex() if message[0] == 1 else "", flush=True)
    if message[0] == 1:
        ours = message[1:9]
        GLib.timeout_add(50, hands.say, b"\2" + THEIRS + seal(SALT + THEIRS + ours))
    elif message == b"\3" + ours + seal(SALT + ours + THEIRS):
        GLib.timeout_add(50, hands.say, b"\4" + THEIRS + b"12345678")
        GLib.timeout_add(100, done.say, b"\1\0")
    else:
        print("WRONG PROOF", flush=True)


def place(message):
    good = len(message) == 41 and message[:2] == b"\x7f\0" and message[24:31] == b"\1WGS-84"
    shown = message.hex() if os.environ.get("SHOW") else message[12:31].hex() + " (without the place)"
    print("place", len(message), "good" if good else "WRONG", shown, flush=True)


dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
bus = dbus.SystemBus()
hands = Characteristic(bus, "2000", ["write", "indicate"], handshake)
done = Characteristic(bus, "2008", ["notify"])
things = [
    Thing(bus, "/fake/s", "org.bluez.GattService1", {"UUID": UUID % "de00", "Primary": True}), hands, done,
    Characteristic(bus, "2002", ["write"], lambda m: print("name", m, flush=True)), Characteristic(bus, "2007", ["write"], place),
]
everything = Everything(bus, things)
call = {"Type": "peripheral", "LocalName": NAME, "MinInterval": dbus.UInt32(100), "MaxInterval": dbus.UInt32(150)}  # ms, else 1280
if number:
    call["ManufacturerData"] = dbus.Dictionary({dbus.UInt16(0x0399): dbus.Array(number + b"\0", signature="y")}, signature="qv")
else:
    call["ServiceUUIDs"] = dbus.Array([UUID % "de00"], signature="s")
advertisement = Thing(bus, "/fake/a", "org.bluez.LEAdvertisement1", call)
adapter = bus.get_object("org.bluez", "/org/bluez/hci0")
loop = GLib.MainLoop()
fail = lambda e: (print("BlueZ:", e, flush=True), loop.quit())
nothing = dbus.Dictionary({}, signature="sv")
dbus.Interface(adapter, "org.bluez.GattManager1").RegisterApplication(dbus.ObjectPath("/fake"), nothing, reply_handler=lambda: print("ready", flush=True), error_handler=fail)
dbus.Interface(adapter, "org.bluez.LEAdvertisingManager1").RegisterAdvertisement(dbus.ObjectPath("/fake/a"), nothing, reply_handler=lambda: print("calls", flush=True), error_handler=fail)
loop.run()
