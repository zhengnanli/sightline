package sightline.nikon

import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import sightline.camera.Brand
import sightline.camera.Camera
import sightline.camera.CameraMessage
import sightline.camera.Choice
import sightline.camera.Maker
import sightline.camera.MustPair
import sightline.camera.Recipe
import sightline.camera.RecipeFiles
import sightline.ptp.DeviceInfo
import sightline.ptp.PtpLink
import sightline.ptp.must

object Nikon : Brand, RecipeFiles {
    override val name = "Nikon"
    override val maker: Maker get() = NikonMaker
    override val recipes get() = this
    override val firstTime = listOf(
        "Put the phone and the camera in one network. Outdoors, turn on the hotspot of the phone. On an iPhone, also turn on Maximize Compatibility there.",
        "On the camera: Network menu, Connect to computer, Network settings, Create profile. Search for the Wi-Fi network and choose yours.",
        "In the same menu, set Connection type to Camera control.",
        "Tap Find cameras here, and choose the camera. Compare the code, and press OK on the camera.",
    )

    override val endings = listOf("NP3", "NCP")
    override val source = "nikonpc.com"
    override suspend fun recipe(file: ByteArray) = PictureControl.read(file) { PictureControl.plain(it) }
    override fun file(recipe: Recipe) = PictureControl.toFile(recipe.data)
    override fun tuning(recipe: Recipe) = PictureControl.tuning(recipe.data)
    override fun tune(recipe: Recipe, changes: Map<String, Choice>) = PictureControl.tune(recipe.data, changes)
    override fun rename(recipe: Recipe, name: String) = PictureControl.rename(recipe.data, name)

    override fun makes(device: DeviceInfo) = device.maker.contains("nikon", ignoreCase = true)

    /**
     * A camera that waits on its pairing screen offers the pairing and no live view. A camera with a profile for
     * another phone or computer refuses the application mode.
     */
    override suspend fun start(link: PtpLink, device: DeviceInfo): Camera {
        val pairs = NikonOp.GetPairingInfo in device.operations
        if (pairs && NikonOp.StartLiveView !in device.operations) pair(link, device)
        if (!link.run(NikonOp.ChangeApplicationMode, 1).ok) {
            if (pairs) pair(link, device)
            throw CameraMessage("The camera does not let the phone control it. Make a new profile on the camera")
        }
        return NikonCamera(link, device).also { it.begin() }
    }

    private suspend fun pair(link: PtpLink, device: DeviceInfo): Nothing {
        repeat(20) {
            val info = link.run(NikonOp.GetPairingInfo)
            if (info.ok && info.data.isNotEmpty()) {
                throw MustPair(device.name, pairingCode(info.data)) { same ->
                    try {
                        if (same) link.must(NikonOp.ConfirmPairing, 0x2001)
                    } finally {
                        link.close()
                    }
                }
            }
            delay(250.milliseconds)
        }
        throw CameraMessage("The camera did not show a code. Make a new profile on the camera")
    }

    /** Four digits. The cameras are said to send them in several ways, and no document tells which. */
    internal fun pairingCode(data: ByteArray): String? {
        val text = data.filter { it.toInt() != 0 }.map { it.toInt().toChar() }.toCharArray().concatToString()
        Regex("(?<!\\d)\\d{4}(?!\\d)").find(text)?.let { return it.value }
        val last = data.takeLast(4)
        return last.joinToString("").takeIf { last.size == 4 && last.all { digit -> digit in 0..9 } && last.any { digit -> digit > 0 } }
    }
}
