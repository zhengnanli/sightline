package sightline.canon

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.CameraState
import sightline.camera.Choice
import sightline.camera.Detail
import sightline.camera.Embedded
import sightline.camera.FileCamera
import sightline.camera.Frame
import sightline.camera.LiveQuality
import sightline.camera.OnTheDial
import sightline.camera.Preview
import sightline.camera.Setting
import sightline.camera.SettingState
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.LinkLost
import sightline.ptp.Op
import sightline.ptp.PtpLink
import sightline.ptp.Reader
import sightline.ptp.Reply
import sightline.ptp.Writer
import sightline.ptp.must

/** [phone] is the way of the app of Canon. A camera that refuses it takes the way of its program for computers. */
internal class CanonCamera(private val link: PtpLink, private val device: DeviceInfo, private val phone: Boolean) : FileCamera() {
    override val name = device.model.trim()
    override val firmware = device.firmware.removePrefix("3-")
    override val state = MutableStateFlow(CameraState())
    override val frame = MutableStateFlow<Frame?>(null)

    /** One thread at a time, so that the screens and the loop do not change the same fields together. */
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + thread)

    /** What the camera said about each property: the value, and the values that it takes now. */
    private val values = mutableMapOf<Int, Words>()
    private val lists = mutableMapOf<Int, List<Words>>()
    private var wantsLiveView = false
    private var rests = false
    private var liveViewRuns = false
    private var picture: LiveImage? = null

    /** The bit that sends the live picture here, and whether it gave one already. */
    private var output = if (phone) TO_PHONE else TO_COMPUTER
    private var outputWorks = false
    private var lastPicture = TimeSource.Monotonic.markNow()
    private val sizes = mutableMapOf<Long, Long>()

    /** The camera tells all its values as events, before it takes a new one. */
    suspend fun begin() {
        for (attempt in 1..20) {
            if (!readEvents() && CanonProp.Mode in values) break
            delay(50.milliseconds)
        }
        if (number(CanonProp.CaptureDestination) == TO_THE_LINK) {
            write(CanonProp.CaptureDestination, lists[CanonProp.CaptureDestination]?.firstOrNull { it != listOf(TO_THE_LINK) }?.first() ?: TO_THE_CARD)
        }
        scope.launch {
            try {
                loop()
            } catch (e: LinkLost) {
                state.update { it.copy(lost = e.message) }
            }
        }
    }

    /** Live pictures as fast as the link gives them. The events come in between, because there is only one link. */
    private suspend fun loop() {
        var events = TimeSource.Monotonic.markNow()
        var slow = events
        while (true) {
            if (wantsLiveView != liveViewRuns) if (wantsLiveView) startLiveView() else stopLiveView()
            if (liveViewRuns) nextPicture() else delay(250.milliseconds)
            if (rests && !liveViewRuns) continue
            if (events.elapsedNow() > 200.milliseconds) {
                readEvents()
                events = TimeSource.Monotonic.markNow()
            }
            if (slow.elapsedNow() > 20.seconds) {
                link.run(CanonOp.KeepDeviceOn)
                slow = TimeSource.Monotonic.markNow()
            }
        }
    }

    private suspend fun startLiveView() {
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
        liveViewRuns = write(CanonProp.EvfOutput, (number(CanonProp.EvfOutput) ?: 0) or output) == Answer.Ok
        lastPicture = TimeSource.Monotonic.markNow()
        if (!liveViewRuns) {
            if (!outputWorks) output = TO_PHONE + TO_COMPUTER - output
            delay(500.milliseconds)
        }
    }

    private suspend fun stopLiveView() {
        write(CanonProp.EvfOutput, (number(CanonProp.EvfOutput) ?: 0) and output.inv())
        link.run(CanonOp.GetViewFinderData, WHOLE_PICTURE, 0, 0)
        if (output == TO_PHONE && CanonProp.LiveViewGate in values) write(CanonProp.LiveViewGate, 1)
        liveViewRuns = false
        picture = null
        frame.value = null
        state.update { it.copy(zoom = 0, zooms = 0) }
    }

    /** The camera answers that it is not ready while its mirror moves, and between two pictures. */
    private suspend fun nextPicture() {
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
            val worked = outputWorks
            stopLiveView()
            if (!worked) output = TO_PHONE + TO_COMPUTER - output
        }
    }

    /** False if nothing happened. */
    private suspend fun readEvents(): Boolean {
        val reply = link.run(CanonOp.GetEvent)
        val records = if (reply.ok) Record.list(reply.data) else emptyList()
        var files = 0
        for (record in records) try {
            when (record.code) {
                CanonEvent.PropValueChanged -> values[record.prop] = record.value()
                CanonEvent.AvailListChanged -> record.choices()?.let { lists[record.prop] = it }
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
        val choices = offered.distinct().mapNotNull { value -> prop.label(value)?.let { Choice(value, it) } }
        return SettingState(Choice(now, prop.label(now) ?: now.joinToString(" ") { "0x" + it.toString(16).uppercase() }), choices, writable = choices.size > 1)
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

    override suspend fun set(setting: Setting, choice: Choice) = withContext(thread) {
        val prop = props[setting] ?: return@withContext
        @Suppress("UNCHECKED_CAST")
        val answer = write(prop.code, choice.id as Words)
        publish()
        readEvents()
        when {
            answer == Answer.Ok -> {}
            setting == Setting.Mode && canTakeDials && !state.value.phoneHasDials -> throw OnTheDial(setting)
            answer == Answer.Busy || answer == CanonAnswer.NotReady -> throw CameraMessage("The camera is busy. Try again")
            else -> throw CameraMessage("The camera did not take ${choice.label}")
        }
    }

    /** The dial for the mode only. The wheels of a Canon and the phone change the exposure side by side. */
    override suspend fun takeDials(on: Boolean) = withContext(thread) {
        if (!link.run(CanonOp.SetModeDialDisable, if (on) 1 else 0).ok) throw CameraMessage("The camera is busy. Try again")
        state.update { it.copy(phoneHasDials = on) }
        readEvents()
        publish()
    }

    override suspend fun rest(on: Boolean) {
        rests = on
    }

    override suspend fun liveView(on: Boolean) {
        wantsLiveView = on
    }

    /** A Canon decides by itself how large and how fine its live picture is. */
    override suspend fun quality(quality: LiveQuality) {}

    override suspend fun record(on: Boolean) = withContext(thread) {
        if (on && !liveViewRuns) throw CameraMessage("The camera records only while the live picture runs")
        if (on && state.value.zoom > 0) zoom(0)
        val answer = write(CanonProp.EvfRecordStatus, if (on) RECORDS else 0)
        publish()
        if (answer != Answer.Ok) throw CameraMessage(if (on) "The camera did not start to record" else "The camera did not stop. Press its record button")
    }

    /**
     * Presses the button of the camera all the way, which also focuses. The camera needs it down until it has the
     * focus, so it stays down until the photo is on the card, for up to 3 seconds.
     */
    override suspend fun takePhoto(held: StateFlow<Boolean>) {
        val before = state.value
        try {
            val pressed = if (phone) link.run(CanonOp.RemoteReleaseOn, 3, 0) else {
                link.run(CanonOp.RemoteReleaseOn, 1, 0)
                link.run(CanonOp.RemoteReleaseOn, 2, 0)
            }
            if (!pressed.ok) throw CameraMessage("The camera did not take a photo")
            if (before.continuous) held.first { !it }
            else if (before.label(Setting.Release)?.startsWith("Self-timer") != true) withTimeoutOrNull(3.seconds) { state.first { it.newFiles > before.newFiles } }
        } finally {
            withContext(NonCancellable) { for (part in if (phone) listOf(3L) else listOf(2L, 1L)) link.run(CanonOp.RemoteReleaseOff, part) }
        }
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

    /** With two cards that hold the same photos, the list has each photo once. The time of a photo is that of the clock of the camera. */
    override suspend fun files(): List<CameraFile> {
        val files = mutableMapOf<String, CameraFile>()
        suspend fun walk(card: Long, folder: Long, path: String) {
            for (entry in inside(card, folder)) {
                if (entry.format == Record.FOLDER) walk(card, entry.handle, entry.name)
                if (entry.name.substringAfterLast('.').uppercase() !in kinds) continue
                val date = Instant.fromEpochSeconds(entry.seconds).toString().filter { it.isDigit() || it == 'T' }
                val key = "$path ${entry.name} ${date.take(8)} ${entry.size}"
                sizes[entry.handle] = entry.size
                files[key] = files[key]?.run { copy(copies = copies + entry.handle) } ?: CameraFile(entry.handle, entry.name, date)
            }
        }
        for (card in numbers(link.must(CanonOp.GetStorageIds))) if (card and 0xFFFF != 0L) walk(card, ROOT, "")
        return files.values.sortedWith(compareByDescending<CameraFile> { it.date }.thenByDescending { it.name })
    }

    /** The files and folders inside of one. Each line of cameras has another way to list them. */
    private suspend fun inside(card: Long, folder: Long): List<Entry> {
        for ((op, flags) in listOf(CanonOp.GetObjectInfoEx64 to 0x200000L, CanonOp.GetObjectInfoEx to 0x100000L)) {
            if (op !in device.operations) continue
            val reply = link.run(op, card, folder, flags)
            if (reply.ok) return Entry.list(reply.data, long = op == CanonOp.GetObjectInfoEx64)
        }
        return numbers(link.must(CanonOp.GetObjectHandles, card, 0, folder)).mapNotNull { handle ->
            link.run(CanonOp.GetObjectInfo, handle).takeIf { it.ok }?.let { Entry.standard(handle, it.data) }
        }
    }

    private fun numbers(reply: Reply): List<Long> = if (reply.data.size < 4) emptyList() else with(Reader(reply.data)) { List(u32().toInt()) { u32() } }

    override suspend fun size(file: CameraFile): Long =
        sizes[file.id] ?: Entry.standard(file.id, link.must(CanonOp.GetObjectInfo, file.id).data).size.also { sizes[file.id] = it }

    override suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray =
        if (at + count > 0xFFFFFFFF) link.must(CanonOp.GetPartialObject64, file.id, at and 0xFFFFFFFF, at shr 32, count.toLong()).data
        else link.must(CanonOp.GetPartialObject, file.id, at, count.toLong()).data

    /** A JPEG of a Canon has only a thumbnail inside, so the screen needs all of it. */
    override suspend fun preview(file: CameraFile, detail: Detail): Preview? {
        val inside = Embedded(firstOnly = detail == Detail.Small) { at, count -> part(file, at, count) }
        val previews = inside.previews()
        if (detail != Detail.Small && file.jpeg) return Preview(whole(file, 0, size(file)), inside.turns)
        val piece = when (detail) {
            Detail.Small -> previews.firstOrNull()
            Detail.Screen -> previews.firstOrNull { it.size > 150_000 } ?: previews.lastOrNull()
            Detail.Full -> previews.lastOrNull()
        } ?: return thumbnail(file)
        return Preview(whole(file, piece.at, piece.size.toLong()), inside.turns)
    }

    /** For the files that the app cannot read, the camera has a TIFF with the thumbnail. */
    private suspend fun thumbnail(file: CameraFile): Preview? {
        val data = link.run(CanonOp.GetThumbEx, file.id, 0x32000).takeIf { it.ok }?.data ?: return null
        val inside = Embedded(firstOnly = true) { at, count -> data.copyOfRange(minOf(at, data.size.toLong()).toInt(), minOf(at + count, data.size.toLong()).toInt()) }
        return inside.previews().firstOrNull()?.let { Preview(data.copyOfRange(it.at.toInt(), it.at.toInt() + it.size), inside.turns) }
    }

    override suspend fun delete(file: CameraFile) {
        val op = if (CanonOp.DeleteObject in device.operations) CanonOp.DeleteObject else Op.DeleteObject
        for (id in listOf(file.id) + file.copies) when (link.run(op, id, 0).code) {
            Answer.Ok -> {}
            Answer.WriteProtected -> throw CameraMessage("${file.name} is protected on the camera")
            else -> throw CameraMessage("The camera did not delete ${file.name}")
        }
    }

    override suspend fun close() {
        scope.cancel()
        try {
            withContext(thread) {
                if (liveViewRuns) stopLiveView()
                if (state.value.phoneHasDials) link.run(CanonOp.SetModeDialDisable, 0)
                link.run(CanonOp.SetRemoteMode, 0)
            }
        } catch (_: LinkLost) {
        }
        link.close()
    }

    private companion object {
        const val TO_COMPUTER = 2L
        const val TO_PHONE = 8L
        const val WHOLE_PICTURE = 0x200000L
        const val RECORDS = 4L

        /** Where the photos go. */
        const val TO_THE_CARD = 2L
        const val TO_THE_LINK = 4L
        const val ROOT = 0xFFFFFFFFL
        val zooms = listOf(1, 5, 10)
        val batteries = mapOf(0L to 10, 5L to 25, 1L to 50, 4L to 75, 2L to 100)
        val kinds = setOf("JPG", "CR2", "CR3", "HIF", "MP4", "MOV", "CRM")

        /** P, Tv, Av, M, Bulb and Fv. */
        val modes = listOf(0L, 1L, 2L, 3L, 4L, 0x37L).map { listOf(it) }
    }
}
