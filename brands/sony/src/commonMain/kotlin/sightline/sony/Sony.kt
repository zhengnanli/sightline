package sightline.sony

import sightline.camera.Brand
import sightline.camera.Camera
import sightline.camera.CameraMessage
import sightline.camera.Maker
import sightline.ptp.DeviceInfo
import sightline.ptp.PtpLink
import sightline.ptp.Reader
import sightline.ptp.must

object Sony : Brand {
    override val name = "Sony"
    override val maker: Maker get() = SonyMaker
    override val firstTime = listOf(
        "Put the phone and the camera in one network: on the camera, Network menu, Wi-Fi, Access Point Set. Outdoors, turn on the hotspot of the phone.",
        "In the Network menu, open Cnct./PC Remote, then PC Remote Function, and turn PC Remote on. The app of Sony must not be connected.",
        "In the Network menu, open Network Option, and turn Access Authentication off. Sightline cannot log in to the camera.",
        "Tap Find cameras here, and choose the camera. If it asks about this phone, press OK on the camera.",
    )

    override fun makes(device: DeviceInfo) = device.maker.contains("sony", ignoreCase = true)

    /** Three steps, with a question about the version before the last. The older cameras know only version 200. */
    override suspend fun start(link: PtpLink, device: DeviceInfo): Camera {
        if (listOf(SonyOp.Connect, SonyOp.GetExtDeviceInfo, SonyOp.GetAllProps).any { it !in device.operations }) {
            throw CameraMessage("The %1 does not let a phone control it this way. Turn on PC Remote in its Network menu", device.name)
        }
        link.must(SonyOp.Connect, 1, 0, 0)
        link.must(SonyOp.Connect, 2, 0, 0)
        val info = link.run(SonyOp.GetExtDeviceInfo, NEW).takeIf { it.ok } ?: link.must(SonyOp.GetExtDeviceInfo, OLD)
        link.must(SonyOp.Connect, 3, 0, 0)
        val version = if (info.data.size >= 2) Reader(info.data).u16().toLong() else OLD
        return SonyCamera(link, device, takesValues = version >= NEW).also { it.begin() }
    }

    private const val NEW = 300L
    private const val OLD = 200L
}
