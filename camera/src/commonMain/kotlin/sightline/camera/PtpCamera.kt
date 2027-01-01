package sightline.camera

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sightline.ptp.Answer
import sightline.ptp.DeviceInfo
import sightline.ptp.LinkLost
import sightline.ptp.ObjectInfo
import sightline.ptp.Op
import sightline.ptp.PtpLink
import sightline.ptp.must
import sightline.ptp.numbers

/**
 * What the drivers of all brands share: one loop over the only link, the rules for the button and the dials, the words
 * for a refusal, and the way to the files. A driver says how its camera does each step, and nothing else.
 */
abstract class PtpCamera(protected val link: PtpLink, protected val device: DeviceInfo, start: CameraState = CameraState()) : Camera {
    override val name = device.name
    override val firmware = device.firmware
    final override val state = MutableStateFlow(start)
    final override val frame = MutableStateFlow<Frame?>(null)

    /** What the files of the brand have beyond the standards. */
    protected abstract val maker: Maker

    /** One thread at a time, so that the screens and the loop do not change the same fields together. */
    protected val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private var wantsLiveView = false
    private var rests = false

    /** A driver sets it to false when the camera ended the live picture by itself. The loop then starts it again. */
    protected var liveViewRuns = false

    /** The size of each file that the camera told already. */
    protected val sizes = mutableMapOf<Long, Long>()

    // The loop

    /** Reads what the camera is set to, and follows it from then on. */
    suspend fun begin() {
        readAll()
        prepare()
        scope.launch {
            try {
                loop()
            } catch (e: LinkLost) {
                state.update { it.copy(lost = e.message) }
            }
        }
    }

    /**
     * Live pictures as fast as the link gives them. The events come in between, because there is only one link. During a long exposure
     * there is no live picture, and a camera that answers only after it would seem to be gone.
     */
    private suspend fun loop() {
        var events = TimeSource.Monotonic.markNow()
        var slow = events
        while (true) {
            val exposes = state.value.exposes != null
            if (wantsLiveView != liveViewRuns && !exposes) {
                if (wantsLiveView) liveViewRuns = startLiveView() else endLiveView()
                if (wantsLiveView != liveViewRuns) delay(500.milliseconds)
            }
            if (liveViewRuns && !exposes) nextPicture() else delay(if (exposes) 50.milliseconds else 250.milliseconds)
            if (rests && !liveViewRuns) continue
            if (events.elapsedNow() > 200.milliseconds) {
                readEvents()
                events = TimeSource.Monotonic.markNow()
            }
            if (slow.elapsedNow() > 20.seconds) {
                seldom()
                slow = TimeSource.Monotonic.markNow()
            }
        }
    }

    protected suspend fun endLiveView() {
        stopLiveView()
        liveViewRuns = false
        frame.value = null
    }

    /** Fills [state] with all that the camera says. */
    protected abstract suspend fun readAll()

    /** What the camera needs once, before the loop starts. */
    protected open suspend fun prepare() {}

    /** False if the camera does not want to now. */
    protected abstract suspend fun startLiveView(): Boolean
    protected abstract suspend fun stopLiveView()

    /** Puts the next picture into [frame], or waits a little if there is none. */
    protected abstract suspend fun nextPicture()

    /** Asks the camera what is new. */
    protected abstract suspend fun readEvents()

    /** What it is enough to do each 20 seconds. */
    protected open suspend fun seldom() {}

    /** Gives back to the camera what the app took from it. */
    protected abstract suspend fun leave()

    final override suspend fun rest(on: Boolean) {
        rests = on
    }

    final override suspend fun liveView(on: Boolean) {
        wantsLiveView = on
    }

    final override suspend fun close() {
        scope.cancel()
        try {
            withContext(thread) { leave() }
        } catch (_: LinkLost) {
        }
        link.close()
    }

    /** A message that no button of the app caused. */
    protected fun say(message: String) = state.update { it.copy(note = message, noteNumber = it.noteNumber + 1) }

    // The settings

    /** Gives the answer of the camera, or null for a setting that it does not have. [state] has the new value after it. */
    protected abstract suspend fun change(setting: Setting, choice: Choice): Int?

    /** Whether the camera refused because one of its dials decides this. */
    protected abstract fun isOnTheDial(setting: Setting, answer: Int): Boolean

    /** Takes the dials from the camera, or gives them back. False if it refused. */
    protected abstract suspend fun moveDials(toPhone: Boolean): Boolean

    final override suspend fun set(setting: Setting, choice: Choice) = withContext(thread) {
        val answer = change(setting, choice) ?: return@withContext
        if (answer == Answer.Ok) return@withContext
        if (!state.value.phoneHasDials && isOnTheDial(setting, answer)) throw OnTheDial(setting)
        throw when (answer) {
            Answer.Busy -> CameraMessage("The camera is busy. Try again")
            Answer.AccessDenied -> CameraMessage("The camera does not allow a change of %1 now", title(setting))
            else -> CameraMessage("The camera did not take %1", choice.label)
        }
    }

    final override suspend fun takeDials(on: Boolean) = withContext(thread) {
        if (!moveDials(on)) throw CameraMessage("The camera is busy. Try again")
        state.update { it.copy(phoneHasDials = on) }
        readAll()
    }

    // The button

    /** Presses the button all the way down, which also focuses. Throws a [CameraMessage] if the camera takes no photo. */
    protected abstract suspend fun press(series: Boolean)

    /** Waits until a single photo is on the card, but not longer than [patience]. The camera may focus first, and needs the button until then. */
    protected open suspend fun untilTaken(before: CameraState, patience: Duration) {
        if (before.label(Setting.Release)?.startsWith("Self-timer") == true) return
        withTimeoutOrNull(patience) { state.first { it.newFiles > before.newFiles } }
    }

    /** Lets the button go, also after a [press] that failed. */
    protected abstract suspend fun release(series: Boolean)

    final override suspend fun takePhoto(held: StateFlow<Boolean>) = coroutineScope<Unit> {
        val before = state.value
        val long = before.longExposure.takeIf { !before.continuous }
        val watch = launch(start = CoroutineStart.LAZY) { long?.let { showExposure(it) } }
        try {
            press(before.continuous)
            watch.start()
            // A camera can take as long again to remove the noise
            if (before.continuous) held.first { !it } else untilTaken(before, 3.seconds + (long ?: Duration.ZERO) * 2)
        } finally {
            withContext(NonCancellable) {
                watch.cancelAndJoin()
                state.update { it.copy(exposes = null) }
                release(before.continuous)
            }
        }
    }

    /**
     * Tells the screen when the exposure began. The camera does not say so, and may focus first. But its live picture stands still from
     * then on, so the last one has the time. If the picture goes on for 2 seconds, the button has it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun showExposure(time: Duration) {
        val pressed = TimeSource.Monotonic.markNow()
        var last = pressed
        val still = withTimeoutOrNull(2.seconds) {
            frame.mapLatest {
                last = TimeSource.Monotonic.markNow()
                delay(300.milliseconds)
            }.first()
        }
        state.update { it.copy(exposes = Countdown(time, if (still != null) last else pressed)) }
    }

    // The files

    /** The endings of the files that the app shows. Null for all. */
    protected open val kinds: Set<String>? = null

    /** Tells [add] about each file on each card. Files with the same key are copies of one photo. This is the way of the standard, folder by folder. */
    protected open suspend fun list(add: (key: String, file: CameraFile) -> Unit) {
        for (card in cards()) walk(card, ROOT, "", add)
    }

    /** The cards that are in the camera. */
    protected open suspend fun cards(): List<Long> = link.must(Op.GetStorageIds).numbers().filter { it and 0xFFFF != 0L }

    private suspend fun walk(card: Long, folder: Long, path: String, add: (key: String, file: CameraFile) -> Unit) {
        for (one in inside(card, folder)) {
            if (one.format == ObjectInfo.FOLDER) walk(card, one.handle, one.name, add)
            else if (kinds?.contains(one.name.substringAfterLast('.').uppercase()) != false) {
                sizes[one.handle] = one.size
                add("$path ${one.name} ${one.date.take(8)} ${one.size}", CameraFile(one.handle, one.name, one.date))
            }
        }
    }

    /** The files and folders inside of one. */
    protected open suspend fun inside(card: Long, folder: Long): List<ObjectInfo> =
        link.must(Op.GetObjectHandles, card, 0, folder).numbers().mapNotNull { handle -> link.run(Op.GetObjectInfo, handle).takeIf { it.ok }?.let { ObjectInfo.parse(handle, it.data) } }

    protected open suspend fun askSize(id: Long): Long = ObjectInfo.parse(id, link.must(Op.GetObjectInfo, id).data).size
    protected abstract suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray

    /** Gives the answer of the camera. */
    protected open suspend fun remove(id: Long): Int = link.run(Op.DeleteObject, id, 0).code

    /** What the camera itself has as a thumbnail, for a file in which the app finds none. */
    protected open suspend fun thumbnail(file: CameraFile): Preview? = null

    /** A preview with so many bytes is good enough for the screen of a phone. */
    protected open val enoughForTheScreen = 150_000

    final override suspend fun files(): List<CameraFile> {
        val files = mutableMapOf<String, CameraFile>()
        list { key, file -> files[key] = files[key]?.run { copy(copies = copies + file.id) } ?: file }
        return files.values.sortedWith(
            compareByDescending<CameraFile> { it.date }.thenByDescending { it.name.substringBeforeLast('.') }.thenBy { it.kind == "RAW" }.thenBy { it.name },
        )
    }

    final override suspend fun size(file: CameraFile): Long = sizes[file.id] ?: askSize(file.id).also { sizes[file.id] = it }

    override suspend fun preview(file: CameraFile, detail: Detail): Preview? {
        val inside = inside(file, thumbnailOnly = detail == Detail.Small)
        val previews = inside.previews()
        val piece = when (detail) {
            Detail.Small -> previews.firstOrNull()
            Detail.Screen -> previews.firstOrNull { it.size > enoughForTheScreen } ?: previews.lastOrNull()?.takeIf { !file.jpeg || !it.isThumbnail }
            Detail.Full -> previews.lastOrNull()?.takeIf { !file.jpeg }
        }
        return when {
            piece != null -> Preview(whole(file, piece.at, piece.size.toLong()), inside.turns)
            file.jpeg && detail != Detail.Small -> Preview(whole(file, 0, size(file)), inside.turns)
            else -> thumbnail(file)
        }
    }

    final override suspend fun focusOf(file: CameraFile) = if (file.video) null else inside(file).focus()

    override suspend fun marked(file: CameraFile) = !file.video && inside(file).stars() > 0

    final override suspend fun read(file: CameraFile, each: suspend (part: ByteArray, done: Float) -> Unit) = parts(file, 0, size(file), each)

    override suspend fun delete(files: List<CameraFile>, gone: (CameraFile) -> Unit) = files.forEach { file ->
        for (id in listOf(file.id) + file.copies) when (remove(id)) {
            Answer.Ok -> {}
            Answer.WriteProtected -> throw CameraMessage("%1 is protected on the camera", file.name)
            else -> throw CameraMessage("The camera did not delete %1", file.name)
        }
        gone(file)
    }

    private fun inside(file: CameraFile, thumbnailOnly: Boolean = false) = Embedded(listOf(maker), thumbnailOnly) { at, count -> part(file, at, count) }

    private suspend fun whole(file: CameraFile, at: Long, size: Long): ByteArray {
        val all = ByteArray(size.toInt())
        var done = 0
        parts(file, at, size) { part, _ ->
            part.copyInto(all, done)
            done += part.size
        }
        return all
    }

    private suspend fun parts(file: CameraFile, from: Long, size: Long, each: suspend (part: ByteArray, done: Float) -> Unit) {
        var done = 0L
        while (done < size) {
            val part = part(file, from + done, minOf(CHUNK, size - done).toInt())
            if (part.isEmpty()) throw CameraMessage("The camera did not send all of %1", file.name)
            done += part.size
            each(part, done / size.toFloat())
        }
    }

    private companion object {
        const val CHUNK = 1L shl 20

        /** The folder that has all others. */
        const val ROOT = 0xFFFFFFFFL
    }
}
