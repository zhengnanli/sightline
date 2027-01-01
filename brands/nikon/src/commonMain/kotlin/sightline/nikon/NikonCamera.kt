package sightline.nikon

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.CameraState
import sightline.camera.Choice
import sightline.camera.Curve
import sightline.camera.LiveQuality
import sightline.camera.Prop
import sightline.camera.Plate
import sightline.camera.PtpCamera
import sightline.camera.Recipe
import sightline.camera.RecipeSlots
import sightline.camera.Setting
import sightline.camera.SettingState
import sightline.camera.raw
import sightline.camera.settingState
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.Event
import sightline.ptp.Op
import sightline.ptp.PropDesc
import sightline.ptp.PtpEvent
import sightline.ptp.PtpLink
import sightline.ptp.Reader
import sightline.ptp.Reply
import sightline.ptp.Value
import sightline.ptp.ValueType
import sightline.ptp.must
import sightline.ptp.numbers

internal class NikonCamera(link: PtpLink, device: DeviceInfo) : PtpCamera(link, device, CameraState(dialsDecide = true)), RecipeSlots {
    override val brand get() = Nikon.name
    override val plate = PLATE.takeIf { device.name == "Nikon Z f" }
    override val maker get() = NikonMaker
    override val recipes get() = this
    private var descriptions = mapOf<Setting, PropDesc>()
    private var quality = LiveQuality.Normal
    private var picture: LiveImage? = null

    /** The widths of the parts that a magnified live picture can show, the largest first. */
    private var zoomAreas = emptyList<Long>()
    private var burstNumber = 0L
    private var burstRuns = false

    /** Whether the app turned the exposure preview on, so that it turns it off at the end. */
    private var previews = false

    override fun title(setting: Setting) = if (setting == Setting.Look) "Picture Control" else super.title(setting)

    override suspend fun stopLiveView() {
        link.run(NikonOp.EndLiveView)
    }

    override suspend fun startLiveView(): Boolean {
        val prohibited = number(NikonProp.LiveViewProhibited) ?: 0
        if (prohibited != 0L) {
            say(reason(prohibited, whyNoLiveView) ?: "The camera does not allow live view now")
            delay(500.milliseconds)
            return false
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
        if (!started.ok && started.code != Answer.Busy || !ready()) return false
        previewExposure()
        return true
    }

    /** The live picture of photos gets as bright as the photo will be. That of videos is so always. */
    private suspend fun previewExposure() {
        if (!state.value.video && number(NikonProp.ExposurePreview) == 0L && write(NikonProp.ExposurePreview, 1, bytes = 1).ok) previews = true
    }

    override suspend fun nextPicture() {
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
    private suspend fun ready(patience: Duration = 3.seconds): Boolean {
        val start = TimeSource.Monotonic.markNow()
        while (start.elapsedNow() < patience) {
            val answer = link.run(NikonOp.DeviceReady).code
            if (answer != Answer.Busy) return answer == Answer.Ok
            delay(50.milliseconds)
        }
        return false
    }

    override suspend fun readEvents() {
        readNews()
        readMeter()
    }

    /** The camera changes these all the time, and not all cameras tell it as an event. */
    private suspend fun readMeter() {
        val meter = if (liveViewRuns && number(NikonProp.MeterRests) != 1L) number(NikonProp.Meter)?.toByte()?.let { it / 6f } else null
        val iso = if (liveViewRuns && state.value.label(Setting.Iso) == "Auto") number(NikonProp.IsoNow)?.toInt()?.takeIf { it > 0 } else null
        state.update { it.copy(meter = meter, isoNow = iso) }
    }

    private suspend fun readNews() {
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
            NikonEvent.PictureControlTuned -> prop(Setting.Look).code(state.value.video)?.let { changed += it }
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
        if (autoIso in changed) prop(Setting.Iso).code(state.value.video)?.let { changed += it }
        read(Setting.entries.filter { prop(it).code(state.value.video) in changed }.toSet())
    }

    private suspend fun readStatus() {
        val battery = number(NikonProp.Battery)?.toInt()
        val shots = number(NikonProp.ShotsLeft)?.toInt()
        state.update { it.copy(battery = battery, shotsLeft = shots) }
    }

    override suspend fun seldom() = readStatus()

    override suspend fun readAll() {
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
    private fun pictureControl() = (descriptions[Setting.Look]?.current as? Value.Number)?.number?.takeIf { it != 100L && NikonOp.SetPicCtrlData in device.operations }

    override suspend fun tune(name: String, choice: Choice?) = withContext(thread) {
        val number = pictureControl() ?: return@withContext
        val data = link.must(NikonOp.GetPicCtrlData, number, if (choice == null) 1 else 0, menu()).data
        if (choice != null) data[PictureControl.knobs.first { it.name == name }.place] = choice.id as Byte
        val answer = link.run(NikonOp.SetPicCtrlData, number, 1, menu(), data = data)
        ready()
        if (state.value.recipeInUse != null) readRecipes()
        read(setOf(Setting.Look))
        if (!answer.ok) throw if (choice == null) CameraMessage("The camera did not take the stored values") else CameraMessage("The camera did not take %1", "$name ${choice.label}")
    }

    private fun menu() = if (state.value.video) 1L else 0L

    private suspend fun factory(base: Int): ByteArray =
        link.run(NikonOp.GetPicCtrlData, base.toLong(), 0).takeIf { it.ok && it.data.size >= PictureControl.SIZE }?.data
            ?: throw CameraMessage("This camera has no %1 to build on", lookName(base).orEmpty())

    override fun slotName(slot: Int) = "C-${slot + 1}"

    override suspend fun recipe(file: ByteArray) = PictureControl.read(file, ::factory)

    override suspend fun put(slot: Int, recipe: Recipe) = withContext(thread) {
        val answer = link.run(NikonOp.SetPicCtrlData, FIRST_SLOT + slot, 0, menu(), data = recipe.data)
        ready()
        readRecipes()
        read(setOf(Setting.Look))
        val now = state.value.recipes[slot]
        if (!answer.ok) throw CameraMessage("The camera did not take %1", recipe.name)
        if (now?.about != recipe.about) throw CameraMessage("The camera changed %1: %2", recipe.name, now?.about ?: "the slot is empty")
    }

    /** A Z f with live view answered Busy each time. It is not known if the recipe was in use then, or if the menu belongs to the command. */
    override suspend fun remove(slot: Int) {
        if (state.value.recipeInUse == slot) state.value.settings[Setting.Look]?.choices?.find { it.label == "Standard" }?.let { set(Setting.Look, it) }
        withContext(thread) {
            for (command in listOf(longArrayOf(FIRST_SLOT + slot, menu()), longArrayOf(FIRST_SLOT + slot))) {
                ready()
                if (link.run(NikonOp.DeletePicCtrl, *command).ok) break
            }
            ready()
            readRecipes()
            read(setOf(Setting.Look))
        }
        if (state.value.recipes[slot] != null) throw CameraMessage("The camera does not let the app delete it. Delete it on the camera: shooting menu, Manage Picture Control")
    }

    override suspend fun use(slot: Int) {
        val value = Value.Number(FIRST_SLOT + slot)
        val choice = state.value.settings[Setting.Look]?.choices?.find { it.id == value }
            ?: throw CameraMessage("The camera does not offer its own Picture Controls now. The tone must be SDR")
        set(Setting.Look, choice)
    }

    /** Reads these settings and those that follow from them. */
    private suspend fun read(settings: Set<Setting>) {
        for (setting in Setting.entries) {
            if (setting !in settings && settings.none { setting in dependents[it].orEmpty() }) continue
            val prop = prop(setting)
            var desc = prop.code(state.value.video)?.let { describe(it) }
            if (setting == Setting.ShutterType && desc != null) desc = withElectronic(desc)
            if (setting == Setting.Iso && desc != null) desc = withAuto(desc)
            descriptions = if (desc == null) descriptions - setting else descriptions + (setting to desc)
            state.update { old ->
                val new = desc?.let { settingState(setting, prop, it) }
                val slot = if (setting == Setting.Look) (desc?.current as? Value.Number)?.slot() else old.recipeInUse
                old.copy(curve = if (setting == Setting.Tone) curves[new?.current?.label] ?: Curve.Rec709 else old.curve, recipeInUse = slot, settings = if (new == null) old.settings - setting else old.settings + (setting to new))
            }
            if (setting == Setting.Look) readTuning()
        }
    }

    /** The full electronic shutter is the silent mode of the camera. It goes before the shutter type. */
    private suspend fun withElectronic(desc: PropDesc): PropDesc {
        val silent = describe(NikonProp.SilentMode) ?: return desc
        val on = silent.current == Value.Number(1)
        return PropDesc(desc.type, desc.writable, if (on) ELECTRONIC else desc.current, desc.choices + ELECTRONIC)
    }

    private val autoIso get() = if (state.value.video) NikonProp.MovieAutoIso else NikonProp.AutoIso

    private suspend fun withAuto(desc: PropDesc): PropDesc {
        val auto = describe(autoIso) ?: return desc
        return PropDesc(desc.type, desc.writable || auto.writable, if (auto.current == Value.Number(1)) AUTO_ISO else desc.current, listOf(AUTO_ISO) + desc.choices)
    }

    private suspend fun setIso(code: Int, type: ValueType, value: Value): Int {
        val auto = value == AUTO_ISO
        if (auto != (descriptions[Setting.Iso]?.current == AUTO_ISO)) write(autoIso, if (auto) 1 else 0, bytes = 1).let { if (!it.ok) return it.code }
        return if (auto) Answer.Ok else write(code, type.write(value)).code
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
        fun label(value: Value) = (value as? Value.Number)?.takeIf { setting == Setting.Look }?.slot()?.let { state.value.recipes.getOrNull(it)?.name } ?: prop.label(value)
        return settingState(desc.current, offered, desc.writable, Value::raw, ::label)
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

    /** Null if the camera does not have the property. */
    private suspend fun number(code: Int): Long? {
        val data = link.run(Op.GetPropValue, code.toLong()).takeIf { it.ok }?.data ?: return null
        return data.foldRight(0L) { byte, rest -> (rest shl 8) or (byte.toLong() and 0xFF) }
    }

    private suspend fun write(code: Int, value: Long, bytes: Int): Reply = write(code, ByteArray(bytes) { (value shr 8 * it).toByte() })

    private suspend fun write(code: Int, value: ByteArray): Reply =
        link.run(if (code > 0xFFFF) NikonOp.SetLongPropValue else Op.SetPropValue, code.toLong(), data = value)

    override suspend fun change(setting: Setting, choice: Choice): Int? {
        val code = prop(setting).code(state.value.video) ?: return null
        val type: ValueType = descriptions[setting]?.type ?: return null
        val value = choice.id as Value
        suspend fun write() = when (setting) {
            Setting.ShutterType -> setShutterType(type, value)
            Setting.Iso -> setIso(code, type, value)
            else -> write(code, type.write(value)).code
        }
        var answer = write()
        if (answer == Answer.Busy && ready()) answer = write()
        read(setOf(setting))
        return answer
    }

    override fun isOnTheDial(setting: Setting, answer: Int) = answer == Answer.AccessDenied && setting in dials

    override suspend fun moveDials(toPhone: Boolean): Boolean {
        if (!link.run(NikonOp.ChangeCameraMode, if (toPhone) 1 else 0).ok) return false
        link.run(NikonOp.ChangeApplicationMode, 1)
        return true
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
    override suspend fun press(series: Boolean) {
        val number = if (series) 0xFFFFL else 1L
        if (number != burstNumber && write(NikonProp.BurstNumber, number, bytes = 2).ok) burstNumber = number
        if (!link.run(NikonOp.Capture, 0xFFFFFFFE, 0).ok) throw CameraMessage("The camera did not take a photo")
        burstRuns = series
    }

    override suspend fun untilTaken(before: CameraState, patience: Duration) {
        ready(patience)
    }

    override suspend fun release(series: Boolean) {
        if (!burstRuns) return
        burstRuns = false
        link.run(NikonOp.TerminateCapture, 0, 0)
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
     * The second card can be a second later with the same photo.
     */
    override suspend fun list(add: (key: String, file: CameraFile) -> Unit) {
        for (card in link.must(NikonOp.GetVendorStorageIds).numbers()) {
            val kinds = mutableMapOf<Long, String>()
            for ((format, kind) in formats) for (entry in entries(card, format)) kinds[entry.first] = kind
            for ((handle, date) in entries(card, 0)) {
                val name = "DSC_${(handle and 0x3FFF).toString().padStart(4, '0')}.${kinds[handle] ?: "NEF"}"
                add("${handle shr 14 and 0xFF} $name ${date.take(8)}", CameraFile(handle, name, date))
            }
        }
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

    override suspend fun askSize(id: Long): Long = Reader(link.must(NikonOp.GetObjectSize, id).data).u64()

    override suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray =
        link.must(NikonOp.GetPartialObject, file.id, at and 0xFFFFFFFF, at shr 32, count.toLong(), 0).data

    override val enoughForTheScreen = 300_000

    override suspend fun leave() {
        if (previews) write(NikonProp.ExposurePreview, 0, bytes = 1)
        if (liveViewRuns) link.run(NikonOp.EndLiveView)
        if (state.value.phoneHasDials) link.run(NikonOp.ChangeCameraMode, 0)
    }

    private fun reason(bits: Long, names: Map<Int, String>) = names.entries.find { bits shr it.key and 1 == 1L }?.value

    private companion object {
        /** The number of the first custom Picture Control, C-1. */
        const val FIRST_SLOT = 201L
        const val SLOTS = 9
        val ELECTRONIC = Value.Number(-1)

        /** The formats that the list of the camera can filter by. What is in none of them is a RAW. */
        val formats = listOf(0x3801L to "JPG", 0x300DL to "MOV", 0xB982L to "MP4", 0x380DL to "TIF", 0x3800L to "HIF")

        val curves = mapOf("N-Log" to Curve.NLog, "HLG" to Curve.Hlg)

        /** What the Z f and the Z fc keep on their dials until the app takes them. */
        val dials = setOf(Setting.Mode, Setting.Shutter, Setting.Iso, Setting.Compensation)
    }
}

/** The letters of the Z f: "Nikon" comes from the font Raleway, a little wider, and the two others follow a photo of the camera. */
private val PLATE = Plate(
    720, 136,
    "M26.5 54.1V112H-0.1V12H21L75.8 71.6V12H102.4V112H80.7ZM124.8 112V38.1H150.7V112ZM124.8 29.5V9.2H150.7V29.5Z" +
        "M229.2 112 206.3 82.2 196.9 90.4V112H170.9V9.2H196.9V68.9L226.8 38.1H254.2L223 69.9L256.8 112ZM307.6 113.4Q296.6 113.4 288 110.3" +
        "Q279.4 107.3 273.5 101.9Q267.6 96.5 264.5 89.6Q261.4 82.7 261.4 75.1Q261.4 67.4 264.5 60.5Q267.6 53.5 273.5 48.2Q279.4 42.9 288 39.8" +
        "Q296.6 36.7 307.6 36.7Q318.6 36.7 327.1 39.8Q335.7 42.9 341.6 48.2Q347.6 53.5 350.7 60.5Q353.7 67.4 353.7 75.1Q353.7 82.7 350.7 89.6" +
        "Q347.6 96.5 341.7 101.9Q335.7 107.3 327.2 110.3Q318.6 113.4 307.6 113.4ZM288 75.1Q288 80.9 290.6 85.3Q293.2 89.8 297.6 92.2" +
        "Q302 94.7 307.6 94.7Q313.1 94.7 317.5 92.2Q322 89.7 324.6 85.3Q327.1 80.8 327.1 75Q327.1 69.3 324.6 64.8Q322 60.4 317.5 57.9" +
        "Q313.1 55.5 307.6 55.5Q302 55.5 297.6 58Q293.2 60.5 290.6 64.9Q288 69.3 288 75.1ZM452 112H426.1V70.5Q426.1 63 422.8 59.6" +
        "Q419.5 56.2 414.1 56.2Q410.4 56.2 406.6 57.9Q402.7 59.6 399.5 62.6Q396.4 65.6 394.8 69.6V112H368.8V38.1H392.2V50.6Q395.5 46.2 400.4 43.1" +
        "Q405.4 40 411.9 38.4Q418.4 36.7 425.8 36.7Q434.3 36.7 439.5 39.3Q444.7 41.9 447.4 46.1Q450.1 50.3 451 55.2Q452 60.1 452 64.8ZM516.4,20.5" +
        "A8.5,8.5 0 0 1 524.9,12L619.1,12A5,5 0 0 1 623.3,19.8L575.7,91.9A2,2 0 0 0 577.3,95L623.9,95A8.5,8.5 0 0 1 632.4,103.5L632.4,103.5" +
        "A8.5,8.5 0 0 1 623.9,112L522.7,112A5,5 0 0 1 518.5,104.2L566.1,32.1A2,2 0 0 0 564.5,29L524.9,29A8.5,8.5 0 0 1 516.4,20.5ZM588.5,29" +
        "A2.5,2.5 0 0 0 586.4,30.1L546.2,91.1A2.5,2.5 0 0 0 548.3,95L553.3,95A2.5,2.5 0 0 0 555.4,93.9L595.6,32.9A2.5,2.5 0 0 0 593.5,29Z" +
        "M674.4,94.2A19,19 0 0 1 653,109.8A8,8 0 0 0 650.8,125.6A35,35 0 0 0 690.1,97L697.7,53.7A12,12 0 0 1 712.1,44A8,8 0 0 0 715.4,28.4" +
        "A28,28 0 0 0 682,50.9ZM654.4,72A7,7 0 0 0 661.4,79L708.4,79A7,7 0 0 0 715.4,72L715.4,72A7,7 0 0 0 708.4,65L661.4,65A7,7 0 0 0 654.4,72Z",
)
