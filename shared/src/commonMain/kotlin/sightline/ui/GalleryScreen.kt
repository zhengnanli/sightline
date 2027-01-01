package sightline.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import sightline.Album
import sightline.CardAlbum
import sightline.Model
import sightline.OnBack
import sightline.camera.Camera
import sightline.camera.CameraFile
import sightline.camera.Detail
import sightline.camera.FocusBox
import sightline.tr

private enum class Kind(val title: String, val has: (CameraFile) -> Boolean) {
    All("All", { true }), Jpeg("JPEG", { it.jpeg }), Raw("RAW", { !it.jpeg && !it.video }), Video("Video", { it.video }),
}

/** What is open on the whole screen, and what lies beside it. */
class Photos(val album: Album, val files: List<CameraFile>, val first: Int, val thumbs: Map<Long, ImageBitmap?>)

/** The files on the camera or on the phone. */
@Composable
fun GalleryScreen(model: Model, camera: Camera?, wide: Boolean, onOpen: (Photos) -> Unit) {
    val card = remember(camera) { camera?.let { CardAlbum(model, it) } }
    val albums = listOfNotNull(card, model.phone)
    var chosen by remember(albums) { mutableStateOf(albums.first()) }
    val state = camera?.state?.collectAsState()?.value
    val prefs by model.prefs.collectAsState()
    key(chosen) {
        AlbumGrid(model, chosen, if (chosen == card) state?.newFiles else prefs.saved, wide, onOpen) { modifier ->
            if (albums.size > 1) Segments(albums, chosen, { if (it == card) tr("Camera") else tr("Phone") }, modifier) { chosen = it }
        }
    }
}

private val tileSizes = listOf(0.42f, 0.65f, 1f, 1.5f, 2.3f)

/** The files by day. A tap opens a picture. A long press starts to select. Two fingers make the pictures larger or smaller. It reads the album again when [news] changes. */
@Composable
private fun AlbumGrid(model: Model, album: Album, news: Any?, wide: Boolean, onOpen: (Photos) -> Unit, albums: @Composable (Modifier) -> Unit) {
    val onPhone = album == model.phone
    val all by album.files.collectAsState()
    val prefs by model.prefs.collectAsState()
    val waiting by model.queue.collectAsState()
    val queue = if (onPhone) emptyList() else waiting
    var reading by remember { mutableStateOf(true) }
    var kind by remember { mutableStateOf(Kind.All) }
    var selected by remember { mutableStateOf(emptySet<CameraFile>()) }
    var asked by remember { mutableStateOf(emptyList<CameraFile>()) }
    val thumbs = remember { mutableStateMapOf<Long, ImageBitmap?>() }
    LaunchedEffect(news) {
        reading = true
        val job = model.act { album.read() }
        try {
            job.join()
            reading = false
        } finally {
            job.cancel() // another screen wants the link
        }
    }
    val files = all.filter(kind.has)

    val kinds = @Composable { modifier: Modifier -> Segments(Kind.entries, kind, { tr(it.title) }, modifier) { kind = it } }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive((if (wide) 122.dp else 96.dp) * tileSizes[prefs.tiles + 2]),
            Modifier.fillMaxSize().semantics { contentDescription = tr("The files") }.pointerInput(Unit) {
                pinch { step -> model.change { it.copy(tiles = (it.tiles + step).coerceIn(-2, 2)) } }
            },
            contentPadding = PaddingValues(bottom = 84.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp), Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Title(tr("Gallery"))
                            Words(if (reading) tr("Reading") else count(files), size = 14, color = Tint.dim, lines = 1)
                        }
                        albums(Modifier.width(170.dp))
                        if (wide) kinds(Modifier.padding(start = 10.dp).width(270.dp))
                    }
                    if (!wide) kinds(Modifier.fillMaxWidth())
                }
            }
            for ((day, ofDay) in files.groupBy { it.day }) {
                item(key = day, span = { GridItemSpan(maxLineSpan) }) {
                    val missing = if (onPhone) emptyList() else ofDay.filter { !model.isSaved(it, prefs) && it !in queue }
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Words(dayName(day), Modifier.weight(1f), size = 17, weight = FontWeight.SemiBold, lines = 1, shrink = true)
                        if (missing.isNotEmpty()) WordButton(tr("Get %1 new", missing.size)) { model.get(missing) }
                        val whole = selected.containsAll(ofDay)
                        WordButton(if (whole) tr("Deselect day") else tr("Select day")) { selected = if (whole) selected - ofDay.toSet() else selected + ofDay }
                    }
                }
                items(ofDay, key = { it.id }) { file ->
                    Thumb(album, file, thumbs, prefs.tiles < 0, file in selected, !onPhone && model.isSaved(file, prefs), file in queue, onLong = { selected = selected + file }) {
                        if (selected.isEmpty()) onOpen(Photos(album, files, files.indexOf(file), thumbs))
                        else selected = if (file in selected) selected - file else selected + file
                    }
                }
            }
        }
        if (files.isEmpty() && !reading) Words(if (onPhone) tr("What you get from the camera comes here") else tr("No files of this kind are on the card"), Modifier.align(Alignment.Center), color = Tint.dim)
        val bar = Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 520.dp).clip(RoundedCornerShape(30.dp)).background(Tint.bar)
        if (queue.isNotEmpty()) Copying(model, queue, bar)
        else if (selected.isNotEmpty()) Row(bar.padding(7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Words(count(selected), Modifier.weight(1f).padding(start = 14.dp), weight = FontWeight.SemiBold, lines = 1)
            RoundButton(Icons.close, tr("Clear")) { selected = emptySet() }
            RoundButton(Icons.trash, tr("Delete"), color = Tint.record) { asked = selected.toList() }
            Push(if (onPhone) tr("Share") else tr("Get"), weight = Weight.Main) {
                val chosen = selected.toList()
                if (onPhone) model.act { model.phone.share(chosen) } else model.get(chosen)
                selected = emptySet()
            }
        }
        AskToDelete(model, album, asked, all, { asked = emptyList() }) { selected = emptySet() }
    }
}

/** Asks before files go away. A photo has a RAW and a JPEG, and the user may mean both. */
@Composable
private fun AskToDelete(model: Model, album: Album, files: List<CameraFile>, all: List<CameraFile>, onClose: () -> Unit, onDone: (gone: List<CameraFile>) -> Unit) {
    val scope = rememberCoroutineScope()
    if (files.isEmpty()) return
    val shots = files.map { it.shot }.toSet()
    val one = files.size == 1
    val twins = all.filter { it.shot in shots && it !in files }
    val delete = { chosen: List<CameraFile> ->
        onClose()
        scope.launch {
            model.delete(chosen, album).join()
            onDone(chosen - album.files.value.toSet()) // an iPhone asks again, and the user may say no there
        }
        Unit
    }
    Ask(
        if (one) tr("Delete %1?", files[0].name) else tr("Delete %1 files?", files.size),
        tr(
            if (album == model.phone) {
                if (one) "The phone keeps it in its trash for 30 days. The camera keeps its own file." else "The phone keeps them in its trash for 30 days. The camera keeps its own files."
            } else if (one) "This deletes it from all cards of the camera, and nothing brings it back." else "This deletes them from all cards of the camera, and nothing brings them back.",
        ),
        onClose,
    ) { wide ->
        Push(tr("Delete"), wide, Weight.Danger) { delete(files) }
        if (twins.isNotEmpty()) Push(tr("Delete with %1", tr(twins.map { it.kind }.distinct())), wide, Weight.Danger) { delete(files + twins) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumb(
    album: Album, file: CameraFile, thumbs: MutableMap<Long, ImageBitmap?>, small: Boolean, selected: Boolean, saved: Boolean, waiting: Boolean,
    onLong: () -> Unit, onClick: () -> Unit,
) {
    LaunchedEffect(file) { if (file.id !in thumbs) thumbs[file.id] = load(album, file, Detail.Small) }
    Box(
        Modifier.aspectRatio(1.5f).background(Tint.panel)
            .combinedClickable(null, null, onClickLabel = tr("Open %1", file.name), onLongClickLabel = tr("Select"), onLongClick = onLong, onClick = onClick),
    ) {
        thumbs[file.id]?.let { Image(it, file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (!file.jpeg && !small) Row(
            Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(darkTints.glass).padding(horizontal = 5.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (file.video) Glyph(Icons.play, null, size = 13.dp, color = Color.White)
            Words(file.kind, size = 11, color = Color.White, weight = FontWeight.SemiBold)
        }
        if (saved) Dot(darkTints.good, 18.dp, Modifier.align(Alignment.TopEnd).padding(1.dp)) { Glyph(Icons.check, tr("On the phone"), size = 12.dp, color = Color.Black) }
        else if (waiting) Dot(Tint.fill, 12.dp, Modifier.align(Alignment.TopEnd).padding(2.dp))
        if (selected) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.3f))) {
            Dot(Tint.fill, 24.dp, Modifier.align(Alignment.BottomEnd).padding(1.dp)) { Glyph(Icons.check, tr("Selected"), size = 16.dp, color = Color.Black) }
        }
    }
}

/** Two fingers grow or shrink something step by step. What lies below does not notice them. */
private suspend fun PointerInputScope.pinch(onStep: (Int) -> Unit) = awaitEachGesture {
    var grown = 1f
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.changes.count { it.pressed } > 1) {
            grown *= event.calculateZoom()
            event.changes.forEach { it.consume() }
            if (grown !in 0.77f..1.3f) {
                onStep(if (grown > 1) 1 else -1)
                grown = 1f
            }
        }
    } while (event.changes.any { it.pressed })
}

private suspend fun load(album: Album, file: CameraFile, detail: Detail): ImageBitmap? = withContext(Dispatchers.Default) {
    try {
        album.preview(file, detail)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        println("Sightline: no preview of ${file.name}: $e")
        null
    }
}

@Composable
private fun Copying(model: Model, queue: List<CameraFile>, modifier: Modifier) {
    val progress by model.progress.collectAsState()
    Row(modifier.padding(start = 20.dp, end = 7.dp, top = 7.dp, bottom = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Words(if (queue.size == 1) queue[0].name else tr("%1 and %2 more", queue[0].name, queue.size - 1), size = 14, weight = FontWeight.Medium, lines = 1)
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Tint.faint)) {
                Box(Modifier.fillMaxWidth(progress).height(4.dp).background(Tint.accent))
            }
        }
        if (queue.size > 1) Push(tr("Stop after this")) { model.queue.value = queue.take(1) }
    }
}

/**
 * Two fingers or two taps go closer, and back again. One finger then moves the photo. With [checked], the focus of the
 * camera is in the middle, with one point of the photo for each point of the screen.
 */
@Composable
private fun Zoomable(picture: ImageBitmap?, name: String, focus: FocusBox?, checked: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    val ratio by rememberUpdatedState(picture?.let { it.width / it.height.toFloat() } ?: 1.5f)
    val tell by rememberUpdatedState(onZoom)
    var room by remember { mutableStateOf(Size.Zero) }
    var zoom by remember { mutableStateOf(1f) }
    var at by remember { mutableStateOf(Offset.Zero) }
    var marked by remember { mutableStateOf(false) }
    fun shown() = minOf(room.width, room.height * ratio).let { Size(it, it / ratio) }

    /** Puts the middle of the photo at [place] from the middle of the screen, as far as the edges allow. */
    fun set(to: Float, place: Offset) {
        val free = Offset(((shown().width * to - room.width) / 2).coerceAtLeast(0f), ((shown().height * to - room.height) / 2).coerceAtLeast(0f))
        zoom = to
        at = Offset(place.x.coerceIn(-free.x, free.x), place.y.coerceIn(-free.y, free.y))
    }
    fun go(to: Float, finger: Offset, way: Offset) {
        val new = to.coerceIn(1f, 12f)
        val from = finger - Offset(room.width / 2, room.height / 2)
        set(new, from + (at - from) * (new / zoom) + way)
        tell(new > 1)
    }
    LaunchedEffect(checked, focus) {
        if (focus == null) return@LaunchedEffect
        if (!checked) return@LaunchedEffect if (marked) {
            marked = false
            set(1f, Offset.Zero)
            tell(false)
        } else Unit
        marked = true
        val closer = (FULL_WIDTH / shown().width.coerceAtLeast(1f)).coerceIn(3f, 12f)
        set(closer, Offset((0.5f - focus.x) * shown().width, (0.5f - focus.y) * shown().height) * closer)
        tell(true)
    }
    DisposableEffect(Unit) { onDispose { if (zoom > 1) tell(false) } }
    Box(
        Modifier.fillMaxSize().onSizeChanged { room = Size(it.width.toFloat(), it.height.toFloat()) }.semantics { contentDescription = name }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { go(if (zoom > 1) 1f else 3f, it, Offset.Zero) }) { onTap() } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    var far = 0f
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val fingers = event.changes.count { it.pressed }
                        val way = event.calculatePan()
                        far += way.getDistance()
                        if (fingers > 1 || zoom > 1 && far > viewConfiguration.touchSlop) {
                            if (fingers > 0) go(zoom * event.calculateZoom(), event.calculateCentroid(), way)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        if (picture != null) Canvas(Modifier.fillMaxSize()) {
            val size = shown() * zoom
            val corner = center + at - Offset(size.width / 2, size.height / 2)
            drawImage(picture, dstOffset = corner.round(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
            if (checked && focus != null) drawRect(
                darkTints.accent, corner + Offset((focus.x - focus.width / 2) * size.width, (focus.y - focus.height / 2) * size.height),
                Size(focus.width * size.width, focus.height * size.height), style = Stroke(1.2.dp.toPx()),
            )
        }
    }
}

/** The points of a photo of 24 megapixels from left to right. Before the whole photo is there, only its preview is known. */
private const val FULL_WIDTH = 6000f

/** One photo on the whole screen. A swipe goes to the next one, and a tap hides all but the photo. */
@Composable
fun PhotoScreen(model: Model, photos: Photos, onEdit: (CameraFile) -> Unit, onClose: () -> Unit) {
    OnBack(run = onClose)
    val album = photos.album
    val prefs by model.prefs.collectAsState()
    val all by album.files.collectAsState()
    var files by remember { mutableStateOf(photos.files) }
    val pages = rememberPagerState(photos.first) { files.size }
    var alone by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(emptyList<CameraFile>()) }
    val file = files[pages.currentPage.coerceAtMost(files.lastIndex)]
    val size by produceState<Long?>(null, file) {
        value = null
        value = runCatching { album.size(file) }.getOrNull()
    }
    val focus by produceState<FocusBox?>(null, file) {
        value = null
        if (!file.name.endsWith(EDITED)) value = runCatching { album.focusOf(file) }.getOrNull() // a crop has moved the focus
    }
    Box(Modifier.fillMaxSize().background(Tint.back)) {
        HorizontalPager(pages, Modifier.fillMaxSize(), key = { files[it].id }, pageSpacing = 16.dp, userScrollEnabled = !zoomed) { page ->
            val here = files[page]
            val current = here == file
            val picture by produceState(photos.thumbs[here.id], here, current && zoomed) {
                load(album, here, if (current && zoomed && !here.video) Detail.Full else Detail.Screen)?.let { value = it }
            }
            Zoomable(picture, here.name, focus.takeIf { current }, current && checked, onZoom = {
                zoomed = it
                if (!it) checked = false
            }) { alone = !alone }
        }
        if (!alone) {
            RoundButton(Icons.back, tr("Back"), Modifier.align(Alignment.TopStart).padding(12.dp), onClick = onClose)
            Column(Modifier.align(Alignment.TopCenter).padding(12.dp).glass(22.dp).padding(horizontal = 18.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val time = file.date.substringAfter('T', "").let { if (it.length >= 4) "${it.take(2)}:${it.substring(2, 4)}" else null }
                Words(file.name, size = 15, weight = FontWeight.SemiBold, lines = 1)
                Words(listOfNotNull(dayName(file.day), time, size?.let(::megabytes)).joinToString("  ·  "), size = 12, color = Tint.dimOnGlass, lines = 1)
            }
            val queue by model.queue.collectAsState()
            Row(Modifier.align(Alignment.BottomEnd).padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (focus != null) RoundButton(Icons.view, tr("Check the focus"), color = if (checked) Tint.accent else Tint.ink) { checked = !checked }
                if (file !in queue) RoundButton(Icons.trash, tr("Delete"), color = Tint.record) { asked = listOf(file) }
                val phone = model.phone
                if (album == phone) {
                    RoundButton(Icons.share, tr("Share")) { model.act { phone.share(listOf(file)) } }
                    if (file.video) Push(tr("Play"), weight = Weight.Main) { model.act { phone.play(file) } } else if (file.jpeg) Push(tr("Edit"), weight = Weight.Main) { onEdit(file) }
                } else {
                    val saved = model.isSaved(file, prefs)
                    Push(if (saved) tr("On the phone") else if (file in queue) tr("On its way") else tr("Get"), weight = Weight.Main, enabled = !saved && file !in queue) { model.get(listOf(file)) }
                }
            }
        }
        AskToDelete(model, album, asked, all, { asked = emptyList() }) { gone ->
            val left = files - gone.toSet()
            if (left.isEmpty()) onClose() else files = left
        }
    }
}

private fun count(files: Collection<CameraFile>) = if (files.size == 1) tr("1 file") else tr("%1 files", files.size)

private fun megabytes(bytes: Long): String {
    val tenths = bytes / 100_000
    return if (tenths >= 10_000) "${tenths / 10_000}.${tenths / 1000 % 10} GB" else "${tenths / 10}.${tenths % 10} MB"
}

/** Wednesday, December 30. Another year than this one stands behind it. */
private fun dayName(day: String): String {
    val date = runCatching { LocalDate(day.take(4).toInt(), day.substring(4, 6).toInt(), day.drop(6).toInt()) }.getOrNull() ?: return tr("No date")
    val weekday = tr(weekdays[date.dayOfWeek.ordinal])
    val month = tr(months[date.month.ordinal])
    return if (date.year == Clock.System.todayIn(TimeZone.currentSystemDefault()).year) tr("%1, %2 %3", weekday, month, date.day) else tr("%1, %2 %3, %4", weekday, month, date.day, date.year)
}

private val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
private val months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
