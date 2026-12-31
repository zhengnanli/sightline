package sightline.camera

import sightline.canon.Canon
import sightline.nikon.Nikon
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.Op
import sightline.ptp.PtpIp
import sightline.ptp.Refused
import sightline.ptp.must

val brands: List<Brand> = listOf(Nikon, Canon)

/** The collection of the app has recipes of this kind. */
val recipeFiles: RecipeFiles = Nikon

/** Opens the link, asks the camera who made it, and hands it to the driver of the brand. With [asks], the user may have to press OK on the camera first. */
suspend fun connect(host: String, port: Int, guid: ByteArray, asks: Boolean = false): Camera {
    val link = PtpIp.connect(host, port, guid, "Sightline", asks)
    try {
        val opened = link.run(Op.OpenSession, 1)
        if (!opened.ok && opened.code != Answer.SessionAlreadyOpen) throw Refused(Op.OpenSession, opened.code)
        val device = DeviceInfo.parse(link.must(Op.GetDeviceInfo).data)
        val brand = brands.find { it.makes(device) }
            ?: throw CameraMessage("Sightline has no driver for ${device.maker} ${device.model} yet")
        return brand.start(link, device)
    } catch (e: MustPair) {
        throw e // the link stays open: the camera waits on it for the answer
    } catch (e: Throwable) {
        link.close()
        throw e
    }
}
