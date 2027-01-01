package sightline.sony

/**
 * Codes of the Sony Alpha cameras. Sources: the protocol notes of alpha2go and simple-camera-remote, both from an a6700, and
 * ptp.h of libgphoto2 (LGPL). See docs/sony.md, which also says what a wrong command did to a real camera.
 */
internal object SonyOp {
    const val Connect = 0x9201
    const val GetExtDeviceInfo = 0x9202
    const val SetProp = 0x9205
    const val Control = 0x9207
    const val GetAllProps = 0x9209
    const val GetPartialLargeObject = 0x9211
    const val SetTransferMode = 0x9212
    const val GetDates = 0x923B
    const val GetContents = 0x923C
    const val GetContentData = 0x923D
    const val GetContentPicture = 0x923E
    const val DeleteContent = 0x9250
}

internal object SonyProp {
    const val Mode = 0x500E
    const val Aperture = 0x5007
    const val Shutter = 0xD20D
    const val Iso = 0xD21E
    const val FocusArea = 0xD22C

    /** 1 is not focused, 2 and 6 are focused, 3 and 7 found no focus. */
    const val FocusState = 0xD213
    const val Battery = 0xD218
    const val Recording = 0xD21D
    const val ShotsLeft = 0xD249

    /** In thousandths of a stop, with a sign. */
    const val Meter = 0xD1B5

    /** Where the photos go: 0x10 the card, 1 the link, 0x11 both. */
    const val Destination = 0xD222

    /** 0 while the dials of the camera decide, 1 while the phone does. */
    const val PriorityKey = 0xD25A

    /** 1 is the small live picture, 2 the better one. */
    const val LiveQuality = 0xD26A

    /** Ten times the ratio in the high 32 bits, and the middle of the part in the low ones: [NOWHERE] for no change of it. */
    const val Magnifier = 0xD254
    const val NOWHERE = 0xFFFFFFFFL

    /** 1 while the camera takes a touch from the phone. */
    const val CanTouch = 0xD284
}

/** Buttons and other things that have no value. For a button, 2 is down and 1 is up. */
internal object SonyControl {
    const val HalfPress = 0xD2C1
    const val FullPress = 0xD2C2
    const val Movie = 0xD2C8
    const val FocusPoint = 0xD2DC
    const val Touch = 0xD2E4
}

/** The only event that the driver needs: the camera took a photo. */
internal const val CAPTURED = 0xC206
