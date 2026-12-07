package de.davscha.mixmastercl.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.davscha.mixmastercl.audio.Decoder
import de.davscha.mixmastercl.model.EQ_NEUTRAL
import de.davscha.mixmastercl.model.EnvPoint
import de.davscha.mixmastercl.model.EnvType
import de.davscha.mixmastercl.model.LANE_COUNT
import de.davscha.mixmastercl.model.LaneMix
import de.davscha.mixmastercl.model.PlacedClip
import de.davscha.mixmastercl.model.TempoMap
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val RULER = 26.dp
private val STRIP = 132.dp
private val TEMPO = 46.dp

fun envColor(t: EnvType): Color = when (t) {
    EnvType.VOLUME -> FusionColors.Volume
    EnvType.TREBLE -> Color(0xFF5AC8FA)
    EnvType.MID -> Color(0xFF7CFC6A)
    EnvType.BASS -> Color(0xFFFF5A5A)
}

/** Umrechnung zwischen Beats/Werten und Bildschirmkoordinaten. */
private class Geo(
    val rulerH: Float,
    val tempoH: Float,
    height: Float,
    val ppb: Float,
    val scroll: Float,
    val minBpm: Double,
    val maxBpm: Double,
) {
    val lanesTop = rulerH + tempoH
    val laneH = (height - lanesTop) / LANE_COUNT
    fun x(beat: Double) = ((beat - scroll) * ppb).toFloat()
    fun beat(x: Float) = (scroll + x / ppb).toDouble()
    fun top(lane: Int) = lanesTop + lane * laneH + 3f
    val h get() = laneH - 6f
    fun y(lane: Int, v: Float) = top(lane) + (1f - v) * (h - 8f) + 4f
    fun v(lane: Int, y: Float) = (1f - (y - top(lane) - 4f) / (h - 8f)).coerceIn(0f, 1f)
    fun lane(y: Float) = floor((y - lanesTop) / laneH).toInt()
    fun inTempo(y: Float) = y > rulerH && y <= lanesTop
    fun tempoY(bpm: Double) = rulerH + 5f + ((1.0 - (bpm - minBpm) / (maxBpm - minBpm)) * (tempoH - 10f)).toFloat()
    fun bpmAtY(y: Float) = (minBpm + (1.0 - (y - rulerH - 5f) / (tempoH - 10f)) * (maxBpm - minBpm)).coerceIn(minBpm, maxBpm)
}

/** Punkte einer Hüllkurve – bei automatischer Lautstärke die erzeugten Punkte. */
private enum class ClipAction { MOVE, TRIM_START, TRIM_END }

private fun pointsOf(p: PlacedClip, t: EnvType): List<EnvPoint> =
    p.clip.envelope(t) ?: if (t == EnvType.VOLUME) p.autoVolumePoints() else emptyList()

@Composable
fun Timeline(vm: MixViewModel, modifier: Modifier) {
    val placed by vm.placed.collectAsState()
    val position by vm.position.collectAsState()
    val playing by vm.playing.collectAsState()
    val selected by vm.selected.collectAsState()
    val levels by vm.levels.collectAsState()
    val mode by vm.envMode.collectAsState()
    val project by vm.project.collectAsState()
    val tempo by vm.tempo.collectAsState()
    val haptic = LocalHapticFeedback.current
    val tempoState = rememberUpdatedState(tempo)
    // Wertebereich der Tempo-Spur: aus den Songs, auf 10er gerundet (bleibt beim Ziehen stabil)
    val bpmRange = remember(placed) {
        val bpms = placed.map { it.track.bpm }
        val lo = ((bpms.minOrNull() ?: 120.0) - 10.0).let { floor(it / 10.0) * 10.0 }.coerceAtLeast(40.0)
        val hi = ((bpms.maxOrNull() ?: 130.0) + 10.0).let { kotlin.math.ceil(it / 10.0) * 10.0 }.coerceAtMost(250.0)
        lo to max(hi, lo + 20.0)
    }
    val rangeState = rememberUpdatedState(bpmRange)

    var ppb by rememberSaveable { mutableFloatStateOf(3f) }     // Pixel pro Beat (Zoom)
    var scroll by rememberSaveable { mutableFloatStateOf(0f) }  // Beat am linken Rand
    var widthPx by remember { mutableIntStateOf(1) }
    val placedState = rememberUpdatedState(placed)
    val selectedState = rememberUpdatedState(selected)
    val modeState = rememberUpdatedState(mode)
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
            Column(Modifier.width(STRIP).fillMaxHeight()) {
                EnvModeSelector(mode, vm::setEnvMode, Modifier.fillMaxWidth().height(RULER))
                TempoLabel(
                    bpm = tempo.bpmAt(position),
                    custom = project.tempo != null,
                    onReset = vm::resetTempo,
                    modifier = Modifier.fillMaxWidth().height(TEMPO),
                )
                for (lane in 0 until LANE_COUNT) {
                    val current = placed.lastOrNull {
                        it.lane == lane && position >= it.startBeat && position < it.endBeat
                    } ?: placed.firstOrNull { it.lane == lane && it.startBeat >= position }
                    ChannelStrip(
                        lane = lane,
                        title = current?.track?.title,
                        mix = project.lane(lane),
                        onChange = { t, db -> vm.setLane(lane, t, db) },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
            // ---------- Spuren ----------
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .clipToBounds() // nichts über die Kanalzüge zeichnen
                    .onSizeChanged { widthPx = it.width }
                    // 1) Hüllkurvenpunkte greifen (hat Vorrang, deshalb Initial-Pass)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val g0 = Geo(RULER.toPx(), TEMPO.toPx(), size.height.toFloat(), ppb, scroll, rangeState.value.first, rangeState.value.second)
                            if (g0.inTempo(down.position.y)) {
                                // Tempo-Punkt greifen
                                val r = 26.dp.toPx()
                                var th = -1
                                var tb = r * r
                                tempoState.value.points.forEachIndexed { i, pt ->
                                    val dx = g0.x(pt.beat) - down.position.x
                                    val dy = g0.tempoY(pt.bpm) - down.position.y
                                    if (dx * dx + dy * dy < tb) { tb = dx * dx + dy * dy; th = i }
                                }
                                if (th < 0) return@awaitEachGesture
                                down.consume()
                                var tMoved = false
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        if (!tMoved && ch.uptimeMillis - down.uptimeMillis > 450) vm.removeTempoPoint(th)
                                        ch.consume(); break
                                    }
                                    if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) tMoved = true
                                    if (tMoved) {
                                        val g = Geo(RULER.toPx(), TEMPO.toPx(), size.height.toFloat(), ppb, scroll, rangeState.value.first, rangeState.value.second)
                                        vm.moveTempoPoint(th, g.beat(ch.position.x), Math.round(g.bpmAtY(ch.position.y) * 10.0) / 10.0)
                                    }
                                    ch.consume()
                                }
                                return@awaitEachGesture
                            }
                            val geo = Geo(RULER.toPx(), TEMPO.toPx(), size.height.toFloat(), ppb, scroll, rangeState.value.first, rangeState.value.second)
                            val sel = selectedState.value
                            val selP = placedState.value.firstOrNull { it.clip.id == sel }
                            val type = modeState.value

                            // a) Hüllkurve des gewählten Songs: Punkt oder Linie greifen
                            if (selP != null && sel != null) {
                                val pts = pointsOf(selP, type)
                                val radius = 26.dp.toPx()
                                var hit = -1
                                var best = radius * radius
                                pts.forEachIndexed { i, pt ->
                                    val dx = geo.x(selP.startBeat + pt.beat) - down.position.x
                                    val dy = geo.y(selP.lane, pt.value) - down.position.y
                                    val d = dx * dx + dy * dy
                                    if (d < best) { best = d; hit = i }
                                }
                                if (hit < 0) {
                                    val rel = geo.beat(down.position.x) - selP.startBeat
                                    if (rel >= 0 && rel <= selP.clip.lengthBeats) {
                                        val lineY = geo.y(selP.lane, selP.envValueAt(type, rel))
                                        if (kotlin.math.abs(lineY - down.position.y) <= 22.dp.toPx()) {
                                            hit = vm.addPoint(sel, type, rel, selP.envValueAt(type, rel))
                                        }
                                    }
                                }
                                if (hit >= 0) {
                                    down.consume()
                                    var moved = false
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            // langes Halten ohne Bewegung = Punkt löschen
                                            if (!moved && ch.uptimeMillis - down.uptimeMillis > 450) vm.removePoint(sel, type, hit)
                                            ch.consume()
                                            break
                                        }
                                        if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                                        if (moved) {
                                            val g = Geo(RULER.toPx(), TEMPO.toPx(), size.height.toFloat(), ppb, scroll, rangeState.value.first, rangeState.value.second)
                                            vm.movePoint(sel, type, hit, g.beat(ch.position.x) - selP.startBeat, g.v(selP.lane, ch.position.y))
                                        }
                                        ch.consume()
                                    }
                                    return@awaitEachGesture
                                }
                            }

                            // b) Song verschieben (halten + ziehen) oder an den Kanten kürzen (T04)
                            val downBeat = geo.beat(down.position.x)
                            val lane = geo.lane(down.position.y)
                            val target = placedState.value.firstOrNull {
                                it.lane == lane && downBeat >= it.startBeat && downBeat < it.endBeat
                            } ?: return@awaitEachGesture
                            val edge = 20.dp.toPx()
                            val isSel = target.clip.id == sel
                            val action = when {
                                isSel && kotlin.math.abs(down.position.x - geo.x(target.startBeat)) < edge -> ClipAction.TRIM_START
                                isSel && kotlin.math.abs(down.position.x - geo.x(target.endBeat)) < edge -> ClipAction.TRIM_END
                                else -> ClipAction.MOVE
                            }
                            if (action == ClipAction.MOVE) {
                                // erst nach kurzem Halten – sonst bleibt Wischen = Scrollen
                                val aborted = withTimeoutOrNull(380L) {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                        if (!ch.pressed || ev.changes.size > 1) return@withTimeoutOrNull true
                                        if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
                                    }
                                }
                                if (aborted != null) return@awaitEachGesture
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.select(target.clip.id)
                                if (target.index == 0) {
                                    vm.info("Der erste Song bestimmt den Anfang – verschiebe den zweiten, um die Überblendung zu ändern.")
                                }
                            }
                            down.consume()
                            val c0 = target.clip
                            val fade0 = target.fadeInBeats
                            val ppb0 = geo.ppb
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) { ch.consume(); break }
                                val d = kotlin.math.round((ch.position.x - down.position.x) / ppb0).toDouble()
                                when (action) {
                                    ClipAction.MOVE -> if (target.index > 0) vm.setOverlap(c0.id, fade0 - d)
                                    ClipAction.TRIM_START -> vm.trimStart(c0.id, c0.inBeat, c0.lengthBeats, if (target.index > 0) fade0 else null, d)
                                    ClipAction.TRIM_END -> vm.setLength(c0.id, c0.lengthBeats + d)
                                }
                                ch.consume()
                            }
                        }
                    }
                    // 2) Wischen = scrollen, zwei Finger = zoomen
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
                    // 3) Tippen
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { off ->
                                val geo = Geo(RULER.toPx(), TEMPO.toPx(), size.height.toFloat(), ppb, scroll, rangeState.value.first, rangeState.value.second)
                                val beat = geo.beat(off.x)
                                if (off.y <= geo.rulerH) {
                                    vm.seekBeat(beat.coerceAtLeast(0.0))
                                } else if (geo.inTempo(off.y)) {
                                    // Tipp in die Tempo-Spur = neuer Tempo-Punkt
                                    vm.addTempoPoint(beat.coerceAtLeast(0.0), Math.round(geo.bpmAtY(off.y) * 10.0) / 10.0)
                                } else {
                                    val lane = geo.lane(off.y)
                                    val hit = placedState.value.firstOrNull {
                                        it.lane == lane && beat >= it.startBeat && beat < it.endBeat
                                    }
                                    if (hit != null && hit.clip.id == selectedState.value) {
                                        // Tipp auf den gewählten Song = neuer Hüllkurvenpunkt
                                        vm.addPoint(hit.clip.id, modeState.value, beat - hit.startBeat, geo.v(lane, off.y))
                                    } else {
                                        vm.select(hit?.clip?.id)
                                        vm.seekBeat(beat.coerceAtLeast(0.0))
                                    }
                                }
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
                    val geo = Geo(RULER.toPx(), TEMPO.toPx(), size.height, ppb, scroll, bpmRange.first, bpmRange.second)
                    drawTimeline(geo, placed, position, selected, mode, tempo, project.tempo != null, measurer) { id ->
                        peaks.getOrPut(id) { vm.store.peaks(id) }
                    }
                }
                val sel = placed.firstOrNull { it.clip.id == selected }
                if (sel != null) {
                    ClipToolbar(
                        mode = mode,
                        onReset = { vm.resetEnvelope(sel.clip.id, mode) },
                        onResetAll = { vm.resetEnvelope(sel.clip.id, null) },
                        onClose = { vm.select(null) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = RULER + TEMPO + 2.dp, end = 4.dp),
                    )
                }
            }
            // ---------- Pegelanzeige rechts ----------
            LevelMeter(levels.first, levels.second, Modifier.width(30.dp).fillMaxHeight().padding(top = RULER + TEMPO, bottom = 4.dp))
        }
        // ---------- Scrollbalken unten ----------
        ScrollBar(
            scroll = scroll,
            visible = widthPx / ppb,
            total = max(totalBeats, widthPx / ppb),
            onScroll = { scroll = it.coerceIn(-8f, max(0f, totalBeats - 8f)) },
            modifier = Modifier.fillMaxWidth().height(18.dp).padding(start = STRIP, end = 30.dp),
        )
    }
}

/** Umschalter wie Fusions Hüllkurven-Ansicht: Lautstärke, Höhen, Mitten, Bass. */
@Composable
private fun EnvModeSelector(mode: EnvType, onSelect: (EnvType) -> Unit, modifier: Modifier) {
    Row(modifier.background(FusionColors.Header).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (t in EnvType.entries) {
            val active = t == mode
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(if (active) envColor(t).copy(alpha = 0.85f) else Color(0xFF2A2E37), RoundedCornerShape(3.dp))
                    .clickable { onSelect(t) },
                contentAlignment = Alignment.Center,
            ) {
                Text(t.label, fontSize = 10.sp, color = if (active) Color.Black else FusionColors.TextDim)
            }
        }
    }
}

@Composable
private fun ClipToolbar(mode: EnvType, onReset: () -> Unit, onResetAll: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    Row(
        modifier.background(Color(0xCC14161B), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = when (mode) {
            EnvType.VOLUME -> "Lautstärke auto"
            EnvType.TREBLE -> "Höhen neutral"
            EnvType.MID -> "Mitten neutral"
            EnvType.BASS -> "Bass neutral"
        }
        ToolbarText(label, envColor(mode), onReset)
        ToolbarText("Alles zurücksetzen", FusionColors.Text, onResetAll)
        ToolbarText("✕", FusionColors.TextDim, onClose)
    }
}

@Composable
private fun ToolbarText(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text, color = color, fontSize = 12.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun ChannelStrip(
    lane: Int,
    title: String?,
    mix: LaneMix,
    onChange: (EnvType, Float) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.padding(2.dp)
            .background(Brush.verticalGradient(listOf(Color(0xFF3A3F4A), Color(0xFF2A2E37))), RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${lane + 1}", color = if (lane < 2) FusionColors.Accent else FusionColors.TextDim, fontSize = 12.sp)
            Spacer(Modifier.width(4.dp))
            Text(
                title ?: if (lane < 2) "" else "Overlay",
                color = FusionColors.TextDim, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (t in EnvType.entries) {
                val lo = if (t == EnvType.VOLUME) -24f else -30f
                Knob(t.label, mix.get(t), lo, 6f, envColor(t)) { onChange(t, it) }
            }
        }
    }
}

/** Drehregler: hoch/runter wischen ändert den Wert, Doppeltipp setzt auf 0 dB. */
@Composable
private fun Knob(label: String, value: Float, min: Float, max: Float, color: Color, onChange: (Float) -> Unit) {
    val valueState = rememberUpdatedState(value)
    val changeState = rememberUpdatedState(onChange)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(28.dp)
                .pointerInput(Unit) {
                    // ruhiger: ganzer Regelweg ≈ 300 dp Fingerweg
                    detectVerticalDragGestures { ch, dy ->
                        ch.consume()
                        val full = 300.dp.toPx()
                        val v = (valueState.value - dy / full * (max - min)).coerceIn(min, max)
                        // nahe 0 dB einrasten
                        changeState.value(if (kotlin.math.abs(v) < 0.4f) 0f else v)
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { changeState.value(0f) }) },
        ) {
            val r = size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(Color(0xFFB9C0CC), Color(0xFF4A505C)), center = Offset(size.width / 2, size.height / 2), radius = r), r)
            drawCircle(Color(0xFF1C1F26), r, style = Stroke(1.5f))
            // Zeiger von -135° bis +135°
            val frac = (value - min) / (max - min)
            val ang = Math.toRadians(-225.0 + 270.0 * frac)
            val c = Offset(size.width / 2, size.height / 2)
            drawLine(color, c, Offset(c.x + cos(ang).toFloat() * r * 0.8f, c.y + sin(ang).toFloat() * r * 0.8f), strokeWidth = 3f)
        }
        Text(
            if (value <= -29.9f && label != "VOL") "KILL" else "%.1f".format(value),
            fontSize = 8.sp, color = FusionColors.TextDim, textAlign = TextAlign.Center,
        )
    }
}

private fun DrawScope.drawTimeline(
    geo: Geo,
    placed: List<PlacedClip>,
    position: Double,
    selected: String?,
    mode: EnvType,
    tempo: TempoMap,
    customTempo: Boolean,
    measurer: TextMeasurer,
    peaksOf: (String) -> ByteArray?,
) {
    val ppb = geo.ppb
    val scroll = geo.scroll
    val rulerH = geo.rulerH

    // Hintergrund der Spuren
    for (l in 0 until LANE_COUNT) {
        drawRect(
            if (l % 2 == 0) Color(0xFF22262E) else Color(0xFF1E2128),
            topLeft = Offset(0f, geo.lanesTop + l * geo.laneH), size = Size(size.width, geo.laneH),
        )
    }
    drawTempoTrack(geo, tempo, customTempo, measurer)

    // Raster + Lineal (Beat-Zahlen wie in Fusion: 64, 128, 192 …)
    val steps = intArrayOf(4, 8, 16, 32, 64, 128, 256, 512, 1024)
    val step = steps.firstOrNull { it * ppb >= 56f } ?: 2048
    val firstBeat = (floor(scroll / step) * step).toInt()
    val lastBeat = scroll + size.width / ppb
    drawRect(FusionColors.Header, size = Size(size.width, rulerH))
    var b = firstBeat
    val labelStyle = TextStyle(color = FusionColors.TextDim, fontSize = 10.sp)
    while (b <= lastBeat) {
        val xx = geo.x(b.toDouble())
        drawLine(FusionColors.Grid, Offset(xx, rulerH * 0.55f), Offset(xx, size.height), strokeWidth = 1f)
        // nur zeichnen, wenn rechts genug Platz ist (sonst wirft drawText eine Exception)
        if (xx > -40f && xx + 3f < size.width - 30f) {
            drawText(measurer, "$b", Offset(xx + 3f, 2f), labelStyle, maxLines = 1, size = Size(60f, rulerH))
        }
        b += step
    }

    val envCol = envColor(mode)
    for (p in placed) {
        val x0 = geo.x(p.startBeat)
        val x1 = geo.x(p.endBeat)
        if (x1 < 0 || x0 > size.width) continue
        val lane = p.lane
        val top = geo.top(lane)
        val h = geo.h
        val base = if (lane == 0) FusionColors.LaneA else FusionColors.LaneB
        val wave = if (lane == 0) FusionColors.WaveA else FusionColors.WaveB
        val isSel = p.clip.id == selected

        drawRoundRect(base.copy(alpha = 0.55f), Offset(x0, top), Size(x1 - x0, h), CornerRadius(4f))
        if (p.fadeInBeats > 0) drawRect(FusionColors.Transition, Offset(x0, top), Size((p.fadeInBeats * ppb).toFloat(), h))
        if (p.fadeOutBeats > 0) {
            val fx = geo.x(p.endBeat - p.fadeOutBeats)
            drawRect(FusionColors.Transition, Offset(fx, top), Size(x1 - fx, h))
        }

        val cx0 = max(0f, x0)
        val cx1 = min(size.width, x1)
        clipRect(cx0, top, cx1, top + h) {
            // Wellenform
            val pk = peaksOf(p.track.id)
            if (pk != null && pk.isNotEmpty()) {
                val mid = top + h / 2
                val t = p.track
                var xi = cx0.toInt()
                while (xi < cx1.toInt()) {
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
            // Abschnittsgrenzen aus der Analyse (gute Schnittstellen)
            for (sec in p.track.sections) {
                if (sec <= p.clip.inBeat || sec >= p.clip.inBeat + p.clip.lengthBeats) continue
                val sx = geo.x(p.startBeat + sec - p.clip.inBeat)
                drawLine(Color.White.copy(alpha = 0.45f), Offset(sx, top), Offset(sx, top + h), strokeWidth = 1.5f)
                drawLine(Color.White.copy(alpha = 0.9f), Offset(sx, top), Offset(sx, top + 8f), strokeWidth = 3f)
            }
            // 0-dB-Linie bei EQ-Ansicht
            if (mode != EnvType.VOLUME) {
                val y0 = geo.y(lane, EQ_NEUTRAL)
                drawLine(envCol.copy(alpha = 0.25f), Offset(cx0, y0), Offset(cx1, y0), strokeWidth = 1f)
            }
            // Hüllkurve
            val path = Path()
            var first = true
            var xi = cx0.toInt()
            while (xi <= cx1.toInt()) {
                val rel = (scroll + xi / ppb - p.startBeat).coerceIn(0.0, p.clip.lengthBeats)
                val y = geo.y(lane, p.envValueAt(mode, rel))
                if (first) { path.moveTo(xi.toFloat(), y); first = false } else path.lineTo(xi.toFloat(), y)
                xi += 3
            }
            drawPath(path, envCol, style = Stroke(width = if (isSel) 2.5f else 1.5f))
            // Titel
            val w = cx1 - cx0 - 8f
            if (w > 24f) {
                drawText(
                    measurer, p.track.title,
                    topLeft = Offset(cx0 + 4f, top + 2f),
                    style = TextStyle(color = Color.White, fontSize = 11.sp),
                    overflow = TextOverflow.Ellipsis, maxLines = 1,
                    size = Size(w, 16.sp.toPx()),
                )
            }
        }
        // Punkte des gewählten Songs (hohl = automatische Überblendung)
        if (isSel) {
            val manual = p.clip.envelope(mode) != null
            for (pt in pointsOf(p, mode)) {
                val c = Offset(geo.x(p.startBeat + pt.beat), geo.y(lane, pt.value))
                if (manual) drawCircle(envCol, 7f, c) else drawCircle(envCol, 7f, c, style = Stroke(2f))
                drawCircle(Color.Black, 7f, c, style = Stroke(1f))
            }
        }
        drawRoundRect(
            if (isSel) Color.White else base, Offset(x0, top), Size(x1 - x0, h), CornerRadius(4f),
            style = Stroke(width = if (isSel) 3f else 1.5f),
        )
        if (isSel) {
            // Griffe zum Kürzen an beiden Kanten
            val hh = h * 0.4f
            drawRoundRect(Color.White, Offset(x0, top + (h - hh) / 2), Size(8f, hh), CornerRadius(3f))
            drawRoundRect(Color.White, Offset(x1 - 8f, top + (h - hh) / 2), Size(8f, hh), CornerRadius(3f))
        }
    }

    // Abspielkopf
    val px = geo.x(position)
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

/** Feld links neben der Tempo-Spur: aktuelles Tempo, bei eigener Kurve mit Zurücksetzen. */
@Composable
private fun TempoLabel(bpm: Double, custom: Boolean, onReset: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(2.dp).background(Color(0xFF2A2E37), RoundedCornerShape(3.dp))
            .clickable(enabled = custom, onClick = onReset)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("TEMPO", fontSize = 9.sp, color = TempoColor)
        Text(formatBpm(bpm) + " BPM", fontSize = 12.sp, color = FusionColors.Text)
        if (custom) Text("↺ Kurve zurücksetzen", fontSize = 8.sp, color = FusionColors.TextDim, maxLines = 1)
    }
}

private val TempoColor = Color(0xFFE08CFF)

private fun DrawScope.drawTempoTrack(geo: Geo, tempo: TempoMap, custom: Boolean, measurer: TextMeasurer) {
    val top = geo.rulerH
    drawRect(Color(0xFF191B21), Offset(0f, top), Size(size.width, geo.tempoH))
    // Hilfslinien alle 10 BPM
    val style = TextStyle(color = FusionColors.TextDim.copy(alpha = 0.7f), fontSize = 8.sp)
    var g = kotlin.math.ceil(geo.minBpm / 10.0) * 10.0
    while (g <= geo.maxBpm) {
        val y = geo.tempoY(g)
        drawLine(FusionColors.Grid.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        if (y > top + 2f && y < top + geo.tempoH - 10f) {
            drawText(measurer, g.toInt().toString(), Offset(2f, y - 10f), style, maxLines = 1, size = Size(30f, 14f * density))
        }
        g += 10.0
    }
    // Kurve
    val path = Path()
    var xi = 0
    var first = true
    while (xi <= size.width.toInt()) {
        val y = geo.tempoY(tempo.bpmAt(geo.beat(xi.toFloat()).coerceAtLeast(0.0)))
        if (first) { path.moveTo(xi.toFloat(), y); first = false } else path.lineTo(xi.toFloat(), y)
        xi += 3
    }
    drawPath(path, TempoColor, style = Stroke(width = 2f))
    // Punkte (hohl = automatisch aus den Songs)
    for (pt in tempo.points) {
        val c = Offset(geo.x(pt.beat), geo.tempoY(pt.bpm))
        if (c.x < -10f || c.x > size.width + 10f) continue
        if (custom) drawCircle(TempoColor, 6f, c) else drawCircle(TempoColor, 6f, c, style = Stroke(2f))
    }
    drawLine(FusionColors.Grid, Offset(0f, top + geo.tempoH), Offset(size.width, top + geo.tempoH), strokeWidth = 1f)
}
