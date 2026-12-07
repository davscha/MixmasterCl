package de.davscha.mixmastercl.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.davscha.mixmastercl.model.AutoMix
import de.davscha.mixmastercl.model.LibraryTrack
import de.davscha.mixmastercl.model.SAMPLE_RATE
import de.davscha.mixmastercl.model.TempoMode

@Composable
fun MainScreen(vm: MixViewModel) {
    val project by vm.project.collectAsState()
    val placed by vm.placed.collectAsState()
    val library by vm.library.collectAsState()
    val bpm by vm.bpm.collectAsState()
    val playing by vm.playing.collectAsState()
    val position by vm.position.collectAsState()
    val importState by vm.importState.collectAsState()
    val exportProgress by vm.exportProgress.collectAsState()
    val message by vm.message.collectAsState()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.clearMessage() }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        vm.import(it)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.export(uri)
    }

    var bpmTrack by remember { mutableStateOf<LibraryTrack?>(null) }
    var showMasterBpm by remember { mutableStateOf(false) }
    var showSaveAs by remember { mutableStateOf(false) }
    var showOpen by remember { mutableStateOf(false) }
    var showAutoMix by remember { mutableStateOf(false) }
    var topFraction by rememberSaveable { mutableFloatStateOf(0.42f) }

    val tempo by vm.tempo.collectAsState()
    val totalBeats = placed.maxOfOrNull { it.endBeat } ?: 0.0

    Box(Modifier.fillMaxSize().background(FusionColors.Background)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            MenuBar(
                projectName = project.name,
                onImport = { importLauncher.launch(arrayOf("audio/*")) },
                onNew = vm::newProject,
                onOpen = { showOpen = true },
                onSaveAs = { showSaveAs = true },
                onExport = { exportLauncher.launch("${project.name}.wav") },
                onAutoMix = { showAutoMix = true },
            )
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val totalHeight = maxHeight
                val isWide = maxWidth >= 640.dp
                Column(Modifier.fillMaxSize()) {
                    // ---------- oberer Bereich: Bibliothek | Playlist ----------
                    Box(Modifier.fillMaxWidth().height(totalHeight * topFraction)) {
                        TopPanels(
                            wide = isWide,
                            library = library.tracks,
                            vm = vm,
                            playing = playing,
                            onImport = { importLauncher.launch(arrayOf("audio/*")) },
                            onEditBpm = { bpmTrack = it },
                        )
                    }
                    Splitter(totalHeight) { dy ->
                        topFraction = (topFraction + dy).coerceIn(0.15f, 0.75f)
                    }
                    StatusBar(
                        currentSec = tempo.timeAt(position),
                        totalSec = tempo.timeAt(totalBeats),
                        currentBeat = position,
                        bpm = tempo.bpmAt(position),
                        tag = when {
                            project.tempo != null -> "✎"
                            project.tempoMode == TempoMode.FOLLOW -> "F"
                            project.autoBpm -> "A"
                            else -> ""
                        },
                        onBpmClick = { showMasterBpm = true },
                    )
                    Timeline(vm = vm, modifier = Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }

    importState?.let { st ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Analysiere Song ${st.index} von ${st.count}") },
            text = {
                Column {
                    Text(st.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("Dekodieren, BPM und Beat-Raster erkennen …", color = FusionColors.TextDim, fontSize = 13.sp)
                }
            },
        )
    }
    exportProgress?.let { pr ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Mix wird exportiert") },
            text = { LinearProgressIndicator(progress = { pr }, modifier = Modifier.fillMaxWidth()) },
        )
    }
    bpmTrack?.let { t ->
        TrackBpmDialog(t, onDismiss = { bpmTrack = null }) { newBpm, newFirst ->
            vm.updateTrack(t.id, newBpm, newFirst); bpmTrack = null
        }
    }
    if (showMasterBpm) {
        TempoDialog(
            mode = project.tempoMode,
            autoMedian = project.autoBpm,
            bpm = bpm,
            hasCurve = project.tempo != null,
            onDismiss = { showMasterBpm = false },
        ) { mode, auto, value, reset ->
            vm.setTempo(mode, auto, value, reset); showMasterBpm = false
        }
    }
    if (showSaveAs) {
        SaveAsDialog(project.name, onDismiss = { showSaveAs = false }) { vm.saveProjectAs(it); showSaveAs = false }
    }
    if (showAutoMix) {
        AutoMixDialog(
            librarySize = library.tracks.size,
            playlistSize = placed.size,
            onDismiss = { showAutoMix = false },
        ) { opt, fromPlaylist ->
            showAutoMix = false
            vm.autoMix(opt, fromPlaylist)
        }
    }
    if (showOpen) {
        OpenDialog(vm, onDismiss = { showOpen = false })
    }
}

// ------------------------------------------------------------------ Menüleiste

@Composable
private fun MenuBar(
    projectName: String,
    onImport: () -> Unit,
    onNew: () -> Unit,
    onOpen: () -> Unit,
    onSaveAs: () -> Unit,
    onExport: () -> Unit,
    onAutoMix: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(FusionColors.Header).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuButton("Datei") { close ->
            DropdownMenuItem(text = { Text("Neuer Mix") }, onClick = { close(); onNew() })
            DropdownMenuItem(text = { Text("Mix öffnen …") }, onClick = { close(); onOpen() })
            DropdownMenuItem(text = { Text("Mix speichern unter …") }, onClick = { close(); onSaveAs() })
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Mix exportieren (WAV) …") }, onClick = { close(); onExport() })
        }
        MenuButton("Bibliothek") { close ->
            DropdownMenuItem(text = { Text("Songs hinzufügen …") }, onClick = { close(); onImport() })
        }
        MenuButton("Mix") { close ->
            DropdownMenuItem(text = { Text("Auto-Mix …") }, onClick = { close(); onAutoMix() })
        }
        Spacer(Modifier.weight(1f))
        Text(projectName, color = FusionColors.TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        Text(
            "MixMasterCL",
            color = FusionColors.Accent,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}

@Composable
private fun MenuButton(label: String, content: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(label, color = FusionColors.Text) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { open = false }
        }
    }
}

// ------------------------------------------------------------------ obere Panels

@Composable
private fun TopPanels(
    wide: Boolean,
    library: List<LibraryTrack>,
    vm: MixViewModel,
    playing: Boolean,
    onImport: () -> Unit,
    onEditBpm: (LibraryTrack) -> Unit,
) {
    if (wide) {
        Row(Modifier.fillMaxSize().padding(4.dp)) {
            LibraryPanel(library, vm, onImport, onEditBpm, Modifier.weight(1f).fillMaxHeight())
            Spacer(Modifier.width(6.dp))
            PlaylistPanel(vm, playing, onEditBpm, Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        var tab by rememberSaveable { mutableStateOf(1) }
        Column(Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = tab, containerColor = FusionColors.Header) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Bibliothek") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Playlist") })
            }
            Box(Modifier.fillMaxSize().padding(4.dp)) {
                if (tab == 0) LibraryPanel(library, vm, onImport, onEditBpm, Modifier.fillMaxSize())
                else PlaylistPanel(vm, playing, onEditBpm, Modifier.fillMaxSize())
            }
        }
    }
}

private enum class SortCol { TITLE, ARTIST, BPM, TIME }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryPanel(
    tracks: List<LibraryTrack>,
    vm: MixViewModel,
    onImport: () -> Unit,
    onEditBpm: (LibraryTrack) -> Unit,
    modifier: Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(SortCol.TITLE) }
    var asc by rememberSaveable { mutableStateOf(true) }
    var selectedId by remember { mutableStateOf<String?>(null) }

    val shown = remember(tracks, query, sort, asc) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) tracks else tracks.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }
        val sorted = when (sort) {
            SortCol.TITLE -> filtered.sortedBy { it.title.lowercase() }
            SortCol.ARTIST -> filtered.sortedBy { it.artist.lowercase() }
            SortCol.BPM -> filtered.sortedBy { it.bpm }
            SortCol.TIME -> filtered.sortedBy { it.totalFrames }
        }
        if (asc) sorted else sorted.reversed()
    }
    fun header(col: SortCol) { if (sort == col) asc = !asc else { sort = col; asc = true } }
    fun arrow(col: SortCol) = if (sort == col) (if (asc) " ▲" else " ▼") else ""

    PanelFrame(modifier) {
        // Werkzeugleiste wie in Fusion: + | (Gesamte Bibliothek) | Suche
        Row(
            Modifier.fillMaxWidth().background(FusionColors.PanelLight).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onImport, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Add, "Songs hinzufügen", tint = FusionColors.Accent)
            }
            Text("(Gesamte Bibliothek)", color = FusionColors.TextDim, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            SearchBox(query, { query = it }, Modifier.weight(1f))
        }
        TableHeader {
            HeaderCell("Titel" + arrow(SortCol.TITLE), 3f) { header(SortCol.TITLE) }
            HeaderCell("Interpret" + arrow(SortCol.ARTIST), 2f) { header(SortCol.ARTIST) }
            HeaderCell("BPM" + arrow(SortCol.BPM), 1.1f, TextAlign.End) { header(SortCol.BPM) }
            HeaderCell("Zeit" + arrow(SortCol.TIME), 1f, TextAlign.End) { header(SortCol.TIME) }
            HeaderCell("Tonart", 1.2f, TextAlign.End) {}
            Spacer(Modifier.width(36.dp))
        }
        if (tracks.isEmpty()) {
            EmptyHint("Bibliothek", "Tippe auf + und wähle Musikdateien aus.")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(shown, key = { _, t -> t.id }) { _, t ->
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (selectedId == t.id) FusionColors.Selected else Color.Transparent)
                                .combinedClickable(
                                    onClick = { selectedId = t.id },
                                    onDoubleClick = { vm.addToMix(t) },
                                    onLongClick = { selectedId = t.id; menu = true },
                                )
                                .padding(start = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cell(t.title, 3f)
                            Cell(t.artist, 2f, dim = true)
                            Cell(formatBpm(t.bpm), 1.1f, align = TextAlign.End)
                            Cell(formatTime(t.durationSec), 1f, align = TextAlign.End)
                            Cell(t.camelot?.let { "$it ${t.keyName ?: ""}" } ?: "…", 1.2f, align = TextAlign.End, dim = t.camelot == null)
                            IconButton(onClick = { vm.addToMix(t) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Add, "Zur Playlist", tint = FusionColors.WaveA, modifier = Modifier.size(20.dp))
                            }
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Zur Playlist hinzufügen") }, onClick = { menu = false; vm.addToMix(t) })
                            DropdownMenuItem(text = { Text("BPM / Beat-Raster bearbeiten …") }, onClick = { menu = false; onEditBpm(t) })
                            DropdownMenuItem(text = { Text("Neu analysieren (Tonart, Aufbau)") }, onClick = { menu = false; vm.reanalyze(t.id) })
                            DropdownMenuItem(text = { Text("Aus Bibliothek löschen") }, onClick = { menu = false; vm.removeTrackFromLibrary(t.id) })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistPanel(
    vm: MixViewModel,
    playing: Boolean,
    onEditBpm: (LibraryTrack) -> Unit,
    modifier: Modifier,
) {
    val placed by vm.placed.collectAsState()
    val selected by vm.selected.collectAsState()
    val bpm by vm.bpm.collectAsState()

    PanelFrame(modifier) {
        // Transport-Leiste wie in Fusion oberhalb der Playlist
        Row(
            Modifier.fillMaxWidth().background(FusionColors.PanelLight).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { vm.togglePlay() }) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", tint = FusionColors.Accent)
            }
            IconButton(onClick = { vm.stop() }) { Icon(Icons.Default.Stop, "Stopp", tint = FusionColors.Text) }
            IconButton(onClick = { vm.skip(-1) }) { Icon(Icons.Default.SkipPrevious, "Vorheriger Song", tint = FusionColors.Text) }
            IconButton(onClick = { vm.skip(1) }) { Icon(Icons.Default.SkipNext, "Nächster Song", tint = FusionColors.Text) }
            Spacer(Modifier.weight(1f))
            Text("${placed.size} Songs", color = FusionColors.TextDim, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
        }
        TableHeader {
            Spacer(Modifier.width(34.dp))
            HeaderCell("#", 0.5f) {}
            HeaderCell("Titel", 3f) {}
            HeaderCell("Interpret", 2f) {}
            HeaderCell("BPM", 1.1f, TextAlign.End) {}
            HeaderCell("Transition", 1.4f, TextAlign.End) {}
        }
        if (placed.isEmpty()) {
            EmptyHint("Playlist", "Songs in der Bibliothek mit + oder Doppeltipp hinzufügen.")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(placed, key = { _, p -> p.clip.id }) { i, p ->
                    var menu by remember { mutableStateOf(false) }
                    var dragY by remember { mutableFloatStateOf(0f) }
                    var dragging by remember { mutableStateOf(false) }
                    var rowH by remember { mutableIntStateOf(1) }
                    val clipId = rememberUpdatedState(p.clip.id)
                    Box(
                        Modifier.zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer { translationY = dragY }
                            .onSizeChanged { rowH = it.height },
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .background(
                                    when {
                                        dragging -> FusionColors.PanelLight
                                        selected == p.clip.id -> FusionColors.Selected
                                        else -> Color.Transparent
                                    },
                                )
                                .combinedClickable(
                                    onClick = { vm.select(p.clip.id) },
                                    onDoubleClick = { vm.select(p.clip.id); vm.seekBeat(p.startBeat); if (!playing) vm.togglePlay() },
                                    onLongClick = { vm.select(p.clip.id); menu = true },
                                )
                                .padding(end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Greifer: Zeile mit dem Finger an eine neue Stelle ziehen
                            Icon(
                                Icons.Default.DragHandle, "Verschieben", tint = FusionColors.TextDim,
                                modifier = Modifier.size(40.dp).padding(8.dp)
                                    .pointerInput(Unit) {
                                        detectDragGestures(
                                            onDragStart = { dragging = true; dragY = 0f },
                                            onDragEnd = {
                                                val steps = kotlin.math.round(dragY / rowH).toInt()
                                                dragging = false; dragY = 0f
                                                if (steps != 0) vm.moveClip(clipId.value, steps)
                                            },
                                            onDragCancel = { dragging = false; dragY = 0f },
                                            onDrag = { ch, d -> ch.consume(); dragY += d.y },
                                        )
                                    },
                            )
                            Cell("${i + 1}", 0.5f, dim = true)
                            Cell(p.track.title, 3f)
                            Cell(p.track.artist, 2f, dim = true)
                            Cell(formatBpm(p.track.bpm), 1.1f, align = TextAlign.End,
                                // rot = großer Tempo-Sprung zum vorherigen Song
                                color = placed.getOrNull(i - 1)?.let { prev ->
                                    if (kotlin.math.abs(p.track.bpm - prev.track.bpm) > prev.track.bpm * 0.08) Color(0xFFFF7070) else null
                                } ?: FusionColors.Text)
                            Cell(if (i == 0) "–" else "${p.fadeInBeats.toInt()} Beats", 1.4f, align = TextAlign.End, dim = true)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Hier abspielen") }, onClick = {
                                menu = false; vm.seekBeat(p.startBeat); if (!playing) vm.togglePlay()
                            })
                            DropdownMenuItem(text = { Text("Nach oben") }, onClick = { menu = false; vm.moveClip(p.clip.id, -1) })
                            DropdownMenuItem(text = { Text("Nach unten") }, onClick = { menu = false; vm.moveClip(p.clip.id, 1) })
                            DropdownMenuItem(text = { Text("BPM / Beat-Raster bearbeiten …") }, onClick = { menu = false; onEditBpm(p.track) })
                            DropdownMenuItem(text = { Text("Hüllkurven zurücksetzen") }, onClick = { menu = false; vm.resetEnvelope(p.clip.id, null) })
                            DropdownMenuItem(
                                text = { Text("Aus Playlist entfernen") },
                                leadingIcon = { Icon(Icons.Default.Delete, null) },
                                onClick = { menu = false; vm.removeClip(p.clip.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Bausteine

@Composable
private fun PanelFrame(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .background(Color.Black, RoundedCornerShape(4.dp))
            .border(1.dp, FusionColors.Grid, RoundedCornerShape(4.dp)),
    ) { content() }
}

@Composable
private fun TableHeader(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(FusionColors.Panel).padding(start = 6.dp).height(30.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowScope.HeaderCell(text: String, weight: Float, align: TextAlign = TextAlign.Start, onClick: () -> Unit) {
    Text(
        text,
        modifier = Modifier.weight(weight).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        color = FusionColors.TextDim,
        fontSize = 12.sp,
        maxLines = 1,
        textAlign = align,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RowScope.Cell(
    text: String,
    weight: Float,
    align: TextAlign = TextAlign.Start,
    dim: Boolean = false,
    color: Color? = null,
) {
    Text(
        text,
        modifier = Modifier.weight(weight).padding(horizontal = 4.dp, vertical = 6.dp),
        color = color ?: if (dim) FusionColors.TextDim else FusionColors.Text,
        fontSize = 13.sp,
        maxLines = 1,
        textAlign = align,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun EmptyHint(title: String, hint: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = Color(0xFF8A8F99), fontSize = 34.sp)
        Spacer(Modifier.height(6.dp))
        Text(hint, color = FusionColors.TextDim, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun SearchBox(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    Row(
        modifier.background(Color(0xFFDADDE3), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = Color(0xFF555A66), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("BIBLIOTHEK DURCHSUCHEN", color = Color(0xFF8A8F99), fontSize = 12.sp)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.Black, fontSize = 13.sp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Ziehbarer Trenner zwischen oberem Bereich und Timeline. */
@Composable
private fun Splitter(totalHeight: Dp, onDrag: (Float) -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(14.dp)
            .pointerInput(totalHeight) {
                val h = totalHeight.toPx()
                detectVerticalDragGestures { change, dy -> change.consume(); onDrag(dy / h) }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(48.dp).height(4.dp).background(FusionColors.Grid, RoundedCornerShape(2.dp)))
    }
}

/** Der grüne Statusbalken aus Fusion: CURRENT / REMAINING / TOTAL + Master-BPM. */
@Composable
private fun StatusBar(
    currentSec: Double,
    totalSec: Double,
    currentBeat: Double,
    bpm: Double,
    tag: String,
    onBpmClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(FusionColors.Header).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .background(
                    Brush.verticalGradient(listOf(Color(0xFFB8F04A), Color(0xFF6FBF1F))),
                    RoundedCornerShape(10.dp),
                )
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val bar = (currentBeat / 4).toInt() + 1
            val beat = (currentBeat % 4).toInt() + 1
            StatusText("CURRENT ${formatTime(currentSec)} ($bar.$beat)")
            StatusText("REMAINING ${formatTime(totalSec - currentSec)}")
            StatusText("TOTAL ${formatTime(totalSec)}")
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.background(Color(0xFF2A2F3A), RoundedCornerShape(6.dp))
                .border(1.dp, FusionColors.Grid, RoundedCornerShape(6.dp))
                .clickable(onClick = onBpmClick)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Text(
                formatBpm(bpm) + if (tag.isNotEmpty()) " $tag" else "",
                color = FusionColors.Text, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun StatusText(t: String) {
    Text(t, color = Color(0xFF1F3A05), fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1)
}

// ------------------------------------------------------------------ Dialoge

@Composable
private fun TrackBpmDialog(track: LibraryTrack, onDismiss: () -> Unit, onSave: (Double, Double) -> Unit) {
    var text by remember { mutableStateOf(formatBpm(track.bpm).replace(',', '.')) }
    var first by remember { mutableStateOf(track.firstBeatFrame) }
    val taps = remember { mutableStateListOf<Long>() }
    val tapBpm = if (taps.size >= 2) 60000.0 * (taps.size - 1) / (taps.last() - taps.first()) else null

    fun current() = text.replace(',', '.').toDoubleOrNull() ?: track.bpm
    fun set(v: Double) { text = "%.2f".format(java.util.Locale.US, v) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, label = { Text("BPM") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { set(current() / 2) }) { Text("÷2") }
                    OutlinedButton(onClick = { set(current() * 2) }) { Text("×2") }
                    OutlinedButton(onClick = { set(track.detectedBpm) }) { Text("Erkannt: ${formatBpm(track.detectedBpm)}") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val now = System.currentTimeMillis()
                        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
                        taps.add(now)
                        if (taps.size > 16) taps.removeAt(0)
                    }) { Text("TAP") }
                    Text(tapBpm?.let { "≈ ${formatBpm(it)}" } ?: "Im Takt tippen", color = FusionColors.TextDim)
                    if (tapBpm != null) TextButton(onClick = { set(tapBpm) }) { Text("Übernehmen") }
                }
                Text("Beat-Raster verschieben (erster Beat: ${"%.3f".format(first / SAMPLE_RATE)} s)", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { first = (first - SAMPLE_RATE * 0.01).coerceAtLeast(0.0) }) { Text("−10 ms") }
                    OutlinedButton(onClick = { first += SAMPLE_RATE * 0.01 }) { Text("+10 ms") }
                    OutlinedButton(onClick = {
                        val fpb = SAMPLE_RATE * 60.0 / current()
                        first = (first - fpb / 2).let { if (it < 0) it + fpb else it }
                    }) { Text("½ Beat") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(current(), first) }) { Text("Speichern") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** T03: Tempo steuern – Songs folgen (Fusion-Standard) oder festes Tempo. */
@Composable
private fun TempoDialog(
    mode: TempoMode,
    autoMedian: Boolean,
    bpm: Double,
    hasCurve: Boolean,
    onDismiss: () -> Unit,
    onSave: (TempoMode, Boolean, Double, Boolean) -> Unit,
) {
    var m by remember { mutableStateOf(mode) }
    var isAuto by remember { mutableStateOf(autoMedian) }
    var text by remember { mutableStateOf("%.2f".format(java.util.Locale.US, bpm)) }
    var reset by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tempo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().clickable { m = TempoMode.FOLLOW }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = m == TempoMode.FOLLOW, onClick = { m = TempoMode.FOLLOW })
                    Column {
                        Text("Songs folgen")
                        Text("Jeder Song in seinem Tempo, in der Überblendung gleitend", color = FusionColors.TextDim, fontSize = 12.sp)
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { m = TempoMode.CONSTANT }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = m == TempoMode.CONSTANT, onClick = { m = TempoMode.CONSTANT })
                    Column {
                        Text("Festes Tempo")
                        Text("Alle Songs laufen im selben Tempo", color = FusionColors.TextDim, fontSize = 12.sp)
                    }
                }
                if (m == TempoMode.CONSTANT) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = isAuto, onCheckedChange = { isAuto = it })
                        Spacer(Modifier.width(10.dp))
                        Text("Mittelwert der Playlist")
                    }
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, enabled = !isAuto,
                        label = { Text("BPM") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
                if (hasCurve) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = reset, onCheckedChange = { reset = it })
                        Spacer(Modifier.width(10.dp))
                        Text("Eigene Tempokurve verwerfen")
                    }
                    Text(
                        "Solange eine eigene Tempokurve besteht (✎), gilt sie statt der Einstellung oben.",
                        color = FusionColors.TextDim, fontSize = 12.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(m, isAuto, text.replace(',', '.').toDoubleOrNull() ?: bpm, reset) }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Auto-Mix: Songs auswählen, ordnen und überblenden lassen. */
@Composable
private fun AutoMixDialog(
    librarySize: Int,
    playlistSize: Int,
    onDismiss: () -> Unit,
    onStart: (AutoMix.Options, Boolean) -> Unit,
) {
    var fromPlaylist by remember { mutableStateOf(playlistSize >= 2) }
    var arc by remember { mutableStateOf(AutoMix.Arc.RISING) }
    var fade by remember { mutableStateOf(AutoMix.Fade.AUTO) }
    var useKey by remember { mutableStateOf(true) }
    var bassSwap by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Auto-Mix") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Songs", fontSize = 13.sp, color = FusionColors.TextDim)
                ChoiceRow(
                    listOf("Ganze Bibliothek ($librarySize)" to false, "Nur Playlist ($playlistSize)" to true),
                    fromPlaylist,
                ) { fromPlaylist = it }
                Text("Energiebogen", fontSize = 13.sp, color = FusionColors.TextDim)
                ChoiceRow(AutoMix.Arc.entries.map { it.label to it }, arc) { arc = it }
                Text("Überblendung", fontSize = 13.sp, color = FusionColors.TextDim)
                ChoiceRow(AutoMix.Fade.entries.map { it.label to it }, fade) { fade = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = useKey, onCheckedChange = { useKey = it })
                    Spacer(Modifier.width(10.dp))
                    Text("Tonart beachten (Camelot)")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = bassSwap, onCheckedChange = { bassSwap = it })
                    Spacer(Modifier.width(10.dp))
                    Text("Bass-Swap in der Überblendung")
                }
                Text(
                    "Die App sortiert nach Tempo, Tonart und Energie und schneidet an Abschnittsgrenzen " +
                        "(Outro → Intro). Bei großen Tempo-Sprüngen wird kurz geschnitten. " +
                        "Der aktuelle Mix wird vorher als „Vor Auto-Mix“ gesichert.",
                    fontSize = 12.sp, color = FusionColors.TextDim,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onStart(AutoMix.Options(arc, fade, useKey, bassSwap), fromPlaylist) }) { Text("Mix erstellen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Auswahlknöpfe nebeneinander (umbrechend). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, value) in options) {
            val active = value == selected
            Text(
                label,
                fontSize = 13.sp,
                color = if (active) Color.Black else FusionColors.Text,
                modifier = Modifier
                    .background(if (active) FusionColors.Accent else FusionColors.PanelLight, RoundedCornerShape(14.dp))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun SaveAsDialog(name: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mix speichern unter") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onSave(text.trim()) }) { Text("Speichern") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun OpenDialog(vm: MixViewModel, onDismiss: () -> Unit) {
    var names by remember { mutableStateOf(vm.store.listProjects()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mix öffnen") },
        text = {
            if (names.isEmpty()) Text("Noch keine gespeicherten Mixe.")
            else LazyColumn {
                itemsIndexed(names) { _, n ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.openProject(n); onDismiss() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.FolderOpen, null, tint = FusionColors.Accent)
                        Spacer(Modifier.width(10.dp))
                        Text(n, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.deleteProject(n); names = vm.store.listProjects() }) {
                            Icon(Icons.Default.Delete, "Löschen", tint = FusionColors.TextDim)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}
