package br.rabelo.meutreino

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Colors

val Accent = Color(0xFF4C8DFF)
val Good = Color(0xFF3FB871)
val Orange = Color(0xFFD9732A)
val Ink2 = Color(0xFFB4B9C4)
val Card = Color(0xFF262A33)

@Composable
fun App(vm: WorkoutVm, ambient: Boolean, onStart: (Int) -> Unit) {
    MaterialTheme(colors = Colors(primary = Accent, secondary = Good, background = Color.Black)) {
        Scaffold(timeText = { if (!ambient) TimeText() }) {
            val v = vm.version  // muda a cada série/ajuste: força redesenhar as telas
            when (vm.screen) {
                Screen.Home -> HomeScreen(vm, onStart)
                Screen.Workout -> if (vm.timer != null) TimerScreen(vm, ambient) else StepScreen(vm, ambient, v)
                Screen.Menu -> MenuScreen(vm, v)
                Screen.Done -> DoneScreen(vm)
            }
        }
    }
}

// ---------------- Início: lista de treinos da ficha atual ----------------
@Composable
fun HomeScreen(vm: WorkoutVm, onStart: (Int) -> Unit) {
    val state = rememberScalingLazyListState()
    Scaffold(positionIndicator = { PositionIndicator(scalingLazyListState = state) }) {
        ScalingLazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
            val f = vm.payload?.ficha
            item { ListHeader { Text(f?.period ?: "Meu Treino", textAlign = TextAlign.Center) } }
            if (!vm.configured) {
                item {
                    Text(
                        "Configure o endereço do Apps Script pelo computador (veja o passo a passo no chat).",
                        textAlign = TextAlign.Center, fontSize = 13.sp, color = Ink2, modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            if (vm.active != null) {
                item {
                    Chip(
                        onClick = { vm.screen = Screen.Workout },
                        label = { Text("Continuar treino") },
                        secondaryLabel = { Text(vm.treinoName()) },
                        colors = ChipDefaults.primaryChipColors(backgroundColor = Good),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (f != null) {
                val next = vm.payload?.nextTi ?: 0
                val order = listOf(next) + f.treinos.indices.filter { it != next }
                order.forEach { ti ->
                    val t = f.treinos[ti]
                    item {
                        Chip(
                            onClick = { onStart(ti) },
                            label = { Text(t.name + if (t.label.isNotBlank()) " · ${t.label}" else "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            secondaryLabel = { Text((if (ti == next) "Hoje · " else "") + "${t.exercises.size} exercícios") },
                            colors = if (ti == next) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            item {
                Chip(
                    onClick = { vm.refresh() },
                    label = { Text(if (vm.loading) "Atualizando…" else "Atualizar ficha") },
                    secondaryLabel = { if (vm.status.isNotBlank()) Text(vm.status, maxLines = 2) },
                    colors = ChipDefaults.childChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

// ---------------- Exercício atual ----------------
@Composable
fun StepScreen(vm: WorkoutVm, ambient: Boolean, @Suppress("UNUSED_PARAMETER") version: Int) {
    val a = vm.active ?: return
    val steps = vm.steps()
    if (steps.isEmpty()) return
    val i = a.step.coerceIn(0, steps.size - 1)
    val st = steps[i]
    val hr by HeartRate.current.collectAsState()
    val focus = remember { FocusRequester() }
    var acc by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(i) { runCatching { focus.requestFocus() } }

    val exCount = steps.count { it is Step.Ex }
    val warmCount = steps.size - exCount

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onRotaryScrollEvent {
                acc += it.verticalScrollPixels
                val th = 48f
                while (acc >= th) { vm.adjust(+1); acc -= th }
                while (acc <= -th) { vm.adjust(-1); acc += th }
                true
            }
            .focusRequester(focus)
            .focusable()
            .padding(top = 28.dp, start = 14.dp, end = 14.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val dim = if (ambient) Color.Gray else Ink2
        when (st) {
            is Step.Warm -> {
                Text("Antes de começar", fontSize = 12.sp, color = dim)
                Text(st.w.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(st.w.text, fontSize = 14.sp, color = dim, textAlign = TextAlign.Center, maxLines = 3)
                Spacer(Modifier.height(8.dp))
                if (!ambient) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallBtn("⋯") { vm.screen = Screen.Menu }
                    if (st.w.durationSec != null) SmallBtn("⏱") { vm.warmTimer() }
                    Button(onClick = { vm.primary() }, modifier = Modifier.size(52.dp)) { Text("✓", fontSize = 22.sp) }
                }
            }
            is Step.Ex -> {
                val ex = st.ex
                val nSets = ex.sets ?: 1
                val done = a.done[i]
                val allDone = done >= nSets
                val top = buildString {
                    append("${i - warmCount + 1}/$exCount")
                    ex.block?.let { append(" · Bloco ${it.label} ${it.pos + 1}/${it.size}") }
                    hr?.let { append(" · ♥$it") }
                }
                Text(top, fontSize = 11.sp, color = if (ex.block != null) Accent else dim, maxLines = 1)
                Text(
                    ex.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp,
                )
                val serie = if (allDone) "Séries concluídas" else "Série ${done + 1}/$nSets" + if (ex.reps.isNotBlank()) " · ${ex.reps}" else ""
                Text(serie, fontSize = 13.sp, color = dim, maxLines = 1)
                Spacer(Modifier.height(2.dp))
                // carga: gire a borda ou use −/+
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!ambient) SmallBtn("−") { vm.adjust(-1) }
                    val load = vm.loadText(i)
                    Text(if (load.isBlank()) "sem carga" else load, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        color = if (load.isBlank()) dim else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(92.dp), textAlign = TextAlign.Center)
                    if (!ambient) SmallBtn("+") { vm.adjust(+1) }
                }
                Spacer(Modifier.height(4.dp))
                if (!ambient) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallBtn("⋯") { vm.screen = Screen.Menu }
                    val isLast = i == steps.size - 1
                    val label = when {
                        allDone && isLast -> "Fim"
                        allDone -> "→"
                        ex.durationSec != null -> "▶"
                        else -> "✓"
                    }
                    Button(
                        onClick = { vm.primary() }, modifier = Modifier.size(52.dp),
                        colors = ButtonDefaults.buttonColors(backgroundColor = if (allDone) Good else Accent),
                    ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    Box(Modifier.size(36.dp))
                }
                val next = if (!allDone) vm.nextInBlockName() else null
                if (next != null && !ambient) Text("depois: $next", fontSize = 11.sp, color = Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else if (!allDone && !ambient && ex.durationSec == null) {
                    val r = ex.restSec ?: (vm.payload?.restDefault ?: 30)
                    Text("descanso ${fmtRest(r)}" + if (ex.block != null) " após a rodada" else "", fontSize = 11.sp, color = dim)
                }
            }
        }
    }
}

@Composable
fun SmallBtn(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.size(36.dp),
        colors = ButtonDefaults.buttonColors(backgroundColor = Card),
    ) { Text(text, fontSize = 16.sp) }
}

// ---------------- Descanso / série por tempo ----------------
@Composable
fun TimerScreen(vm: WorkoutVm, ambient: Boolean) {
    val t = vm.timer ?: return
    val remainingMs = (t.endAt - vm.now).coerceAtLeast(0)
    val progress = if (t.total > 0) remainingMs / (t.total * 1000f) else 0f
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (!ambient) CircularProgressIndicator(
            progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxSize().padding(3.dp),
            indicatorColor = if (t.kind == "rest") Accent else Orange, trackColor = Card, strokeWidth = 7.dp,
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 22.dp)) {
            Text(if (t.kind == "rest") "DESCANSO" else "EXECUÇÃO", fontSize = 11.sp, color = Ink2)
            if (ambient) {
                val end = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(t.endAt))
                Text("até $end", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            } else {
                Text(fmtTime((remainingMs + 999) / 1000), fontSize = 40.sp, fontWeight = FontWeight.Bold)
            }
            Text(t.label, fontSize = 12.sp, color = Ink2, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            if (!ambient) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallBtn("−15") { vm.addTime(-15) }
                Button(onClick = { vm.skipTimer() }, modifier = Modifier.size(44.dp)) { Text("»", fontSize = 18.sp) }
                SmallBtn("+15") { vm.addTime(15) }
            }
        }
    }
}

// ---------------- Menu ----------------
@Composable
fun MenuScreen(vm: WorkoutVm, @Suppress("UNUSED_PARAMETER") version: Int) {
    val a = vm.active
    val state = rememberScalingLazyListState()
    ScalingLazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        item { ListHeader { Text(vm.treinoName()) } }
        if (a != null) {
            item { Chip(onClick = { vm.screen = Screen.Workout }, label = { Text("Voltar ao exercício") }, modifier = Modifier.fillMaxWidth()) }
            item {
                Chip(onClick = { vm.finish() }, label = { Text("Encerrar e salvar") },
                    secondaryLabel = { Text("${a.sets.size} séries registradas") },
                    colors = ChipDefaults.primaryChipColors(backgroundColor = Good), modifier = Modifier.fillMaxWidth())
            }
            item { Chip(onClick = { vm.go(a.step + 1) }, label = { Text("Pular para o próximo") }, colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth()) }
            item { Chip(onClick = { vm.go(a.step - 1) }, label = { Text("Voltar ao anterior") }, colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth()) }
            item { Chip(onClick = { vm.discard() }, label = { Text("Descartar treino") }, colors = ChipDefaults.childChipColors(), modifier = Modifier.fillMaxWidth()) }
        }
    }
}

// ---------------- Fim ----------------
@Composable
fun DoneScreen(vm: WorkoutVm) {
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Treino salvo 💪", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(vm.lastSummary, fontSize = 13.sp, color = Ink2, textAlign = TextAlign.Center)
        Text(vm.status, fontSize = 12.sp, color = Ink2, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { vm.screen = Screen.Home }) { Text("OK") }
    }
}
