package sightline.canon

/**
 * Codes of the Canon EOS cameras. Sources: ptp.h of libgphoto2 (LGPL), and the protocol notes of openeos-android and
 * rivet. See docs/canon.md.
 */
internal object CanonOp {
    const val SetModeDialDisable = 0x9088
    const val GetStorageIds = 0x9101
    const val DeleteObject = 0x9105
    const val GetPartialObject = 0x9107
    const val GetObjectInfoEx = 0x9109
    const val GetThumbEx = 0x910A
    const val SetPropValueEx = 0x9110
    const val SetRemoteMode = 0x9114
    const val SetEventMode = 0x9115
    const val GetEvent = 0x9116
    const val KeepDeviceOn = 0x911D
    const val RequestPropValue = 0x9127
    const val RemoteReleaseOn = 0x9128
    const val RemoteReleaseOff = 0x9129

    /** Chooses the facts of the screen of the camera that come as [CanonEvent.ScreenInfo]. */
    const val SetScreenInfo = 0x913D
    const val GetViewFinderData = 0x9153
    const val DoAf = 0x9154
    const val Zoom = 0x9158
    const val ZoomPosition = 0x9159
    const val TouchAfPosition = 0x915B
    const val AfCancel = 0x9160
    const val GetObjectInfoEx64 = 0x9173
    const val GetPartialObject64 = 0x9174
}

internal object CanonAnswer {
    const val NotReady = 0xA102
}

internal object CanonEvent {
    const val ObjectAdded = 0xC181
    const val ObjectAdded64 = 0xC1A7
    const val ObjectAdded64LongName = 0xC1B6
    const val PropValueChanged = 0xC189
    const val AvailListChanged = 0xC18A
    const val ScreenInfo = 0xC1A5
}

internal object CanonProp {
    const val Aperture = 0xD101
    const val Shutter = 0xD102
    const val Mode = 0xD105
    const val FocusMode = 0xD108
    const val WhiteBalance = 0xD109
    const val Kelvin = 0xD10A
    const val Battery = 0xD111
    const val ShotsLeft = 0xD11B
    const val CaptureDestination = 0xD11C
    const val ImageFormat = 0xD120

    /** Without a public name. The app of Canon turns it from 1 to 0 before the live picture starts, and back to 1 after it. */
    const val LiveViewGate = 0xD136

    /** Where the live picture goes: 1 is the screen of the camera, 2 a computer, 8 a phone. They add up. */
    const val EvfOutput = 0xD1B0

    /** 1 allows the live picture, and 2 means video. */
    const val EvfMode = 0xD1B1

    /** 0 when idle, 3 when ready for a video, 4 while the camera records to the card. */
    const val EvfRecordStatus = 0xD1B8

    /** The app of Canon asks for these before it writes 0 to the gate. A 6D Mark II sends no picture without that. */
    val beforeLiveView = listOf(0xD1A6, 0xD169, 0xD16A, 0xD16B, 0xD1AF)
}
