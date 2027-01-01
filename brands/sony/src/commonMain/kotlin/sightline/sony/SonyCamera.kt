package sightline.sony

import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.Choice
import sightline.camera.LiveQuality
import sightline.camera.Preview
import sightline.camera.PtpCamera
import sightline.camera.Setting
import sightline.camera.SettingState
import sightline.camera.raw
import sightline.camera.settingState
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.Op
import sightline.ptp.PtpLink
import sightline.ptp.Reader
import sightline.ptp.Reply
import sightline.ptp.Value
import sightline.ptp.Writer
import sightline.ptp.must
import sightline.ptp.numbers

/**
 * [takesValues] is false for the older cameras, which change the exposure only in steps. The app then shows it, and leaves it to the dials.
 *
 * A wrong command can crash a Sony until somebody takes out its battery. So the driver sends only values that the camera offers itself.
 */
internal class SonyCamera(link: PtpLink, device: DeviceInfo, private val takesValues: Boolean) : PtpCamera(link, device) {
    override val brand get() = Sony.name
    override val maker get() = SonyMaker
    override val kinds = setOf("JPG", "ARW", "HIF", "MP4")

    /** What the camera said about each property. */
    private val known = mutableMapOf<Int, Description>()
    private var lastPicture = TimeSource.Monotonic.markNow()

    /** Where the photos went before the app came, if it changed that. */
    private var destination: Value? = null

    /** Most cameras start and end a video with a push of the button. Some record while the button is down. */
    private var holdsMovie = false
    private var pressed = false

    /** Some cameras show their files only in a mode that locks their screen. The app leaves it 5 seconds after the last file. */
    private var transfers = false
    private var lastTransfer = TimeSource.Monotonic.markNow()

    /** The newer cameras show their files at any time, in a list of their own. One photo in it can be two files, a RAW and a JPEG. */
    private val listsPhotos = SonyOp.GetContents in device.operations
    private val rated = mutableSetOf<Long>()
    private val together = mutableMapOf<Long, MutableSet<Long>>()
    private val deleted = mutableSetOf<Long>()

    override fun title(setting: Setting) = if (setting == Setting.Look) "Creative Look" else super.title(setting)

    // What the camera says

    override suspend fun readAll() = learn(link.must(SonyOp.GetAllProps, 0).data)

    override suspend fun readEvents() {
        if (transfers) {
            if (lastTransfer.elapsedNow() < 5.seconds) return
            transfer(false)
        }
        val photos = link.events().count { it.code == CAPTURED }
        learn(link.run(SonyOp.GetAllProps, if (takesValues) 1 else 0).data, photos) // 1 is what changed
    }

    private fun learn(data: ByteArray, photos: Int = 0) {
        known += Description.list(data)
        val recording = number(SonyProp.Recording) == 1L
        state.update { old ->
            old.copy(
                settings = Setting.entries.mapNotNull { setting -> settingState(setting)?.let { setting to it } }.toMap(),
                video = isMovie(number(SonyProp.Mode) ?: 0),
                recording = recording,
                battery = number(SonyProp.Battery)?.toInt()?.takeIf { it in 0..100 },
                shotsLeft = number(SonyProp.ShotsLeft)?.toInt(),
                meter = known[SonyProp.Meter]?.takeIf { !it.isOff }?.let { number(SonyProp.Meter) }?.let { it / 1000f },
                phoneHasDials = phoneHasDials,
                dialsDecide = SonyProp.PriorityKey in known,
                zooms = ratios.size,
                zoom = ratios.indexOf(ratio) + 1,
                newFiles = old.newFiles + photos + if (old.recording && !recording) 1 else 0,
            )
        }
    }

    private fun number(prop: Int) = (known[prop]?.now as? Value.Number)?.number
    private val phoneHasDials get() = number(SonyProp.PriorityKey) == 1L

    private fun settingState(setting: Setting): SettingState? {
        val prop = props[setting] ?: return null
        val about = known[prop.photo]?.takeIf { !it.isOff } ?: return null
        val offered = when {
            !takesValues && setting in setOf(Setting.Aperture, Setting.Shutter, Setting.Iso) -> emptyList()
            about.offered.isEmpty() && onTheDial(setting) -> about.known // so that a try leads to the question about the dials
            else -> about.offered
        }
        fun raw(value: Value) = if (setting == Setting.Release) "Bracketing" else value.raw()
        return settingState(about.now, offered, offered.size > 1, ::raw, prop.label)
    }

    private fun onTheDial(setting: Setting): Boolean {
        val mode = props.getValue(Setting.Mode).label(known[SonyProp.Mode]?.now ?: return false)
        return SonyProp.PriorityKey in known && !phoneHasDials && isOnADial(setting, mode)
    }

    // What the camera should do

    override suspend fun prepare() {
        val about = known[SonyProp.Destination] ?: return
        if (about.now != CARD && CARD in about.offered && write(SonyProp.Destination, CARD) == Answer.Ok) destination = about.now
    }

    /** The camera answers before it did it, and does not say so if it does not want to. So the app waits until it hears the new value. */
    private suspend fun write(prop: Int, value: Value): Int {
        val answer = send(prop, value)
        return if (answer == Answer.Ok && !until(2.seconds) { known[prop]?.now == value }) Answer.AccessDenied else answer
    }

    private suspend fun send(prop: Int, value: Value) = link.run(SonyOp.SetProp, prop.toLong(), data = known.getValue(prop).type.write(value)).code

    private suspend fun until(time: Duration, done: () -> Boolean): Boolean {
        val start = TimeSource.Monotonic.markNow()
        while (!done()) {
            if (start.elapsedNow() > time) return false
            readEvents()
            delay(30.milliseconds)
        }
        return true
    }

    private suspend fun control(code: Int, value: Long, bytes: Int = 2): Reply = link.run(SonyOp.Control, code.toLong(), data = Writer().number(value, bytes).done())

    override suspend fun change(setting: Setting, choice: Choice): Int? {
        val prop = props[setting]?.photo ?: return null
        transfer(false)
        val value = choice.id as Value
        return if (value in known[prop]?.offered.orEmpty()) write(prop, value) else Answer.AccessDenied
    }

    override fun isOnTheDial(setting: Setting, answer: Int) = onTheDial(setting)

    override suspend fun moveDials(toPhone: Boolean): Boolean {
        transfer(false)
        if (SonyProp.PriorityKey !in known || write(SonyProp.PriorityKey, Value.Number(if (toPhone) 1 else 0)) != Answer.Ok) return false
        until(2.seconds) { !toPhone || known[SonyProp.Mode]?.offered?.isNotEmpty() == true }
        return true
    }

    /** The picture always has the same size. The camera only packs it more or less. */
    override suspend fun quality(quality: LiveQuality) = withContext(thread) {
        val value = Value.Number(if (quality == LiveQuality.Fast) 1 else 2)
        val about = known[SonyProp.LiveQuality]
        if (about != null && about.now != value && value in about.offered) write(SonyProp.LiveQuality, value)
    }

    override suspend fun record(on: Boolean) = withContext(thread) {
        if (state.value.recording == on) return@withContext
        transfer(false)
        suspend fun changed() = until(2.seconds) { state.value.recording == on }
        if (holdsMovie) {
            control(SonyControl.Movie, if (on) DOWN else UP)
            if (changed()) return@withContext
        } else {
            control(SonyControl.Movie, DOWN)
            delay(100.milliseconds)
            control(SonyControl.Movie, UP)
            if (changed()) {
                if (!on) return@withContext
                delay(500.milliseconds) // it may have stopped again, because the button is up
                readEvents()
                if (state.value.recording) return@withContext
            }
            if (on) {
                control(SonyControl.Movie, DOWN)
                holdsMovie = changed()
                if (holdsMovie) return@withContext
                control(SonyControl.Movie, UP)
            }
        }
        throw CameraMessage(if (on) "The camera did not start to record" else "The camera did not stop. Press its record button")
    }

    /** Without the focus, the camera takes no photo with a short press, and does not say so. */
    override suspend fun press(series: Boolean) = withContext(thread) {
        transfer(false)
        if (state.value.zoom > 0) zoom(0)
        if (!focus()) throw CameraMessage("The camera found no focus, so it took no photo")
        pressed = control(SonyControl.FullPress, DOWN).ok
        if (!pressed) throw CameraMessage("The camera did not take a photo")
        delay(100.milliseconds) // it does not see a shorter one
    }

    override suspend fun release(series: Boolean) {
        if (pressed) control(SonyControl.FullPress, UP)
        pressed = false
        control(SonyControl.HalfPress, UP)
    }

    /** Presses the button halfway, and waits for the focus. */
    private suspend fun focus(): Boolean {
        control(SonyControl.HalfPress, DOWN)
        if (state.value.label(Setting.FocusMode) == "MF") return true
        if (SonyProp.FocusState !in known) return true.also { delay(500.milliseconds) }
        until(4.seconds) { number(SonyProp.FocusState) in FOCUSED + NO_FOCUS }
        return number(SonyProp.FocusState) in FOCUSED
    }

    override suspend fun focusAt(x: Float, y: Float) = withContext(thread) {
        transfer(false)
        if (state.value.zoom > 0) {
            // The tap goes to a point of the part on the screen, and that point comes to the middle
            val middle = (number(SonyProp.Magnifier) ?: 0) and SonyProp.NOWHERE
            val (middleX, middleY) = if (middle == SonyProp.NOWHERE) 0.5f to 0.5f else (middle shr 16) / WIDTH.toFloat() to (middle and 0xFFFF) / HEIGHT.toFloat()
            send(SonyProp.Magnifier, Value.Number((ratio shl 32) or place(middleX + (x - 0.5f) * 10 / ratio, middleY + (y - 0.5f) * 10 / ratio)))
            return@withContext
        }
        val mode = state.value.label(Setting.FocusMode)
        val area = number(SonyProp.FocusArea)?.takeIf { known[SonyProp.FocusArea]?.isOff == false }
        val moves = when {
            area in movable -> SonyControl.FocusPoint
            number(SonyProp.CanTouch) == 1L -> SonyControl.Touch
            mode == "MF" -> throw CameraMessage("The camera has no focus point in MF")
            else -> throw CameraMessage("This AF area has no place that the phone can move. Choose a spot or a zone")
        }
        if (!control(moves, place(x, y), bytes = 4).ok) throw CameraMessage("The camera did not move the focus point")
        if (moves == SonyControl.Touch || mode == "MF") return@withContext // a touch starts to follow what is there
        try {
            focus()
        } finally {
            withContext(NonCancellable) { control(SonyControl.HalfPress, UP) }
        }
    }

    private fun place(x: Float, y: Float) = ((x * WIDTH).roundToLong().coerceIn(0, WIDTH - 1L) shl 16) or (y * HEIGHT).roundToLong().coerceIn(0, HEIGHT - 1L)

    // The magnified picture

    /** The camera lists its ratios even where it says that it takes none now. */
    private val ratios get() = known[SonyProp.Magnifier]?.takeIf { !it.isOff }?.known.orEmpty().map { (it as Value.Number).number ushr 32 }.filter { it > 10 }
    private val ratio get() = (number(SonyProp.Magnifier) ?: 0) ushr 32

    override suspend fun zoom(step: Int) = withContext(thread) {
        transfer(false)
        val wanted = if (step == 0) 0 else ratios.getOrNull(step - 1) ?: return@withContext
        val answer = send(SonyProp.Magnifier, Value.Number((wanted shl 32) or SonyProp.NOWHERE))
        if (answer != Answer.Ok || !until(2.seconds) { state.value.zoom == step }) throw CameraMessage("The camera does not magnify the picture now")
    }

    // The live picture. The camera has it all the time

    override suspend fun startLiveView(): Boolean {
        if (transfers && lastTransfer.elapsedNow() < 5.seconds) return false
        transfer(false)
        lastPicture = TimeSource.Monotonic.markNow()
        return link.run(Op.GetObjectInfo, LIVE_PICTURE).ok // the first picture comes only after it
    }

    override suspend fun stopLiveView() {
        if (state.value.zoom > 0) send(SonyProp.Magnifier, Value.Number(SonyProp.NOWHERE))
    }

    override suspend fun nextPicture() {
        val reply = link.run(Op.GetObject, LIVE_PICTURE)
        if (!liveViewRuns) return // the gallery ended it while this picture was on its way
        val image = if (reply.ok) LiveImage(reply.data, if (state.value.zoom > 0) ratio / 10f else 1f) else null
        if (image?.ready == true) {
            frame.value = image.frame()
            lastPicture = TimeSource.Monotonic.markNow()
        } else {
            delay(10.milliseconds)
            if (lastPicture.elapsedNow() > 5.seconds) endLiveView()
        }
    }

    // The files

    /** Asks for the files, or gives the screen of the camera back. */
    private suspend fun transfer(on: Boolean) = withContext(thread) {
        if (on) lastTransfer = TimeSource.Monotonic.markNow()
        if (transfers == on || listsPhotos) return@withContext
        if (on && liveViewRuns) endLiveView()
        val done = if (on) link.run(SonyOp.SetTransferMode, 2, 1, 0) else link.run(SonyOp.SetTransferMode, 2, 0, 1)
        if (on && !done.ok) throw CameraMessage("The camera does not show its files to the phone")
        transfers = on
    }

    override suspend fun cards(): List<Long> {
        transfer(true)
        repeat(30) { // the card comes a moment after the mode
            val cards = link.run(Op.GetStorageIds).numbers()
            if (cards.isNotEmpty()) return cards
            delay(100.milliseconds)
        }
        return emptyList()
    }

    override suspend fun list(add: (key: String, file: CameraFile) -> Unit) {
        if (!listsPhotos) return super.list(add)
        val answers = (1L..2L).map { slot ->
            // The camera hangs if somebody asks an empty card for its photos. The list of its days says whether it is empty
            val days = link.run(SonyOp.GetDates, slot)
            if (days.ok && days.data.size >= 4 && Reader(days.data).u32() > 0) list(slot, add)
            days.code
        }
        if (Answer.Ok !in answers && answers.any { it == Answer.Busy || it == Answer.OperationNotSupported }) {
            throw CameraMessage("The camera does not show its files now. Close its menu and its playback")
        }
    }

    /** The camera gives 100 photos at once. The next ones are those after the time of the last. */
    private suspend fun list(slot: Long, add: (key: String, file: CameraFile) -> Unit) {
        val seen = mutableSetOf<Long>()
        var after = 0L
        do {
            val page = Content.list(link.must(SonyOp.GetContents, after and 0xFFFFFFFF, after ushr 32, PAGE, slot, 0).data)
            val new = page.filter { seen.add(it.number) }
            for (content in new) for (file in content.files) {
                val name = file.path.substringAfterLast('/')
                if (name.substringAfterLast('.').uppercase() !in kinds) continue
                val id = (slot shl 56) or (file.number.toLong() shl 32) or content.number
                sizes[id] = file.size
                if (content.rating > 0) rated += id
                together.getOrPut(id.photo) { mutableSetOf() } += id
                add("$name ${content.date.take(8)} ${file.size}", CameraFile(id, name, content.date))
            }
            after = page.lastOrNull()?.created ?: 0
        } while (page.size >= PAGE && new.isNotEmpty())
    }

    /** The photo that a file belongs to: the number of the file goes away. */
    private val Long.photo get() = this and FILE.inv()
    private val Long.slotAndFile get() = this ushr 32
    private val Long.slot get() = this ushr 56
    private val Long.content get() = this and 0xFFFFFFFF

    override suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray {
        val left = size(file) - at
        if (left <= 0) return ByteArray(0)
        val part = minOf(left, count.toLong())
        if (listsPhotos) {
            val last = if (part == left) 1L shl 31 else 0
            return link.must(SonyOp.GetContentData, file.id.content, file.id.slotAndFile, at and 0xFFFFFFFF, at ushr 32, part or last).data
        }
        transfer(true)
        return link.must(SonyOp.GetPartialLargeObject, file.id, at and 0xFFFFFFFF, at ushr 32, part).data
    }

    /** For a video. The photos have one inside. That of an HEIF is an HEIF, too, and the app does not show it. */
    override suspend fun thumbnail(file: CameraFile): Preview? {
        transfer(true)
        val reply = if (listsPhotos) link.run(SonyOp.GetContentPicture, file.id.content, file.id.slotAndFile, 1) else link.run(Op.GetThumb, file.id)
        return reply.data.takeIf { reply.ok && it.size > 2 && it[0] == 0xFF.toByte() }?.let { Preview(it, 0) }
    }

    override suspend fun marked(file: CameraFile) = if (listsPhotos) file.id in rated else super.marked(file)

    override suspend fun delete(files: List<CameraFile>, gone: (CameraFile) -> Unit) {
        val ids = files.flatMap { listOf(it.id) + it.copies }.toSet()
        if (listsPhotos && ids.any { id -> !ids.containsAll(together[id.photo].orEmpty()) }) {
            throw CameraMessage("The camera deletes the RAW and the JPEG of a photo only together. Choose both")
        }
        super.delete(files, gone)
    }

    override suspend fun remove(id: Long): Int {
        transfer(true)
        if (!listsPhotos) return super.remove(id)
        if (id.photo in deleted) return Answer.Ok // with the other file of the photo
        return link.run(SonyOp.DeleteContent, id.content, id.slot).code.also { if (it == Answer.Ok) deleted += id.photo }
    }

    override suspend fun leave() {
        transfer(false)
        stopLiveView()
        destination?.let { send(SonyProp.Destination, it) }
        if (phoneHasDials) send(SonyProp.PriorityKey, Value.Number(0))
    }

    private companion object {
        const val LIVE_PICTURE = 0xFFFFC002L
        const val DOWN = 2L
        const val UP = 1L
        const val PAGE = 100L
        const val FILE = 0xFFFFFFL shl 32
        val CARD = Value.Number(0x10)
        val FOCUSED = setOf(2L, 6L)
        val NO_FOCUS = setOf(3L, 7L)

        /** The grid for a point on the live picture, whatever form the picture has. */
        const val WIDTH = 640
        const val HEIGHT = 480
    }
}
