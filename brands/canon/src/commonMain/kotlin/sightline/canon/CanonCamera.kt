package sightline.canon

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.Choice
import sightline.camera.Embedded
import sightline.camera.LiveQuality
import sightline.camera.Preview
import sightline.camera.PtpCamera
import sightline.camera.Setting
import sightline.camera.SettingState
import sightline.camera.settingState
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.ObjectInfo
import sightline.ptp.Op
import sightline.ptp.PtpLink
import sightline.ptp.Writer
import sightline.ptp.must
import sightline.ptp.numbers

/** [phone] is the way of the app of Canon. A camera that refuses it takes the way of its program for computers. */
internal class CanonCamera(link: PtpLink, device: DeviceInfo, private val phone: Boolean) : PtpCamera(link, device) {
    override val firmware = device.firmware.removePrefix("3-")
    override val brand get() = Canon.name
    override val maker get() = CanonMaker

    /** What the camera said about each property: the value, and the values that it takes now. */
    private val values = mutableMapOf<Int, Words>()
    private val lists = mutableMapOf<Int, List<Words>>()
    private var picture: LiveImage? = null

    /** The bit that sends the live picture here, and whether it gave one already. */
    private var output = if (phone) TO_PHONE else TO_COMPUTER
    private var outputWorks = false
    private var lastPicture = TimeSource.Monotonic.markNow()

    override fun title(setting: Setting) = if (setting == Setting.Look) "Picture Style" else super.title(setting)

    /** The camera tells all its values as events, before it takes a new one. */
    override suspend fun readAll() {
        for (attempt in 1..20) {
            if (!readNews() && CanonProp.Mode in values) break
            delay(50.milliseconds)
        }
    }

    override suspend fun prepare() {
        if (CanonOp.SetScreenInfo in device.operations) link.run(CanonOp.SetScreenInfo, Record.METER.toLong())
        if (number(CanonProp.CaptureDestination) != TO_THE_LINK) return
        write(CanonProp.CaptureDestination, lists[CanonProp.CaptureDestination]?.firstOrNull { it != listOf(TO_THE_LINK) }?.first() ?: TO_THE_CARD)
    }

    override suspend fun seldom() {
        link.run(CanonOp.KeepDeviceOn)
    }

    override suspend fun startLiveView(): Boolean {
        if (output == TO_PHONE && CanonProp.LiveViewGate in values) {
            write(CanonProp.LiveViewGate, 1)
            for (prop in CanonProp.beforeLiveView) {
                link.run(CanonOp.RequestPropValue, prop.toLong())
                readEvents()
            }
            write(CanonProp.LiveViewGate, 0)
        }
        // A camera breaks the link if the picture gets a way out while this is 0
        if ((number(CanonProp.EvfMode) ?: 0) == 0L) write(CanonProp.EvfMode, 1)
        val runs = write(CanonProp.EvfOutput, (number(CanonProp.EvfOutput) ?: 0) or output) == Answer.Ok
        lastPicture = TimeSource.Monotonic.markNow()
        if (!runs && !outputWorks) output = TO_PHONE + TO_COMPUTER - output
        return runs
    }

    override suspend fun stopLiveView() {
        write(CanonProp.EvfOutput, (number(CanonProp.EvfOutput) ?: 0) and output.inv())
        link.run(CanonOp.GetViewFinderData, WHOLE_PICTURE, 0, 0)
        if (output == TO_PHONE && CanonProp.LiveViewGate in values) write(CanonProp.LiveViewGate, 1)
        picture = null
        state.update { it.copy(zoom = 0, zooms = 0) }
    }

    /** The camera answers that it is not ready while its mirror moves, and between two pictures. */
    override suspend fun nextPicture() {
        val reply = link.run(CanonOp.GetViewFinderData, WHOLE_PICTURE, 1, 0)
        val image = if (reply.ok) LiveImage(reply.data, zooms[state.value.zoom]) else null
        if (image?.ready == true) {
            picture = image
            frame.value = image.frame()
            outputWorks = true
            lastPicture = TimeSource.Monotonic.markNow()
            val steps = if (image.measured && CanonOp.Zoom in device.operations) zooms.lastIndex else 0
            if (steps != state.value.zooms) state.update { it.copy(zooms = steps) }
            return
        }
        delay(30.milliseconds)
        if (lastPicture.elapsedNow() > 5.seconds && !state.value.recording) {
            endLiveView()
            if (!outputWorks) output = TO_PHONE + TO_COMPUTER - output
        }
    }

    override suspend fun readEvents() {
        readNews()
    }

    /** False if nothing happened. */
    private suspend fun readNews(): Boolean {
        val reply = link.run(CanonOp.GetEvent)
        val records = if (reply.ok) Record.list(reply.data) else emptyList()
        var files = 0
        for (record in records) try {
            when (record.code) {
                CanonEvent.PropValueChanged -> values[record.prop] = record.value()
                CanonEvent.AvailListChanged -> record.choices()?.let { lists[record.prop] = it }
                CanonEvent.ScreenInfo -> record.meter()?.let { meter -> state.update { it.copy(meter = meter) } }
                CanonEvent.ObjectAdded, CanonEvent.ObjectAdded64, CanonEvent.ObjectAdded64LongName -> if (record.isFile) files++
            }
        } catch (_: IndexOutOfBoundsException) { // a form that the app does not know
        } catch (_: IllegalArgumentException) {
        }
        if (records.isNotEmpty()) publish(files)
        return records.isNotEmpty()
    }

    private fun publish(files: Int = 0) = state.update { old ->
        val record = number(CanonProp.EvfRecordStatus) ?: 0
        old.copy(
            settings = Setting.entries.mapNotNull { setting -> settingState(setting)?.let { setting to it } }.toMap(),
            video = number(CanonProp.EvfMode) == 2L || number(CanonProp.Mode) == MOVIE || record in 3L..4L,
            recording = record == RECORDS,
            battery = number(CanonProp.Battery)?.let { batteries[it] },
            shotsLeft = number(CanonProp.ShotsLeft)?.toInt(),
            newFiles = old.newFiles + files,
        )
    }

    private fun settingState(setting: Setting): SettingState? {
        val prop = props[setting] ?: return null
        val now = values[prop.code]?.let(prop::clean) ?: return null
        val listed = lists[prop.code].orEmpty().map(prop::clean)
        val offered = when {
            listed.size > 1 -> listed
            setting == Setting.Kelvin && number(CanonProp.WhiteBalance) == KELVIN -> (2800L..10000L step 100).map { listOf(it) }
            setting == Setting.Mode && canTakeDials -> modes // a camera with a dial lists none, and the first try asks for the dial
            else -> listed
        }
        val words = settingState(now, offered.distinct(), true, { value -> value.joinToString(" ") { "0x" + it.toString(16).uppercase() } }, prop::label)
        return words.copy(writable = words.choices.size > 1)
    }

    private val canTakeDials get() = CanonOp.SetModeDialDisable in device.operations

    private fun number(prop: Int) = values[prop]?.firstOrNull()

    private suspend fun write(prop: Int, vararg value: Long) = write(prop, value.asList())

    /** Gives the answer of the camera. It often has to finish something first. */
    private suspend fun write(prop: Int, value: Words): Int {
        val data = Writer().u32(8L + 4 * value.size).u32(prop.toLong())
        value.forEach { data.u32(it) }
        var answer = Answer.Busy
        for (attempt in 1..12) {
            answer = link.run(CanonOp.SetPropValueEx, data = data.done()).code
            if (answer != Answer.Busy && answer != CanonAnswer.NotReady) break
            delay(300.milliseconds)
        }
        if (answer == Answer.Ok) values[prop] = value
        return answer
    }

    override suspend fun change(setting: Setting, choice: Choice): Int? {
        val prop = props[setting] ?: return null
        @Suppress("UNCHECKED_CAST")
        val answer = write(prop.code, choice.id as Words)
        publish()
        readNews()
        return if (answer == CanonAnswer.NotReady) Answer.Busy else answer
    }

    /** The mode only. The wheels of a Canon and the phone change the exposure side by side. */
    override fun isOnTheDial(setting: Setting, answer: Int) = setting == Setting.Mode && canTakeDials

    override suspend fun moveDials(toPhone: Boolean) = link.run(CanonOp.SetModeDialDisable, if (toPhone) 1 else 0).ok

    /** A Canon decides by itself how large and how fine its live picture is. */
    override suspend fun quality(quality: LiveQuality) {}

    override suspend fun record(on: Boolean) = withContext(thread) {
        if (on && !liveViewRuns) throw CameraMessage("The camera records only while the live picture runs")
        if (on && state.value.zoom > 0) zoom(0)
        val answer = write(CanonProp.EvfRecordStatus, if (on) RECORDS else 0)
        publish()
        if (answer != Answer.Ok) throw CameraMessage(if (on) "The camera did not start to record" else "The camera did not stop. Press its record button")
    }

    override suspend fun press(series: Boolean) {
        val pressed = if (phone) link.run(CanonOp.RemoteReleaseOn, 3, 0) else {
            link.run(CanonOp.RemoteReleaseOn, 1, 0)
            link.run(CanonOp.RemoteReleaseOn, 2, 0)
        }
        if (!pressed.ok) throw CameraMessage("The camera did not take a photo")
    }

    override suspend fun release(series: Boolean) {
        for (part in if (phone) listOf(3L) else listOf(2L, 1L)) link.run(CanonOp.RemoteReleaseOff, part)
    }

    override suspend fun focusAt(x: Float, y: Float) {
        val now = picture ?: return
        if (!now.measured) throw CameraMessage("This camera does not tell where its focus points are")
        val (placeX, placeY) = now.place(x, y)
        if (!link.run(CanonOp.TouchAfPosition, 3, placeX, placeY).ok) throw CameraMessage("The camera did not move the focus point")
        if (state.value.label(Setting.FocusMode) == "MF") return
        try {
            if (!link.run(CanonOp.DoAf).ok) return
            delay(300.milliseconds)
            withTimeoutOrNull(2.seconds) { frame.first { it?.inFocus == true } }
        } finally {
            withContext(NonCancellable) { link.run(CanonOp.AfCancel) }
        }
    }

    override suspend fun zoom(step: Int) = withContext(thread) {
        val now = picture ?: return@withContext
        if (!link.run(CanonOp.Zoom, zooms[step].toLong()).ok) throw CameraMessage("The camera does not magnify the picture now")
        if (step > 0) {
            val (middleX, middleY) = now.focus()
            val (x, y) = now.corner(middleX, middleY, zooms[step])
            link.run(CanonOp.ZoomPosition, x, y)
        }
        state.update { it.copy(zoom = step) }
    }

    override val kinds = setOf("JPG", "CR2", "CR3", "HIF", "MP4", "MOV", "CRM")

    override suspend fun cards() = link.must(CanonOp.GetStorageIds).numbers().filter { it and 0xFFFF != 0L }

    /** Each line of cameras has another way to list the files. */
    override suspend fun inside(card: Long, folder: Long): List<ObjectInfo> {
        for ((op, flags) in listOf(CanonOp.GetObjectInfoEx64 to 0x200000L, CanonOp.GetObjectInfoEx to 0x100000L)) {
            if (op !in device.operations) continue
            val reply = link.run(op, card, folder, flags)
            if (reply.ok) return filesIn(reply.data, long = op == CanonOp.GetObjectInfoEx64)
        }
        return super.inside(card, folder)
    }

    override suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray =
        if (at + count > 0xFFFFFFFF) link.must(CanonOp.GetPartialObject64, file.id, at and 0xFFFFFFFF, at shr 32, count.toLong()).data
        else link.must(CanonOp.GetPartialObject, file.id, at, count.toLong()).data

    /** The camera sends it as a TIFF. */
    override suspend fun thumbnail(file: CameraFile): Preview? {
        val data = link.run(CanonOp.GetThumbEx, file.id, 0x32000).takeIf { it.ok }?.data ?: return null
        val inside = Embedded(listOf(maker), data, thumbnailOnly = true)
        return inside.previews().firstOrNull()?.let { Preview(data.copyOfRange(it.at.toInt(), it.at.toInt() + it.size), inside.turns) }
    }

    override suspend fun remove(id: Long) = link.run(if (CanonOp.DeleteObject in device.operations) CanonOp.DeleteObject else Op.DeleteObject, id, 0).code

    override suspend fun leave() {
        if (liveViewRuns) stopLiveView()
        if (state.value.phoneHasDials) link.run(CanonOp.SetModeDialDisable, 0)
        link.run(CanonOp.SetRemoteMode, 0)
    }

    private companion object {
        const val TO_COMPUTER = 2L
        const val TO_PHONE = 8L
        const val WHOLE_PICTURE = 0x200000L
        const val RECORDS = 4L

        /** Where the photos go. */
        const val TO_THE_CARD = 2L
        const val TO_THE_LINK = 4L
        val zooms = listOf(1, 5, 10)
        val batteries = mapOf(0L to 10, 5L to 25, 1L to 50, 4L to 75, 2L to 100)

        /** P, Tv, Av, M, Bulb and Fv. */
        val modes = listOf(0L, 1L, 2L, 3L, 4L, 0x37L).map { listOf(it) }
    }
}
