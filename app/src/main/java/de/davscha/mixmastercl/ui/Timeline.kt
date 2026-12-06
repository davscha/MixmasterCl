package de.davscha.mixmastercl.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.davscha.mixmastercl.audio.Decoder
import de.davscha.mixmastercl.audio.MixEngine
import de.davscha.mixmastercl.model.PlacedClip
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Anzahl der Spuren wie in Fusion (Spur 1+2 für Songs, 3+4 später für Overlays). */
private const val LANES = 4

private fun laneOf(p: PlacedClip) = p.index % 2

@Composable
fun Timeline(vm: MixViewModel, modifier: Modifier) {
    val placed by vm.placed.collectAsState()
    val position by vm.position.collectAsState()
    val playing by vm.playing.collectAsState()
    val selected by vm.selected.collectAsState()
    val levels by vm.levels.collectAsState()

    var ppb by rememberSaveable { mutableFloatStateOf(3f) }     // Pixel pro Beat (Zoom)
    var scroll by rememberSaveable { mutableFloatStateOf(0f) }  // Beat am linken Rand
    var widthPx by remember { mutableIntStateOf(1) }
    val placedState = rememberUpdatedState(placed)
    val totalBeats = placed.maxOfOrNull { it.endBeat }?.toFloat() ?: 0f
    val peaks = remember { HashMap<String, ByteArray?>() }
    val measurer = rememberTextMeasurer()

    // Abspielkopf im Blick behalten
    LaunchedEffect(position, playing) {
        if (!playing) return@LaunchedEffect
        val visible = widthPx / ppb
        val pos = position.toFloat()
        if (pos > scroll + visible * 0.92f || pos < scroll) scroll = max(0f, pos - visible * 0.1f)
    }

    Column(modifier.background(FusionColors.Background)) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            // ---------- Kanalzüge links ----------
            Column(Modifier.width(92.dp).fillMaxHeight().padding(top = 26.dp)) {
                for (lane in 0 until LANES) {
                    val current = placed.lastOrNull {
                        laneOf(it) == lane && position >= it.startBeat && position < it.endBeat
                    } ?: placed.firstOrNull { laneOf(it) == lane && it.startBeat >= position }
                    ChannelStrip(lane, current?.track?.title, Modifier.fillMaxWidth().weight(1f))
                }
            }
            // ---------- Spuren ----------
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .onSizeChanged { widthPx = it.width }
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val beatAtFinger = scroll + centroid.x / ppb
                            ppb = (ppb * zoom).coerceIn(0.15f, 120f)
                            scroll = beatAtFinger - centroid.x / ppb
                            scroll -= pan.x / ppb
                            val maxScroll = max(0f, (placedState.value.maxOfOrNull { it.endBeat }?.toFloat() ?: 0f) - 8f)
                            scroll = scroll.coerceIn(-8f, maxScroll)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { off ->
                                val beat = (scroll + off.x / ppb).toDouble()
                                val rulerH = 26.dp.toPx()
                                if (off.y > rulerH) {
                                    val laneH = (size.height - rulerH) / LANES
                                    val lane = ((off.y - rulerH) / laneH).toInt()
                                    val hit = placedState.value.firstOrNull {
                                        laneOf(it) == lane && beat >= it.startBeat && beat < it.endBeat
                                    }
                                    vm.select(hit?.clip?.id)
                                }
                                vm.seekBeat(beat.coerceAtLeast(0.0))
                            },
                            onDoubleTap = {
                                val total = placedState.value.maxOfOrNull { it.endBeat }?.toFloat() ?: 0f
                                if (total > 0f) {
                                    ppb = (widthPx / (total * 1.03f)).coerceIn(0.15f, 120f)
                                    scroll = 0f
                                }
                            },
                        )
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawTimeline(placed, position, selected, ppb, scroll, measurer) { id ->
                        peaks.getOrPut(id) { vm.store.peaks(id) }
                    }
                }
            }
            // ---------- Pegelanzeige rechts ----------
            LevelMeter(levels.first, levels.second, Modifier.width(30.dp).fillMaxHeight().padding(top = 26.dp, bottom = 4.dp))
        }
        // ---------- Scrollbalken unten ----------
        ScrollBar(
            scroll = scroll,
            visible = widthPx / ppb,
            total = max(totalBeats, widthPx / ppb),
            onScroll = { scroll = it.coerceIn(-8f, max(0f, totalBeats - 8f)) },
            modifier = Modifier.fillMaxWidth().height(18.dp).padding(start = 92.dp, end = 30.dp),
        )
    }
}

@Composable
private fun ChannelStrip(lane: Int, title: String?, modifier: Modifier) {
    Box(
        modifier.padding(2.dp)
            .background(
                Brush.verticalGradient(listOf(Color(0xFF3A3F4A), Color(0xFF2A2E37))),
                androidx.compose.foundation.shape.RoundedCornerShape(3.dp),
            )
            .padding(6.dp),
    ) {
        Column {
            Text("${lane + 1}", color = if (lane < 2) FusionColors.Accent else FusionColors.TextDim, fontSize = 13.sp)
            Text(
                title ?: if (lane < 2) "" else "Overlay",
                color = FusionColors.TextDim, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun DrawScope.drawTimeline(
    placed: List<PlacedClip>,
    position: Double,
    selected: String?,
    ppb: Float,
    scroll: Float,
    measurer: TextMeasurer,
    peaksOf: (String) -> ByteArray?,
) {
    val rulerH = 26.dp.toPx()
    val laneH = (size.height - rulerH) / LANES
    fun x(beat: Double) = ((beat - scroll) * ppb).toFloat()

    // Hintergrund der Spuren
    for (l in 0 until LANES) {
        drawRect(
            if (l % 2 == 0) Color(0xFF22262E) else Color(0xFF1E2128),
            topLeft = Offset(0f, rulerH + l * laneH), size = Size(size.width, laneH),
        )
    }

    // Raster + Lineal (Beat-Zahlen wie in Fusion: 64, 128, 192 …)
    val steps = intArrayOf(4, 8, 16, 32, 64, 128, 256, 512, 1024)
    val step = steps.firstOrNull { it * ppb >= 56f } ?: 2048
    val firstBeat = (floor(scroll / step) * step).toInt()
    val lastBeat = scroll + size.width / ppb
    drawRect(FusionColors.Header, size = Size(size.width, rulerH))
    var b = firstBeat
    val labelStyle = TextStyle(color = FusionColors.TextDim, fontSize = 10.sp)
    while (b <= lastBeat) {
        val xx = x(b.toDouble())
        drawLine(FusionColors.Grid, Offset(xx, rulerH * 0.55f), Offset(xx, size.height), strokeWidth = 1f)
        if (xx > -40f) drawText(measurer, "$b", Offset(xx + 3f, 2f), labelStyle)
        b += step
    }

    // Songs
    for (p in placed) {
        val x0 = x(p.startBeat)
        val x1 = x(p.endBeat)
        if (x1 < 0 || x0 > size.width) continue
        val lane = laneOf(p)
        val top = rulerH + lane * laneH + 3f
        val h = laneH - 6f
        val base = if (lane == 0) FusionColors.LaneA else FusionColors.LaneB
        val wave = if (lane == 0) FusionColors.WaveA else FusionColors.WaveB
        val isSel = p.clip.id == selected

        drawRoundRect(base.copy(alpha = 0.55f), Offset(x0, top), Size(x1 - x0, h), CornerRadius(4f))
        // Überblendbereiche markieren
        if (p.fadeInBeats > 0) drawRect(FusionColors.Transition, Offset(x0, top), Size((p.fadeInBeats * ppb).toFloat(), h))
        if (p.fadeOutBeats > 0) {
            val fx = x(p.endBeat - p.fadeOutBeats)
            drawRect(FusionColors.Transition, Offset(fx, top), Size(x1 - fx, h))
        }

        clipRect(max(0f, x0), top, min(size.width, x1), top + h) {
            // Wellenform
            val pk = peaksOf(p.track.id)
            if (pk != null && pk.isNotEmpty()) {
                val mid = top + h / 2
                val t = p.track
                val startX = max(0f, x0).toInt()
                val endX = min(size.width, x1).toInt()
                var xi = startX
                while (xi < endX) {
                    val rel0 = scroll + xi / ppb - p.startBeat
                    val rel1 = scroll + (xi + 1) / ppb - p.startBeat
                    val s0 = t.firstBeatFrame + (p.clip.inBeat + rel0) * t.framesPerBeat
                    val s1 = t.firstBeatFrame + (p.clip.inBeat + rel1) * t.framesPerBeat
                    val i0 = (s0 / Decoder.PEAK_HOP).toInt().coerceIn(0, pk.size - 1)
                    val i1 = (s1 / Decoder.PEAK_HOP).toInt().coerceIn(i0, pk.size - 1)
                    var m = 0
                    for (i in i0..i1) m = max(m, pk[i].toInt() and 0xFF)
                    val a = m / 255f * h * 0.46f
                    drawLine(wave, Offset(xi.toFloat(), mid - a), Offset(xi.toFloat(), mid + a), strokeWidth = 1f)
                    xi++
                }
            }
            // Lautstärke-Linie (automatische Überblendung)
            val path = Path()
            val stepPx = 3
            var first = true
            var xi = max(0f, x0).toInt()
            val endX = min(size.width, x1).toInt()
            while (xi <= endX) {
                val rel = scroll + xi / ppb - p.startBeat
                val v = MixEngine.autoVolume(p, rel.coerceIn(0.0, p.clip.lengthBeats))
                val y = top + (1f - v) * (h - 4f) + 2f
                if (first) { path.moveTo(xi.toFloat(), y); first = false } else path.lineTo(xi.toFloat(), y)
                xi += stepPx
            }
            drawPath(path, FusionColors.Volume, style = Stroke(width = 2f))
            // Titel
            val w = x1 - max(0f, x0) - 8f
            if (w > 24f) {
                drawText(
                    measurer, p.track.title,
                    topLeft = Offset(max(0f, x0) + 4f, top + 2f),
                    style = TextStyle(color = Color.White, fontSize = 11.sp),
                    overflow = TextOverflow.Ellipsis, maxLines = 1,
                    size = Size(w, 16.sp.toPx()),
                )
            }
        }
        drawRoundRect(
            if (isSel) Color.White else base, Offset(x0, top), Size(x1 - x0, h), CornerRadius(4f),
            style = Stroke(width = if (isSel) 3f else 1.5f),
        )
    }

    // Abspielkopf
    val px = x(position)
    if (px in 0f..size.width) {
        drawLine(FusionColors.Playhead, Offset(px, 0f), Offset(px, size.height), strokeWidth = 2.5f)
        val tri = Path().apply { moveTo(px - 7f, 0f); lineTo(px + 7f, 0f); lineTo(px, 10f); close() }
        drawPath(tri, FusionColors.Playhead)
    }
}

@Composable
private fun LevelMeter(l: Float, r: Float, modifier: Modifier) {
    Canvas(modifier.padding(horizontal = 3.dp)) {
        val w = (size.width - 4f) / 2
        val grad = Brush.verticalGradient(
            0f to Color(0xFFFF3B30), 0.15f to Color(0xFFFFD60A), 0.4f to Color(0xFF34C759), 1f to Color(0xFF1F7A35),
        )
        fun bar(xx: Float, v: Float) {
            drawRect(Color(0xFF111317), Offset(xx, 0f), Size(w, size.height))
            // dB-Skala: -36 dB … 0 dB
            val db = if (v <= 0.0001f) -60f else 20f * kotlin.math.log10(v)
            val frac = ((db + 36f) / 36f).coerceIn(0f, 1f)
            val hh = size.height * frac
            drawRect(grad, Offset(xx, size.height - hh), Size(w, hh))
        }
        bar(0f, l)
        bar(w + 4f, r)
    }
}

@Composable
private fun ScrollBar(scroll: Float, visible: Float, total: Float, onScroll: (Float) -> Unit, modifier: Modifier) {
    val scrollState = rememberUpdatedState(scroll)
    val totalState = rememberUpdatedState(total)
    val onScrollState = rememberUpdatedState(onScroll)
    Canvas(
        modifier.padding(vertical = 4.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    onScrollState.value(scrollState.value + dx / size.width * totalState.value)
                }
            },
    ) {
        drawRoundRect(Color(0xFF2A2E37), cornerRadius = CornerRadius(6f))
        if (total > 0f) {
            val start = (scroll / total).coerceIn(0f, 1f) * size.width
            val len = (visible / total).coerceIn(0.03f, 1f) * size.width
            drawRoundRect(
                Color(0xFF5A6273), Offset(start, 0f), Size(min(len, size.width - start), size.height),
                CornerRadius(6f),
            )
        }
    }
}
