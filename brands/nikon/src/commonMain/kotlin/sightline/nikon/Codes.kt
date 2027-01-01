package sightline.nikon

/**
 * Codes of the Nikon Z cameras. Sources: ptp.h of libgphoto2 (LGPL), and the protocol notes of OpenZCine
 * (Apache 2.0). See docs/nikon.md.
 */
internal object NikonOp {
    const val GetVendorStorageIds = 0x9209
    const val DeviceReady = 0x90C8
    const val ChangeCameraMode = 0x90C2
    const val AfDrive = 0x90C1
    const val GetPicCtrlData = 0x90CC
    const val SetPicCtrlData = 0x90CD
    const val DeletePicCtrl = 0x90CE
    const val GetPicCtrlCapability = 0x90CF
    const val StartLiveView = 0x9201
    const val EndLiveView = 0x9202
    const val ChangeAfArea = 0x9205
    const val Capture = 0x9207
    const val StartMovie = 0x920A
    const val EndMovie = 0x920B
    const val GetEvents = 0x941C
    const val GetObjectSize = 0x9421
    const val GetLiveImage = 0x9428
    const val GetPartialObject = 0x9431
    const val ChangeApplicationMode = 0x9435
    const val TerminateCapture = 0x920C
    const val GetObjectsMetaData = 0x9434
    const val ConfirmPairing = 0x935A
    const val GetLongPropDesc = 0x943A
    const val SetLongPropValue = 0x943C
    const val GetPairingInfo = 0x952B
}

internal object NikonAnswer {
    const val NotLiveView = 0xA00B
}

internal object NikonEvent {
    const val MovieInterrupted = 0xC105
    const val MovieComplete = 0xC108
    const val MovieStarted = 0xC10A
    const val PictureControlTuned = 0xC10B
}

internal object NikonProp {
    const val Battery = 0x5001
    const val BurstNumber = 0x5018
    const val ShutterType = 0xD20D
    const val SilentMode = 0x1D011
    const val ExposureMode = 0x500E
    const val MovieProhibited = 0xD0A4
    const val LiveViewProhibited = 0xD1A4
    const val ExposurePreview = 0xD1A5
    const val VideoSelected = 0xD1A6
    const val LiveViewSize = 0xD1AC
    const val LiveViewCompression = 0xD1BC
    const val ZoomArea = 0xD1BD
    const val ShotsLeft = 0xD1F1
    const val AutoIso = 0xD054
    const val MovieAutoIso = 0xD0AD

    /** The ISO in use, also while the camera chooses it. */
    const val IsoNow = 0xD0B5

    /** In sixths of a stop, with a sign. It means nothing while [MeterRests] is 1. */
    const val Meter = 0xD1B1
    const val MeterRests = 0xD1B3
    const val MovieFileType = 0xD0AF
}

/** The bits of [NikonProp.MovieProhibited]. */
internal val whyNoMovie = mapOf(
    0 to "There is no card in the camera",
    1 to "The card has an error",
    2 to "The card is not formatted",
    3 to "The card is full",
    9 to "The camera still writes to the card",
    11 to "The card is write-protected",
    12 to "The camera shows an enlarged picture. Zoom out first",
    13 to "Turn the photo/video selector of the camera to video",
)

/** The bits of [NikonProp.LiveViewProhibited]. */
internal val whyNoLiveView = mapOf(
    8 to "The battery is empty",
    15 to "The camera still takes a picture",
    17 to "The camera is too hot",
    28 to "Check the lens or the mount adapter",
)
