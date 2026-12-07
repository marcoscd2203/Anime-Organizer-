package com.animeorganizer.search

import com.animeorganizer.ml.TagVocab
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.max

/** Una condición de la búsqueda. */
class Term(
    /** Lo que escribió el usuario (para mostrarlo en la ficha). */
    val label: String,
    val kind: Kind,
    /** Etiquetas que valen (alcanza con una). */
    val tags: IntArray = IntArray(0),
    /** Rasgos típicos (personaje que el modelo no conoce): pesos que suman 1. */
    val profile: IntArray = IntArray(0),
    val weights: FloatArray = FloatArray(0),
    /** "sin X": la etiqueta no tiene que estar. */
    val exclude: Boolean = false,
    /** Se resolvió por internet. */
    val online: Boolean = false,
) {
    enum class Kind { TAG, CHARACTER, SERIES, TRAITS, UNKNOWN }
}

/**
 * Convierte lo que escribe el usuario ("chica de pelo rosa con paraguas", "frieren",
 * "miku sin gorro", "blue_hair") en condiciones sobre las etiquetas del modelo.
 *
 * Primero sin internet: diccionario español, colores ("ojos verdes" → green_eyes),
 * etiquetas del modelo escritas tal cual y nombres de personajes. Lo que quede sin
 * entender se consulta en Danbooru (personajes, series) o se traduce y se vuelve a leer.
 */
internal class QueryResolver(
    private val vocab: TagVocab,
    private val online: OnlineLookup,
) {
    private class Tok(val norm: String, val raw: String, val exclude: Boolean) {
        val stop: Boolean get() = norm in Dictionary.STOPWORDS
    }

    /** Texto para la ficha: lo que escribió el usuario. */
    private fun labelOf(toks: List<Tok>): String =
        toks.map { it.raw }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { toks.joinToString(" ") { it.norm } }

    /** Etiqueta normalizada ("two tone hair") → índice. */
    private val byKey: Map<String, Int> = HashMap<String, Int>(vocab.size * 2).also { map ->
        for (i in 0 until vocab.size) {
            val key = normalize(vocab.names[i])
            if (key.length < 2) continue
            val old = map[key]
            if (old == null || vocab.counts[i] > vocab.counts[old]) map[key] = i
        }
    }

    /** Palabra → personaje más popular que la tiene en el nombre ("miku" → hatsune_miku). */
    private val characterWords: Map<String, Int> = HashMap<String, Int>().also { map ->
        for (i in 0 until vocab.size) {
            if (!vocab.isCharacter(i)) continue
            for (w in normalize(vocab.names[i]).split(' ')) {
                if (w.length < 3 || w in Dictionary.NOT_NAMES) continue
                val old = map[w]
                if (old == null || vocab.counts[i] > vocab.counts[old]) map[w] = i
            }
        }
    }

    private val words: Map<String, String> = Dictionary.WORDS.mapKeys { normalize(it.key) }
    private val colorable: Map<String, String> = Dictionary.COLORABLE.mapKeys { normalize(it.key) }

    /** Sugerencias para lo que se está escribiendo (de más a menos usadas). */
    fun suggest(prefix: String, limit: Int = 8): List<String> {
        val p = normalize(prefix)
        if (p.length < 2) return emptyList()
        val local = words.keys.filter { it.startsWith(p) }.sortedBy { it.length }.take(3)
        val tags = (0 until vocab.size)
            .filter { !vocab.isRating(it) && normalize(vocab.names[it]).let { k -> k.startsWith(p) || k.contains(" $p") } }
            .sortedByDescending { vocab.counts[it] }
            .take(limit)
            .map { vocab.names[it] }
        return (local + tags).distinct().take(limit)
    }

    /**
     * Resuelve la consulta. [onStatus] avisa cuando hay que esperar a internet.
     * [useInternet] false: solo lo local (sin conexión o para la vista previa).
     */
    suspend fun resolve(query: String, useInternet: Boolean = true, onStatus: (String) -> Unit = {}): List<Term> {
        val toks = tokenize(query)
        val terms = ArrayList<Pair<Int, Term>>() // posición → condición, para mantener el orden
        val leftovers = ArrayList<Pair<Int, List<Tok>>>()
        var run = ArrayList<Tok>()
        var runStart = 0
        var negateNext = false
        var lastNoun: String? = null
        var lastNounAt = -10

        fun flush() {
            // Los "de", "con"… del final no son parte de lo que no se entendió.
            while (run.isNotEmpty() && run.last().stop) run.removeAt(run.size - 1)
            if (run.isNotEmpty()) leftovers += runStart to run
            run = ArrayList()
        }

        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            if (t.norm in Dictionary.NEGATIONS && i + 1 < toks.size) {
                flush()
                negateNext = true
                i++
                continue
            }
            val match = matchLocal(toks, i, lastNoun.takeIf { i - lastNounAt <= 4 })
            if (match != null) {
                flush()
                val (len, term, noun) = match
                val ex = negateNext || toks[i].exclude
                if (term != null) terms += i to if (ex) term.copy(exclude = true) else term
                negateNext = false
                if (noun != null) {
                    lastNoun = noun
                    lastNounAt = i + len
                }
                i += len
                continue
            }
            if (t.stop) {
                // Dentro de algo que no se entendió se conserva ("gafas de sol" se traduce entero).
                if (run.isNotEmpty()) run += t
                i++
                continue
            }
            if (run.isEmpty()) runStart = i
            run += if (negateNext && !t.exclude) Tok(t.norm, t.raw, true) else t
            negateNext = false
            i++
        }
        flush()

        if (leftovers.isNotEmpty()) {
            if (useInternet) onStatus("Buscando en internet…")
            val resolved = coroutineScope {
                leftovers.map { (pos, part) -> async { pos to resolveRun(part, useInternet) } }.awaitAll()
            }
            for ((pos, list) in resolved) list.forEach { terms += pos to it }
        }
        // Personajes que el modelo conoce: se suman sus rasgos, por si no los reconoce en alguna imagen.
        val withProfiles = if (useInternet) {
            coroutineScope {
                terms.map { (pos, term) ->
                    async {
                        if (term.kind == Term.Kind.CHARACTER && term.profile.isEmpty() && !term.exclude) {
                            val p = profileOf(vocab.names[term.tags.first()])
                            pos to if (p != null) term.copy(profile = p.first, weights = p.second, online = true) else term
                        } else {
                            pos to term
                        }
                    }
                }.awaitAll()
            }
        } else {
            terms
        }
        return withProfiles.sortedBy { it.first }.map { it.second }.distinctBy { it.label + it.exclude }
    }

    // ---------- Local ----------

    /** [term] null: palabras que se consumen sin agregar condición ("pelo" solo). */
    private data class Match(val length: Int, val term: Term?, val noun: String?)

    /** Prueba frases de 4 palabras a 1 a partir de [i]. */
    private fun matchLocal(toks: List<Tok>, i: Int, lastNoun: String?): Match? {
        for (n in minOf(4, toks.size - i) downTo 1) {
            val span = toks.subList(i, i + n)
            val phrase = span.joinToString(" ") { it.norm }
            val label = labelOf(span)

            // Sustantivo + color: "pelo rosa", "ojos de color verde", "vestido rojo".
            colorable[phrase]?.let { noun ->
                val color = findColor(toks, i + n)
                if (color != null) {
                    val (colorTag, used) = color
                    val fullLabel = labelOf(toks.subList(i, i + n + used))
                    val tag = vocab.indexOf("${colorTag}_$noun").takeIf { it >= 0 } ?: vocab.indexOf(noun)
                    if (tag >= 0) return Match(n + used, Term(fullLabel, Term.Kind.TAG, intArrayOf(tag)), noun)
                }
            }
            for (variant in variants(phrase)) {
                words[variant]?.let { spec ->
                    val ids = spec.split('|').map { vocab.indexOf(it) }.filter { it >= 0 }
                    if (ids.isNotEmpty()) return Match(n, Term(label, kindOf(ids.first()), ids.toIntArray()), null)
                }
                byKey[variant]?.let { id ->
                    if (n > 1 || phrase !in Dictionary.STOPWORDS) {
                        return Match(n, Term(label, kindOf(id), intArrayOf(id)), null)
                    }
                }
            }
            // "miku hatsune" → hatsune_miku
            if (n == 2) {
                byKey["${span[1].norm} ${span[0].norm}"]?.takeIf { vocab.isCharacter(it) }?.let { id ->
                    return Match(2, Term(label, Term.Kind.CHARACTER, intArrayOf(id)), null)
                }
            }
            if (n == 1) {
                val w = span[0].norm
                // Sustantivo sin color ("paraguas", "vestido"): la prenda u objeto.
                colorable[w]?.let { noun ->
                    findColor(toks, i + 1)?.let { (colorTag, used) ->
                        val tag = vocab.indexOf("${colorTag}_$noun")
                        if (tag >= 0) {
                            val l = labelOf(toks.subList(i, i + 1 + used))
                            return Match(1 + used, Term(l, Term.Kind.TAG, intArrayOf(tag)), noun)
                        }
                    }
                    val id = vocab.indexOf(noun)
                    if (noun in BARE_NOUNS) return Match(1, null, noun)
                    if (id >= 0) return Match(1, Term(label, Term.Kind.TAG, intArrayOf(id)), noun)
                }
                // Color suelto: se aplica a lo último nombrado ("pelo rosa y azul") o a lo más común.
                colorOf(w)?.let { c ->
                    if (lastNoun != null) {
                        val id = vocab.indexOf("${c}_$lastNoun")
                        if (id >= 0) return Match(1, Term(label, Term.Kind.TAG, intArrayOf(id)), lastNoun)
                    }
                    val ids = listOf("${c}_theme", "${c}_hair", "${c}_dress", "${c}_eyes").map { vocab.indexOf(it) }.filter { it >= 0 }
                    if (ids.isNotEmpty()) return Match(1, Term(label, Term.Kind.TAG, ids.toIntArray()), null)
                }
                // Nombre de personaje por una sola palabra, si es claro.
                if (w.length >= 4 && !span[0].stop) {
                    characterWords[w]?.let { id -> return Match(1, Term(label, Term.Kind.CHARACTER, intArrayOf(id)), null) }
                }
            }
        }
        return null
    }

    /** Un color en [from] (saltando "de", "color"): devuelve el prefijo y cuántas palabras ocupa. */
    private fun findColor(toks: List<Tok>, from: Int): Pair<String, Int>? {
        var j = from
        while (j < toks.size && j - from < 3) {
            val w = toks[j].norm
            colorOf(w)?.let { return it to (j - from + 1) }
            if (w !in COLOR_FILLERS) return null
            j++
        }
        return null
    }

    private fun colorOf(w: String): String? {
        Dictionary.COLORS[w]?.let { return it }
        val singular = w.removeSuffix("es").takeIf { it != w && it.length > 2 }?.let { Dictionary.COLORS[it] }
            ?: w.removeSuffix("s").let { Dictionary.COLORS[it] }
        if (singular != null) return singular
        val base = w.removeSuffix("s")
        if (base.endsWith("a")) Dictionary.COLORS[base.dropLast(1) + "o"]?.let { return it }
        return null
    }

    /** Variantes de plural y género: "orejas puntiagudas" → "oreja puntiaguda", "rubias" → "rubia". */
    private fun variants(phrase: String): List<String> {
        val out = LinkedHashSet<String>()
        out += phrase
        val parts = phrase.split(' ')
        val singular = parts.joinToString(" ") { w ->
            when {
                w.length > 4 && w.endsWith("es") && !w.endsWith("ies") -> w.dropLast(2)
                w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
                else -> w
            }
        }
        out += singular
        out += parts.joinToString(" ") { w -> if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w }
        val last = singular.substringAfterLast(' ')
        if (last.endsWith("a")) out += singular.dropLast(1) + "o"
        if (last.endsWith("o")) out += singular.dropLast(1) + "a"
        return out.toList()
    }

    private fun kindOf(id: Int) = if (vocab.isCharacter(id)) Term.Kind.CHARACTER else Term.Kind.TAG

    // ---------- Internet ----------

    /** Resuelve palabras que no se entendieron localmente. */
    private suspend fun resolveRun(run: List<Tok>, useInternet: Boolean): List<Term> {
        val label = labelOf(run)
        val exclude = run.any { it.exclude }
        val content = run.filter { !it.stop }
        val query = content.joinToString(" ") { it.norm }
        val full = run.joinToString(" ") { it.norm }
        if (useInternet) {
            danbooru(query, label)?.let { return listOf(if (exclude) it.copy(exclude = true) else it) }
            // Traducido al inglés y vuelto a leer: "gafas de sol" → "sunglasses".
            online.translate(full)?.let { english ->
                val local = resolve(english, useInternet = false).filter { it.kind != Term.Kind.UNKNOWN }
                if (local.isNotEmpty()) {
                    return local.map { it.copy(label = label, exclude = exclude || it.exclude, online = true) }
                        .let { if (it.size == 1) it else listOf(merge(label, it, exclude)) }
                }
                if (normalize(english) != full) {
                    danbooru(normalize(english), label)?.let { return listOf(if (exclude) it.copy(exclude = true) else it) }
                }
            }
        }
        // Sin internet: un nombre de personaje corto ("rem") o se avisa que no se entendió.
        if (content.size == 1) {
            characterWords[content[0].norm]?.let { id ->
                return listOf(Term(label, Term.Kind.CHARACTER, intArrayOf(id), exclude = exclude))
            }
        }
        if (content.size > 1) {
            // Palabra por palabra, por si alguna sola sí se entiende.
            val parts = content.map { tok -> resolveRun(listOf(tok), useInternet) }.flatten()
            if (parts.any { it.kind != Term.Kind.UNKNOWN }) return parts
        }
        return listOf(Term(label, Term.Kind.UNKNOWN, exclude = exclude))
    }

    /** Varias etiquetas de una misma frase traducida: cuenta como una condición (todas a la vez se piden por separado). */
    private fun merge(label: String, terms: List<Term>, exclude: Boolean): Term =
        Term(label, Term.Kind.TAG, terms.flatMap { it.tags.toList() }.distinct().toIntArray(), exclude = exclude, online = true)

    /** Qué es [query] según Danbooru: personaje, serie o rasgo. */
    private suspend fun danbooru(query: String, label: String): Term? {
        val hits = online.autocomplete(query) ?: return null
        val wanted = query.split(' ').filter { it.isNotEmpty() }
        val key = query.replace(' ', '_')
        val hit = hits.firstOrNull { h ->
            h.postCount >= MIN_POSTS && h.category in setOf(0, 3, 4) && (
                h.name == key || h.antecedent == key ||
                    (h.type != "tag-autocorrect" && wanted.all { w -> h.words.any { normalize(it) == w } }) ||
                    (h.type == "tag-autocorrect" && h.category == 4)
                )
        } ?: return null
        val local = vocab.indexOf(hit.name)
        return when (hit.category) {
            4 -> if (local >= 0) {
                Term(label, Term.Kind.CHARACTER, intArrayOf(local), online = true)
            } else {
                profileOf(hit.name)?.let { (ids, w) -> Term(label, Term.Kind.TRAITS, profile = ids, weights = w, online = true) }
            }
            3 -> {
                val chars = online.related(hit.name, "character").orEmpty()
                    .mapNotNull { r -> vocab.indexOf(r.name).takeIf { it >= 0 && vocab.isCharacter(it) } }
                    .take(MAX_SERIES)
                if (chars.isEmpty()) null else Term(label, Term.Kind.SERIES, chars.toIntArray(), online = true)
            }
            else -> if (local >= 0) Term(label, kindOf(local), intArrayOf(local), online = true) else null
        }
    }

    /** Rasgos típicos de un personaje según Danbooru, pesados por lo distintivos que son. */
    private suspend fun profileOf(character: String): Pair<IntArray, FloatArray>? {
        val related = online.related(character, "general") ?: return null
        val picked = related.asSequence()
            .filter { it.frequency >= MIN_FREQUENCY }
            .mapNotNull { r ->
                val id = vocab.indexOf(r.name)
                if (id < 0 || vocab.category(id) != TagVocab.GENERAL || r.name in GENERIC) return@mapNotNull null
                // Cuanto más rara la etiqueta en general, más dice del personaje.
                val idf = ln(TOTAL_POSTS / max(vocab.counts[id], 1).toFloat()).coerceAtLeast(0.1f)
                id to r.frequency * idf
            }
            .sortedByDescending { it.second }
            .take(MAX_PROFILE)
            .toList()
        if (picked.size < 3) return null
        val sum = picked.sumOf { it.second.toDouble() }.toFloat()
        return picked.map { it.first }.toIntArray() to picked.map { it.second / sum }.toFloatArray()
    }

    private fun tokenize(query: String): List<Tok> {
        val out = ArrayList<Tok>()
        for (raw in query.trim().split(Regex("\\s+"))) {
            if (raw.isEmpty()) continue
            val exclude = raw.length > 1 && raw.startsWith('-')
            val body = if (exclude) raw.substring(1) else raw
            val norm = normalize(body)
            if (norm.isEmpty()) continue
            // "re:zero" o "blue_hair" se parten en varias palabras; la primera se queda con el texto original.
            // "re:zero" o "blue_hair" se parten en varias palabras; la primera se queda con el texto original.
            norm.split(' ').forEachIndexed { k, w -> out += Tok(w, if (k == 0) body else "", exclude) }
        }
        return out
    }

    companion object {
        private val SPLIT = Regex("[^a-z0-9]+")
        private val MARKS = Regex("\\p{Mn}+")

        /** Minúsculas, sin tildes, y todo lo que no sea letra o número pasa a espacio. */
        fun normalize(text: String): String =
            Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
                .replace(MARKS, "")
                .replace(SPLIT, " ")
                .trim()

        private val COLOR_FILLERS = setOf("de", "color", "colores", "muy", "bien", "en", "tono", "con")
        /** Sustantivos que sin color no dicen nada. */
        private val BARE_NOUNS = setOf("hair", "eyes", "skin", "lips", "background", "nails")
        /** Rasgos tan comunes que no sirven para reconocer a un personaje. */
        private val GENERIC = setOf(
            "1girl", "1boy", "solo", "looking_at_viewer", "smile", "open_mouth", "closed_mouth", "blush",
            "simple_background", "white_background", "multiple_girls", "multiple_boys", "2girls", "holding",
            "breasts", "upper_body", "full_body", "standing", "sitting", "long_sleeves", "short_sleeves",
            "bangs", "hair_between_eyes", "medium_breasts", "large_breasts", "small_breasts", "cowboy_shot",
            "jewelry", "looking_at_another", "parted_lips", "teeth", ":d",
        )
        private const val MIN_POSTS = 50
        private const val MIN_FREQUENCY = 0.25f
        private const val MAX_PROFILE = 12
        private const val MAX_SERIES = 15
        private const val TOTAL_POSTS = 8_000_000f
    }
}

private fun Term.copy(
    label: String = this.label,
    exclude: Boolean = this.exclude,
    profile: IntArray = this.profile,
    weights: FloatArray = this.weights,
    online: Boolean = this.online,
) = Term(label, kind, tags, profile, weights, exclude, online)
