package sightline.nikon

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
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
import sightline.camera.Camera
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.CameraState
import sightline.camera.Choice
import sightline.camera.Detail
import sightline.camera.Frame
import sightline.camera.LiveQuality
import sightline.camera.OnTheDial
import sightline.camera.Preview
import sightline.camera.Recipe
import sightline.camera.Setting
import sightline.camera.SettingState
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.Event
import sightline.ptp.LinkLost
import sightline.ptp.Op
import sightline.ptp.PropDesc
import sightline.ptp.PtpEvent
import sightline.ptp.PtpLink
import sightline.ptp.Reader
import sightline.ptp.Reply
import sightline.ptp.Value
import sightline.ptp.ValueType
import sightline.ptp.must

internal class NikonCamera(private val link: PtpLink, private val device: DeviceInfo) : Camera {
    override val name = device.model.replace('_', ' ').trim()
    override val firmware = device.firmware
    override val state = MutableStateFlow(CameraState())
    override val frame = MutableStateFlow<Frame?>(null)

    /** One thread at a time, so that the screens and the loop do not change the same fields together. */
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private var descriptions = mapOf<Setting, PropDesc>()
    private var wantsLiveView = false
    private var rests = false
    private var liveViewRuns = false
    private var quality = LiveQuality.Normal
    private var picture: LiveImage? = null

    /** The widths of the parts that a magnified live picture can show, the largest first. */
    private var zoomAreas = emptyList<Long>()
    private var burstNumber = 0L

    /** Whether the app turned the exposure preview on, so that it turns it off at the end. */
    private var previews = false
    private val sizes = mutableMapOf<Long, Long>()

    suspend fun begin() {
        readAll()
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
            if (wantsLiveView != liveViewRuns) switchLiveView()
            if (liveViewRuns) nextPicture() else delay(250.milliseconds)
            if (rests && !liveViewRuns) continue
            if (events.elapsedNow() > 200.milliseconds) {
                readEvents()
                events = TimeSource.Monotonic.markNow()
            }
            if (slow.elapsedNow() > 20.seconds) {
                readStatus()
                slow = TimeSource.Monotonic.markNow()
            }
        }
    }

    private suspend fun switchLiveView() {
        if (!wantsLiveView) {
            link.run(NikonOp.EndLiveView)
            liveViewRuns = false
            frame.value = null
            return
        }
        val prohibited = number(NikonProp.LiveViewProhibited) ?: 0
        if (prohibited != 0L) {
            say(reason(prohibited, whyNoLiveView) ?: "The camera does not allow live view now")
            return delay(1.seconds)
        }
        write(NikonProp.LiveViewSize, 3, bytes = 1)
        if (!write(NikonProp.LiveViewCompression, longArrayOf(0, 3, 5)[quality.ordinal], bytes = 1).ok) {
            write(NikonProp.LiveViewCompression, longArrayOf(0, 2, 4)[quality.ordinal], bytes = 1)
        }
        if (state.value.zoom > 0) zoom(0)
        // The list depends on the size. The smallest part has only 256 points in a line, too few to judge a focus
        zoomAreas = describe(NikonProp.ZoomArea)?.choices.orEmpty().mapNotNull { (it as? Value.Number)?.number }.filter { it != 0L }.sortedDescending().take(3)
        state.update { it.copy(zooms = zoomAreas.size) }
        val started = link.run(NikonOp.StartLiveView)
        liveViewRuns = (started.ok || started.code == Answer.Busy) && ready()
        if (liveViewRuns) previewExposure() else delay(500.milliseconds)
    }

    /** The live picture of photos gets as bright as the photo will be. That of videos is so always. */
    private suspend fun previewExposure() {
        if (!state.value.video && number(NikonProp.ExposurePreview) == 0L && write(NikonProp.ExposurePreview, 1, bytes = 1).ok) previews = true
    }

    private suspend fun nextPicture() {
        val reply = link.run(NikonOp.GetLiveImage)
        if (reply.ok && reply.data.size > 512) {
            val image = LiveImage(reply.data)
            picture = image
            frame.value = image.frame()
            image.recording?.let { now -> if (now != state.value.recording) state.update { it.copy(recording = now) } }
        } else {
            if (reply.code == NikonAnswer.NotLiveView) liveViewRuns = false
            delay(30.milliseconds)
        }
    }

    /** Waits until the camera is done with the last thing it was told. */
    private suspend fun ready(): Boolean {
        repeat(60) {
            val answer = link.run(NikonOp.DeviceReady).code
            if (answer != Answer.Busy) return answer == Answer.Ok
            delay(50.milliseconds)
        }
        return false
    }

    private suspend fun readEvents() {
        val reply = link.run(NikonOp.GetEvents, 0)
        if (!reply.ok || reply.data.size < 4) return
        val reader = Reader(reply.data)
        val events = List(reader.u32().toInt()) {
            val code = reader.u16()
            PtpEvent(code, List(reader.u16()) { reader.u32() })
        }
        val changed = mutableSetOf<Int>()
        for (event in events) when (event.code) {
            Event.PropChanged -> event.params.firstOrNull()?.let { changed += it.toInt() }
            Event.ObjectAdded -> state.update { it.copy(newFiles = it.newFiles + 1) }
            NikonEvent.MovieStarted -> state.update { it.copy(recording = true) }
            NikonEvent.MovieComplete -> state.update { it.copy(recording = false) }
            NikonEvent.PictureControlTuned -> prop(Setting.PictureControl).code(state.value.video)?.let { changed += it }
            NikonEvent.MovieInterrupted -> {
                state.update { it.copy(recording = false) }
                say("The camera stopped the recording")
            }
        }
        if (NikonProp.VideoSelected in changed) {
            readAll()
            return previewExposure()
        }
        if (NikonProp.Battery in changed || NikonProp.ShotsLeft in changed) readStatus()
        if (NikonProp.SilentMode in changed) changed += NikonProp.ShutterType
        read(Setting.entries.filter { prop(it).code(state.value.video) in changed }.toSet())
    }

    private suspend fun readStatus() {
        val battery = number(NikonProp.Battery)?.toInt()
        val shots = number(NikonProp.ShotsLeft)?.toInt()
        state.update { it.copy(battery = battery, shotsLeft = shots) }
    }

    private suspend fun readAll() {
        val video = number(NikonProp.VideoSelected) == 1L
        descriptions = emptyMap()
        state.update { it.copy(video = video, settings = emptyMap()) }
        readStatus()
        readRecipes()
        read(Setting.entries.toSet())
    }

    /** Photos and videos have their own slots. */
    private suspend fun readRecipes() {
        if (NikonOp.SetPicCtrlData !in device.operations) return
        val recipes = List(SLOTS) { slot -> link.run(NikonOp.GetPicCtrlData, FIRST_SLOT + slot, 0, menu()).takeIf { it.ok }?.data?.let(PictureControl::recipe) }
        state.update { it.copy(recipes = recipes) }
    }

    /** Reads the values of the Picture Control in use, and the stored ones. */
    private suspend fun readTuning() {
        val number = pictureControl()
        val pair = number?.let { listOf(0L, 1L).map { stored -> link.run(NikonOp.GetPicCtrlData, it, stored, menu()) } }
        val capability = number?.let { link.run(NikonOp.GetPicCtrlCapability, it) }
        if (pair == null || capability == null || !capability.ok || pair.any { !it.ok || it.data.size < PictureControl.SIZE }) {
            return state.update { it.copy(tuning = emptyMap(), tuned = false, look = null) }
        }
        val (now, stored) = pair.map { it.data }
        val tuned = PictureControl.knobs.any { now[it.place] != stored[it.place] }
        state.update { it.copy(tuning = PictureControl.tuning(now, capability.data), tuned = tuned, look = PictureControl.recipe(now)?.taste) }
    }

    /** The number of the one in use. A video can have the same as a photo, and then the photo menu has the values. */
    private fun pictureControl() = (descriptions[Setting.PictureControl]?.current as? Value.Number)?.number?.takeIf { it != 100L && NikonOp.SetPicCtrlData in device.operations }

    override suspend fun tune(name: String, choice: Choice?) = withContext(thread) {
        val number = pictureControl() ?: return@withContext
        val data = link.must(NikonOp.GetPicCtrlData, number, if (choice == null) 1 else 0, menu()).data
        if (choice != null) data[PictureControl.knobs.first { it.name == name }.place] = choice.id as Byte
        val answer = link.run(NikonOp.SetPicCtrlData, number, 1, menu(), data = data)
        ready()
        if (state.value.recipeInUse != null) readRecipes()
        read(setOf(Setting.PictureControl))
        if (!answer.ok) throw CameraMessage("The camera did not take " + (choice?.let { "$name ${it.label}" } ?: "the stored values"))
    }

    private fun menu() = if (state.value.video) 1L else 0L

    private suspend fun factory(base: Int): ByteArray =
        link.run(NikonOp.GetPicCtrlData, base.toLong(), 0).takeIf { it.ok && it.data.size >= PictureControl.SIZE }?.data
            ?: throw CameraMessage("This camera has no ${lookName(base)} to build on")

    override suspend fun recipe(file: ByteArray) = PictureControl.read(file, ::factory)

    /** The Z f has a command to empty a slot, too, but it answers that it is busy. */
    override suspend fun put(slot: Int, recipe: Recipe) = withContext(thread) {
        val answer = link.run(NikonOp.SetPicCtrlData, FIRST_SLOT + slot, 0, menu(), data = recipe.data)
        ready()
        readRecipes()
        read(setOf(Setting.PictureControl))
        val now = state.value.recipes[slot]
        if (!answer.ok) throw CameraMessage("The camera did not take ${recipe.name}")
        if (now?.about != recipe.about) throw CameraMessage("The camera changed ${recipe.name}: ${now?.about ?: "the slot is empty"}")
    }

    override suspend fun use(slot: Int) {
        val value = Value.Number(FIRST_SLOT + slot)
        val choice = state.value.settings[Setting.PictureControl]?.choices?.find { it.id == value }
            ?: throw CameraMessage("The camera does not offer its own Picture Controls now. The tone must be SDR")
        set(Setting.PictureControl, choice)
    }

    /** Reads these settings and those that follow from them. */
    private suspend fun read(settings: Set<Setting>) {
        for (setting in Setting.entries) {
            if (setting !in settings && settings.none { setting in dependents[it].orEmpty() }) continue
            val prop = prop(setting)
            var desc = prop.code(state.value.video)?.let { describe(it) }
            if (setting == Setting.ShutterType && desc != null) desc = withElectronic(desc)
            descriptions = if (desc == null) descriptions - setting else descriptions + (setting to desc)
            state.update { old ->
                val new = desc?.let { settingState(setting, prop, it) }
                val slot = if (setting == Setting.PictureControl) (desc?.current as? Value.Number)?.slot() else old.recipeInUse
                old.copy(recipeInUse = slot, settings = if (new == null) old.settings - setting else old.settings + (setting to new))
            }
            if (setting == Setting.PictureControl) readTuning()
        }
    }

    /** The full electronic shutter is the silent mode of the camera. It goes before the shutter type. */
    private suspend fun withElectronic(desc: PropDesc): PropDesc {
        val silent = describe(NikonProp.SilentMode) ?: return desc
        val on = silent.current == Value.Number(1)
        return PropDesc(desc.type, desc.writable, if (on) ELECTRONIC else desc.current, desc.choices + ELECTRONIC)
    }

    private suspend fun setShutterType(type: ValueType, value: Value): Int {
        val silent = write(NikonProp.SilentMode, if (value == ELECTRONIC) 1 else 0, bytes = 1).code
        return if (value == ELECTRONIC) silent else write(NikonProp.ShutterType, type.write(value)).code
    }

    private fun settingState(setting: Setting, prop: Prop, desc: PropDesc): SettingState {
        // The color temperature has steps of 10 K. The app offers those of 100 K
        val offered = if (setting != Setting.Kelvin) desc.choices else desc.choices.filter {
            it == desc.current || (it as? Value.Number)?.number?.mod(100L) == 0L
        }
        fun label(value: Value) = (value as? Value.Number)?.takeIf { setting == Setting.PictureControl }?.slot()?.let { state.value.recipes.getOrNull(it)?.name } ?: prop.label(value)
        return SettingState(
            current = Choice(desc.current, label(desc.current) ?: raw(desc.current)),
            choices = offered.mapNotNull { value -> label(value)?.let { Choice(value, it) } },
            writable = desc.writable,
        )
    }

    private fun Value.Number.slot() = (number - FIRST_SLOT).toInt().takeIf { it in 0 until SLOTS }

    private fun prop(setting: Setting): Prop =
        if (setting == Setting.Tone) {
            toneProp((descriptions[Setting.FileType]?.current as? Value.Number)?.number)
        } else {
            props[setting] ?: Prop(null, null) { null }
        }

    private suspend fun describe(code: Int): PropDesc? {
        val long = code > 0xFFFF
        val reply = link.run(if (long) NikonOp.GetLongPropDesc else Op.GetPropDesc, code.toLong())
        if (!reply.ok) return null
        val codeSize = if (long && Reader(reply.data).u32() == code.toLong()) 4 else 2
        return try {
            PropDesc.parse(reply.data, codeSize)
        } catch (_: IndexOutOfBoundsException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** A value that the app does not know, for a report. */
    private fun raw(value: Value) = if (value is Value.Number) "0x" + value.number.toString(16).uppercase() else "?"

    /** Null if the camera does not have the property. */
    private suspend fun number(code: Int): Long? {
        val data = link.run(Op.GetPropValue, code.toLong()).takeIf { it.ok }?.data ?: return null
        return data.foldRight(0L) { byte, rest -> (rest shl 8) or (byte.toLong() and 0xFF) }
    }

    private suspend fun write(code: Int, value: Long, bytes: Int): Reply = write(code, ByteArray(bytes) { (value shr 8 * it).toByte() })

    private suspend fun write(code: Int, value: ByteArray): Reply =
        link.run(if (code > 0xFFFF) NikonOp.SetLongPropValue else Op.SetPropValue, code.toLong(), data = value)

    override suspend fun set(setting: Setting, choice: Choice) = withContext(thread) {
        val code = prop(setting).code(state.value.video) ?: return@withContext
        val type: ValueType = descriptions[setting]?.type ?: return@withContext
        val value = choice.id as Value
        suspend fun write() = if (setting == Setting.ShutterType) setShutterType(type, value) else write(code, type.write(value)).code
        var answer = write()
        if (answer == Answer.Busy && ready()) answer = write()
        read(setOf(setting))
        when (answer) {
            Answer.Ok -> {}
            Answer.AccessDenied ->
                if (setting in dials && !state.value.phoneHasDials) throw OnTheDial(setting)
                else throw CameraMessage("The camera does not allow a change of ${setting.title} now")
            else -> throw CameraMessage("The camera did not take ${choice.label}")
        }
    }

    override suspend fun takeDials(on: Boolean) = withContext(thread) {
        if (!link.run(NikonOp.ChangeCameraMode, if (on) 1 else 0).ok) throw CameraMessage("The camera is busy. Try again")
        link.run(NikonOp.ChangeApplicationMode, 1)
        state.update { it.copy(phoneHasDials = on) }
        readAll()
    }

    override suspend fun rest(on: Boolean) {
        rests = on
    }

    override suspend fun liveView(on: Boolean) {
        wantsLiveView = on
    }

    /** The camera takes a new quality only at the start of live view, and not while it records. */
    override suspend fun quality(quality: LiveQuality) {
        if (quality == this.quality) return
        this.quality = quality
        if (liveViewRuns && !state.value.recording) {
            link.run(NikonOp.EndLiveView)
            liveViewRuns = false
        }
    }

    override suspend fun record(on: Boolean) {
        if (on && state.value.zoom > 0) zoom(0) // else the camera refuses
        if (link.run(if (on) NikonOp.StartMovie else NikonOp.EndMovie).ok) return state.update { it.copy(recording = on) }
        if (!on) throw CameraMessage("The camera did not stop. Press its record button")
        throw CameraMessage(
            reason(number(NikonProp.MovieProhibited) ?: 0, whyNoMovie)
                ?: if (state.value.video) "The camera did not start to record" else whyNoMovie.getValue(13),
        )
    }

    /**
     * Focuses and takes the photo to the card, like the button of the camera. In a continuous release mode the camera
     * takes as many photos as the burst number says, or until it gets the command to stop.
     */
    override suspend fun takePhoto(held: StateFlow<Boolean>) {
        val series = state.value.continuous
        val number = if (series) 0xFFFFL else 1L
        if (number != burstNumber && write(NikonProp.BurstNumber, number, bytes = 2).ok) burstNumber = number
        if (!link.run(NikonOp.Capture, 0xFFFFFFFE, 0).ok) throw CameraMessage("The camera did not take a photo")
        if (series) try {
            held.first { !it }
        } finally {
            withContext(NonCancellable) { link.run(NikonOp.TerminateCapture, 0, 0) }
        }
        ready()
    }

    override suspend fun focusAt(x: Float, y: Float) {
        val (placeX, placeY) = picture?.place(x, y) ?: return
        link.run(NikonOp.ChangeAfArea, placeX, placeY)
        // In video, AF-C and AF-F follow the new point without a push
        val mode = state.value.label(Setting.FocusMode)
        if (mode == "MF" || state.value.video && mode != "AF-S") return
        link.run(NikonOp.AfDrive)
        ready()
    }

    override suspend fun zoom(step: Int) {
        if (write(NikonProp.ZoomArea, if (step == 0) 0 else zoomAreas[step - 1], bytes = 2).ok) state.update { it.copy(zoom = step) }
        else throw CameraMessage("The camera does not magnify the picture now")
    }

    /**
     * The Z f refuses the standard way, which asks for each file. Its own list has all files of a card with their dates.
     * With two cards that hold the same photos, the list has each photo once. The second card can be a second later.
     */
    override suspend fun files(): List<CameraFile> {
        val files = mutableMapOf<String, CameraFile>()
        for (card in numbers(link.must(NikonOp.GetVendorStorageIds))) {
            val kinds = mutableMapOf<Long, String>()
            for ((format, kind) in formats) for (entry in entries(card, format)) kinds[entry.first] = kind
            for ((handle, date) in entries(card, 0)) {
                val name = "DSC_${(handle and 0x3FFF).toString().padStart(4, '0')}.${kinds[handle] ?: "NEF"}"
                val key = "${handle shr 14 and 0xFF} $name ${date.take(8)}"
                files[key] = files[key]?.run { copy(copies = copies + handle) } ?: CameraFile(handle, name, date)
            }
        }
        return files.values.sortedWith(compareByDescending<CameraFile> { it.date }.thenByDescending { it.id and 0x3FFF }.thenBy { it.name })
    }

    /** The handles of the files of one kind, or of all for 0, with their dates. */
    private suspend fun entries(card: Long, format: Long): List<Pair<Long, String>> {
        val reply = link.run(NikonOp.GetObjectsMetaData, card, format)
        if (format == 0L && !reply.ok) throw CameraMessage("This camera does not list its files")
        if (reply.data.size < 8) return emptyList()
        val reader = Reader(reply.data, 4)
        return List(reader.u32().toInt()) {
            val handle = reader.u32()
            reader.skip(5) // zeros on the Z f, and hundredths of a second
            val (second, minute, hour, day, month) = List(5) { reader.u8() }
            val year = reader.u16()
            fun two(number: Int) = number.toString().padStart(2, '0')
            handle to "$year${two(month)}${two(day)}T${two(hour)}${two(minute)}${two(second)}"
        }
    }

    private fun numbers(reply: Reply): List<Long> =
        if (reply.ok && reply.data.size >= 4) with(Reader(reply.data)) { List(u32().toInt()) { u32() } } else emptyList()

    override suspend fun size(file: CameraFile): Long =
        sizes[file.id] ?: Reader(link.must(NikonOp.GetObjectSize, file.id).data).u64().also { sizes[file.id] = it }

    private suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray =
        link.must(NikonOp.GetPartialObject, file.id, at and 0xFFFFFFFF, at shr 32, count.toLong(), 0).data

    override suspend fun preview(file: CameraFile, detail: Detail): Preview? {
        val inside = Embedded(firstOnly = detail == Detail.Small) { at, count -> part(file, at, count) }
        val previews = inside.previews()
        if (detail == Detail.Full && file.jpeg) return Preview(whole(file, 0, size(file)), inside.turns)
        val piece = when (detail) {
            Detail.Small -> previews.firstOrNull()
            Detail.Screen -> previews.firstOrNull { it.size > 300_000 } ?: previews.lastOrNull()
            Detail.Full -> previews.lastOrNull()
        } ?: return null
        return Preview(whole(file, piece.at, piece.size.toLong()), inside.turns)
    }

    private suspend fun whole(file: CameraFile, at: Long, size: Long): ByteArray {
        val all = ByteArray(size.toInt())
        var done = 0
        while (done < all.size) {
            val part = part(file, at + done, minOf(CHUNK.toInt(), all.size - done))
            if (part.isEmpty()) throw CameraMessage("The camera did not send all of ${file.name}")
            part.copyInto(all, done)
            done += part.size
        }
        return all
    }

    override suspend fun focusOf(file: CameraFile) = if (file.video) null else Embedded { at, count -> part(file, at, count) }.focus()

    override suspend fun marked(file: CameraFile) = !file.video && Embedded { at, count -> part(file, at, count) }.stars() > 0

    override suspend fun read(file: CameraFile, each: suspend (part: ByteArray, done: Float) -> Unit) {
        val size = size(file)
        var at = 0L
        while (at < size) {
            val part = part(file, at, minOf(CHUNK, size - at).toInt())
            if (part.isEmpty()) throw CameraMessage("The camera did not send all of ${file.name}")
            at += part.size
            each(part, at / size.toFloat())
        }
    }

    override suspend fun delete(file: CameraFile) {
        for (id in listOf(file.id) + file.copies) when (link.run(Op.DeleteObject, id, 0).code) {
            Answer.Ok -> {}
            Answer.WriteProtected -> throw CameraMessage("${file.name} is protected on the camera")
            else -> throw CameraMessage("The camera did not delete ${file.name}")
        }
    }

    override suspend fun close() {
        scope.cancel()
        try {
            if (previews) write(NikonProp.ExposurePreview, 0, bytes = 1)
            if (liveViewRuns) link.run(NikonOp.EndLiveView)
            if (state.value.phoneHasDials) link.run(NikonOp.ChangeCameraMode, 0)
        } catch (_: LinkLost) {
        }
        link.close()
    }

    /** A message that no button of the app caused. */
    private fun say(message: String) = state.update { it.copy(note = message, noteNumber = it.noteNumber + 1) }

    private fun reason(bits: Long, names: Map<Int, String>) = names.entries.find { bits shr it.key and 1 == 1L }?.value

    private companion object {
        const val CHUNK = 1L shl 20

        /** The number of the first custom Picture Control, C-1. */
        const val FIRST_SLOT = 201L
        const val SLOTS = 9
        val ELECTRONIC = Value.Number(-1)

        /** The formats that the list of the camera can filter by. What is in none of them is a RAW. */
        val formats = listOf(0x3801L to "JPG", 0x300DL to "MOV", 0xB982L to "MP4", 0x380DL to "TIF", 0x3800L to "HIF")

        /** What the Z f and the Z fc keep on their dials until the app takes them. */
        val dials = setOf(Setting.Mode, Setting.Shutter, Setting.Iso, Setting.AutoIso, Setting.Compensation)
    }
}
