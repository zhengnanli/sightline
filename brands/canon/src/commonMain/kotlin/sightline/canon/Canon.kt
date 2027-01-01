package sightline.canon

import sightline.camera.Brand
import sightline.camera.Camera
import sightline.camera.CameraMessage
import sightline.camera.Maker
import sightline.ptp.DeviceInfo
import sightline.ptp.Op
import sightline.ptp.PtpLink
import sightline.ptp.must

object Canon : Brand {
    override val name = "Canon"
    override val maker: Maker get() = CanonMaker
    override val firstTime = listOf(
        "On the camera, open the Wi-Fi or Bluetooth menu, choose Connect to smartphone, then Add a device to connect to. Skip the QR code.",
        "Join the Wi-Fi of the camera with the phone. The camera shows its name and its password. A camera can also join the network or the hotspot that the phone is in.",
        "Tap Find cameras here, and choose the camera.",
        "The camera asks about this phone. Press OK on the camera.",
    )

    override fun makes(device: DeviceInfo) = device.maker.contains("canon", ignoreCase = true)

    /** The two ways into a Canon: like its app on a phone, and like its program on a computer. The camera offers more after that. */
    override suspend fun start(link: PtpLink, device: DeviceInfo): Camera {
        if (listOf(CanonOp.SetRemoteMode, CanonOp.GetEvent, CanonOp.SetPropValueEx).any { it !in device.operations }) {
            throw CameraMessage("The %1 does not let a phone control it this way", device.name)
        }
        val phone = link.run(CanonOp.SetRemoteMode, 0x15).ok
        if (!phone) link.must(CanonOp.SetRemoteMode, 1)
        link.must(CanonOp.SetEventMode, if (phone) 2 else 1)
        val now = link.run(Op.GetDeviceInfo).takeIf { it.ok }?.let { DeviceInfo.parse(it.data) } ?: device
        return CanonCamera(link, now, phone).also { it.begin() }
    }
}
