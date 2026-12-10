package br.rabelo.meutreino

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

enum class Screen { Home, Workout, Menu, Done }

data class TimerState(val kind: String, val endAt: Long, val total: Int, val label: String)

/** Estado do treino em andamento. Tudo observável pelo Compose (a tela redesenha sozinha a cada mudança). */
class Active(
    val sessionId: String,
    val ti: Int,
    val startedAt: String,
    step0: Int,
    done0: List<Int>,
    used0: List<String?>,
    sets0: List<SetLog>,
) {
    var step by mutableIntStateOf(step0)
    val done: SnapshotStateList<Int> = mutableStateListOf<Int>().apply { addAll(done0) }
    val used: SnapshotStateList<String?> = mutableStateListOf<String?>().apply { addAll(used0) }
    val sets: SnapshotStateList<SetLog> = mutableStateListOf<SetLog>().apply { addAll(sets0) }

    fun toJson(): JSONObject = JSONObject().apply {
        put("sessionId", sessionId); put("ti", ti); put("startedAt", startedAt); put("step", step)
        put("done", JSONArray(done.toList()))
        put("used", JSONArray(used.map { it ?: JSONObject.NULL }))
        put("sets", JSONArray(sets.map { it.toJson() }))
    }

    companion object {
        fun fromJson(o: JSONObject, n: Int): Active {
            val d = o.getJSONArray("done"); val u = o.getJSONArray("used")
            return Active(
                o.getString("sessionId"), o.getInt("ti"), o.getString("startedAt"), o.getInt("step"),
                List(n) { if (it < d.length()) d.getInt(it) else 0 },
                List(n) { if (it < u.length() && !u.isNull(it)) u.getString(it) else null },
                o.getJSONArray("sets").objects().map { SetLog.fromJson(it) },
            )
        }
    }
}

class WorkoutVm(app: Application) : AndroidViewModel(app) {
    private val repo = Repo(app)

    var screen by mutableStateOf(Screen.Home)
    var payload by mutableStateOf<Payload?>(null)
    var status by mutableStateOf("")
    var loading by mutableStateOf(false)
    var active by mutableStateOf<Active?>(null)
    var timer by mutableStateOf<TimerState?>(null)
    var now by mutableLongStateOf(System.currentTimeMillis())
    var version by mutableIntStateOf(0)       // força recomposição quando 'active' muda por dentro
    var lastSummary by mutableStateOf("")
    private var ticker: Job? = null

    val configured get() = repo.scriptUrl.isNotBlank()

    init {
        repo.cachedPayload?.let { runCatching { payload = parsePayload(it) } }
        restoreActive()
        refresh()
    }

    fun setUrl(url: String) { repo.scriptUrl = url; refresh() }

    fun refresh() {
        if (!configured) { status = "Configure pelo computador"; return }
        viewModelScope.launch {
            loading = true
            status = "Atualizando…"
            val left = repo.flush()
            status = try {
                payload = parsePayload(repo.fetchPayload())
                repo.lastSync = Instant.now().toString()
                if (left > 0) "$left treino(s) a enviar" else "Atualizado"
            } catch (e: Exception) {
                if (e.message == "unauthorized") "Chave inválida" else if (payload != null) "Sem conexão: usando a última ficha" else "Sem conexão"
            }
            loading = false
        }
    }

    // ---------- treino ----------
    private fun ficha() = payload?.ficha
    private fun treino() = active?.let { ficha()?.treinos?.getOrNull(it.ti) }
    fun steps(): List<Step> = treino()?.let { stepsOf(it) } ?: emptyList()
    fun treinoName(): String = treino()?.name ?: ""

    fun start(ti: Int) {
        val t = ficha()?.treinos?.getOrNull(ti) ?: return
        val n = stepsOf(t).size
        active = Active(UUID.randomUUID().toString().take(12), ti, Instant.now().toString(), 0, List(n) { 0 }, List(n) { null }, emptyList())
        HeartRate.reset()
        timer = null
        screen = Screen.Workout
        save()
    }

    fun loadText(i: Int): String {
        val a = active ?: return ""
        val st = steps().getOrNull(i) as? Step.Ex ?: return ""
        return a.used[i] ?: st.ex.lastUsed?.load ?: st.ex.load
    }

    fun adjust(dir: Int) {
        val a = active ?: return
        val i = a.step
        if (steps().getOrNull(i) !is Step.Ex) return
        val nv = adjustLoad(loadText(i), dir)
        if (nv != loadText(i)) { a.used[i] = nv; bump() }
    }

    /** Botão principal: "Feito" no aquecimento, "Série feita" nos exercícios (ou inicia a série por tempo). */
    fun primary() {
        val a = active ?: return
        val steps = steps()
        val i = a.step.coerceIn(0, steps.size - 1)
        when (val st = steps[i]) {
            is Step.Warm -> { a.done[i] = 1; go(i + 1) }
            is Step.Ex -> {
                val nSets = st.ex.sets ?: 1
                if (a.done[i] >= nSets) { if (i < steps.size - 1) go(i + 1) else finish(); return }
                val dur = st.ex.durationSec
                if (dur != null && dur > 0 && timer == null) startTimer("work", dur, "${st.ex.name} · série ${a.done[i] + 1}")
                else markSet()
            }
        }
    }

    fun warmTimer() {
        val a = active ?: return
        val st = steps().getOrNull(a.step) as? Step.Warm ?: return
        st.w.durationSec?.let { startTimer("warm", it, st.w.title) }
    }

    /** Próximo exercício do bloco que ainda tem séries; extra=1 simula a série atual já marcada. */
    private fun nextInBlock(i: Int, members: List<Int>, extra: Int = 0): Pair<Int, Boolean>? {
        val a = active ?: return null
        val steps = steps()
        val pos = members.indexOf(i)
        for (d in 1..members.size) {
            val k = members[(pos + d) % members.size]
            val ex = (steps[k] as Step.Ex).ex
            if ((ex.sets ?: 1) - a.done[k] - (if (k == i) extra else 0) > 0) return k to (pos + d >= members.size)
        }
        return null
    }

    fun blockMembers(id: String): List<Int> =
        steps().mapIndexedNotNull { k, s -> if (s is Step.Ex && s.ex.block?.id == id) k else null }

    /** Nome do próximo do bloco, se for direto (sem descanso). */
    fun nextInBlockName(): String? {
        val a = active ?: return null
        val st = steps().getOrNull(a.step) as? Step.Ex ?: return null
        val b = st.ex.block ?: return null
        val nx = nextInBlock(a.step, blockMembers(b.id), extra = 1)
        return if (nx != null && !nx.second) (steps()[nx.first] as Step.Ex).ex.name else null
    }

    private fun markSet() {
        val a = active ?: return
        val steps = steps()
        val i = a.step
        val ex = (steps[i] as Step.Ex).ex
        val load = loadText(i)
        a.used[i] = load
        a.done[i]++
        a.sets.add(SetLog(UUID.randomUUID().toString().take(12), i, ex.key, ex.name, load, loadNumber(load), ex.reps, Instant.now().toString(), HeartRate.current.value))
        Timers.vibrate(getApplication(), long = false)
        val rest = ex.restSec ?: (payload?.restDefault ?: 30)
        val nSets = ex.sets ?: 1
        val isLast = i == steps.size - 1
        val nameOf = { k: Int -> when (val s = steps[k]) { is Step.Ex -> s.ex.name; is Step.Warm -> s.w.title } }

        val b = ex.block
        if (b != null) {
            val members = blockMembers(b.id)
            val nx = nextInBlock(i, members)
            when {
                nx != null && !nx.second -> { a.step = nx.first; save(); bump() }
                nx != null -> {
                    a.step = nx.first; save(); bump()
                    if (rest > 0) startTimer("rest", rest, "Rodada ${a.done[nx.first] + 1} · ${nameOf(nx.first)}")
                }
                else -> {
                    val after = members.last() + 1
                    if (after >= steps.size) { a.step = members.last(); save(); bump(); return }
                    a.step = after; save(); bump()
                    if (rest > 0) startTimer("rest", rest, "Próximo: ${nameOf(after)}")
                }
            }
            return
        }
        if (a.done[i] >= nSets) {
            if (isLast) { save(); bump(); return }
            a.step = i + 1; save(); bump()
            if (rest > 0) startTimer("rest", rest, "Próximo: ${nameOf(i + 1)}")
        } else {
            save(); bump()
            if (rest > 0) startTimer("rest", rest, "Série ${a.done[i] + 1} de $nSets")
        }
    }

    fun go(k: Int) {
        val a = active ?: return
        a.step = k.coerceIn(0, steps().size - 1)
        timer?.let { cancelTimer() }
        save(); bump()
        screen = Screen.Workout
    }

    fun finish() {
        val a = active ?: return
        cancelTimer()
        val f = ficha()
        if (a.sets.isNotEmpty() && f != null) {
            val s = JSONObject().apply {
                put("id", a.sessionId); put("device", "relogio"); put("fichaId", f.id); put("period", f.period)
                put("ti", a.ti); put("treinoName", treinoName()); put("startedAt", a.startedAt); put("finishedAt", Instant.now().toString())
                put("hrAvg", HeartRate.avg() ?: JSONObject.NULL); put("hrMax", if (HeartRate.max > 0) HeartRate.max else JSONObject.NULL)
                put("sets", JSONArray(a.sets.map { it.toJson() }))
            }
            repo.enqueue(s)
            val ex = a.sets.map { it.step }.toSet().size
            lastSummary = "${a.sets.size} séries · $ex exercícios" + (HeartRate.avg()?.let { " · ♥ $it" } ?: "")
        } else lastSummary = "Nenhuma série registrada"
        active = null
        repo.activeWorkout = null
        WorkoutService.stop(getApplication())
        screen = Screen.Done
        viewModelScope.launch {
            val left = repo.flush()
            status = if (left == 0) "Treino enviado ✓" else "Será enviado quando houver conexão"
            if (left == 0) runCatching { payload = parsePayload(repo.fetchPayload()) }
        }
    }

    fun discard() {
        cancelTimer(); active = null; repo.activeWorkout = null
        WorkoutService.stop(getApplication()); screen = Screen.Home
    }

    // ---------- timers ----------
    private fun startTimer(kind: String, sec: Int, label: String) {
        val end = System.currentTimeMillis() + sec * 1000L
        timer = TimerState(kind, end, sec, label)
        Timers.schedule(getApplication(), end, if (kind == "rest") "Fim do descanso" else "Tempo!", label)
        save()
        startTicker()
    }

    fun addTime(sec: Int) {
        val t = timer ?: return
        val end = maxOf(System.currentTimeMillis(), t.endAt + sec * 1000L)
        timer = t.copy(endAt = end, total = if (sec > 0) t.total + sec else t.total)
        Timers.schedule(getApplication(), end, if (t.kind == "rest") "Fim do descanso" else "Tempo!", t.label)
        save()
    }

    fun skipTimer() {
        val t = timer ?: return
        cancelTimer()
        if (t.kind == "work") markSet()
    }

    private fun cancelTimer() {
        timer = null
        Timers.cancel(getApplication())
        save()
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = viewModelScope.launch {
            while (isActive) {
                now = System.currentTimeMillis()
                val t = timer
                if (t == null) break
                if (now >= t.endAt) {
                    timer = null
                    save()
                    if (t.kind == "work") markSet()
                    break
                }
                delay(250)
            }
        }
    }

    /** Chamado quando o app volta para a frente (o alarme já vibrou se o tempo acabou). */
    fun onResume() {
        now = System.currentTimeMillis()
        if (timer != null) startTicker()
    }

    // ---------- persistência ----------
    private fun bump() { version++ }

    private fun save() {
        val a = active
        repo.activeWorkout = a?.toJson()?.apply {
            timer?.let { put("timer", JSONObject().put("kind", it.kind).put("endAt", it.endAt).put("total", it.total).put("label", it.label)) }
        }?.toString()
    }

    private fun restoreActive() {
        val txt = repo.activeWorkout ?: return
        runCatching {
            val o = JSONObject(txt)
            val t = payload?.ficha?.treinos?.getOrNull(o.getInt("ti")) ?: return
            active = Active.fromJson(o, stepsOf(t).size)
            o.optJSONObject("timer")?.let { tj ->
                val end = tj.getLong("endAt")
                if (end > System.currentTimeMillis()) { timer = TimerState(tj.getString("kind"), end, tj.getInt("total"), tj.getString("label")); startTicker() }
            }
            screen = Screen.Workout
        }
    }
}
