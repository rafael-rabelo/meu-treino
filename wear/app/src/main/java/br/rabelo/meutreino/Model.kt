package br.rabelo.meutreino

import org.json.JSONArray
import org.json.JSONObject

// ---------- Ficha (vem pronta do Apps Script, já com as edições feitas no celular) ----------

data class Block(val id: String, val label: String, val size: Int, val pos: Int)

data class LastUsed(val load: String, val at: String)

data class Exercise(
    val name: String,
    val key: String,
    val series: String,
    val load: String,
    val sets: Int?,
    val reps: String,
    val unilateral: Boolean,
    val durationSec: Int?,
    val restSec: Int?,
    val block: Block?,
    val lastUsed: LastUsed?,
)

data class Warmup(val title: String, val text: String, val durationSec: Int?)

data class Treino(val name: String, val label: String, val warmup: List<Warmup>, val exercises: List<Exercise>)

data class Ficha(val id: String, val period: String, val treinos: List<Treino>)

data class Payload(val ficha: Ficha?, val nextTi: Int, val restDefault: Int, val fetchedAt: String)

private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")
private fun JSONObject.intOrNull(k: String): Int? = if (!has(k) || isNull(k)) null else optInt(k)

fun parsePayload(json: String): Payload {
    val o = JSONObject(json)
    if (o.has("error")) throw IllegalStateException(o.getString("error"))
    val f = o.optJSONObject("ficha")
    val ficha = f?.let { fj ->
        val treinos = fj.getJSONArray("treinos").objects().map { t ->
            Treino(
                name = t.str("name"),
                label = t.str("label"),
                warmup = t.optJSONArray("warmup").objects().map { w ->
                    Warmup(w.str("title"), w.str("text"), w.intOrNull("durationSec"))
                },
                exercises = t.getJSONArray("exercises").objects().map { e ->
                    val b = e.optJSONObject("block")
                    val lu = e.optJSONObject("lastUsed")
                    Exercise(
                        name = e.str("name"), key = e.str("key"), series = e.str("series"), load = e.str("load"),
                        sets = e.intOrNull("sets"), reps = e.str("reps"), unilateral = e.optBoolean("unilateral"),
                        durationSec = e.intOrNull("durationSec"), restSec = e.intOrNull("restSec"),
                        block = b?.let { Block(it.str("id"), it.str("label"), it.optInt("size"), it.optInt("pos")) },
                        lastUsed = lu?.let { LastUsed(it.str("load"), it.str("at")) },
                    )
                },
            )
        }
        Ficha(fj.str("id"), fj.str("period"), treinos)
    }
    return Payload(ficha, o.optInt("nextTi", 0), o.optInt("restDefault", 30), o.str("fetchedAt"))
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

// ---------- Passos do treino ----------

sealed class Step {
    data class Warm(val w: Warmup) : Step()
    data class Ex(val ex: Exercise) : Step()
}

fun stepsOf(t: Treino): List<Step> = t.warmup.map { Step.Warm(it) } + t.exercises.map { Step.Ex(it) }

// ---------- Registros ----------

data class SetLog(
    val id: String, val step: Int, val key: String, val name: String,
    val load: String, val loadKg: Double?, val reps: String, val at: String, val hr: Int?,
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("step", step); put("key", key); put("name", name); put("load", load)
        put("loadKg", loadKg ?: JSONObject.NULL); put("reps", reps); put("at", at); put("hr", hr ?: JSONObject.NULL)
        put("device", "relogio")
    }

    companion object {
        fun fromJson(o: JSONObject) = SetLog(
            o.getString("id"), o.optInt("step"), o.optString("key"), o.optString("name"), o.optString("load"),
            if (o.isNull("loadKg")) null else o.optDouble("loadKg"), o.optString("reps"), o.optString("at"),
            if (o.isNull("hr")) null else o.optInt("hr"),
        )
    }
}

// ---------- Carga: ler e ajustar o número dentro do texto ("12 kg", "15,5 cada lado") ----------

private val NUM = Regex("""(\d+(?:[.,]\d+)?)""")

fun loadNumber(load: String): Double? {
    val lower = load.lowercase()
    if (Regex("preto|azul|verde|vermelho|amarelo|roxo|cinza|el[aá]stico").containsMatchIn(lower) && !lower.contains("kg")) return null
    return NUM.find(load)?.value?.replace(',', '.')?.toDoubleOrNull()
}

fun fmtKg(v: Double): String =
    if (v % 1.0 == 0.0) v.toLong().toString() else ("%.1f".format(java.util.Locale.US, v)).replace('.', ',')

/** Soma/subtrai um passo do número da carga, preservando o resto do texto. */
fun adjustLoad(load: String, dir: Int): String {
    val cur = loadNumber(load)
    if (cur == null) {
        if (load.isNotBlank() && NUM.find(load) == null) return load   // ex.: "Preto" (elástico)
        val v = if (dir > 0) 1.0 else 0.0
        return if (v == 0.0) "" else "${fmtKg(v)} kg"
    }
    val step = if (cur < 10 || cur % 1.0 != 0.0) 0.5 else 1.0
    val nv = (cur + dir * step).coerceAtLeast(0.0)
    val m = NUM.find(load)!!
    return load.replaceRange(m.range, fmtKg(nv))
}

fun fmtTime(sec: Long): String {
    val s = sec.coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

fun fmtRest(s: Int): String = when {
    s >= 60 && s % 60 == 0 -> "${s / 60} min"
    s >= 60 -> fmtTime(s.toLong())
    else -> "$s s"
}
