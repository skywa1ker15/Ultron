package com.ultron.capture.core.search

import com.ultron.capture.core.text.Stemmer
import com.ultron.capture.core.text.Tokenizer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Offline "meaning" layer: groups of words that refer to the same concept, so that
 * "my laptop graphics card" can find a note that only says "RTX 2050".
 */
object ConceptExpander {

    private class Concept(val id: String, val words: Set<String>, val phrases: Set<String>, val patterns: List<Regex>)

    private fun concept(id: String, members: String, vararg patterns: String): Concept {
        val all = members.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return Concept(
            id,
            all.filter { ' ' !in it }.map(Stemmer::stem).toSet(),
            all.filter { ' ' in it }.toSet(),
            patterns.map { Regex("^$it$") },
        )
    }

    private val concepts = listOf(
        concept("gpu", "gpu,gpus,graphics,graphic card,graphics card,video card,vram,cuda,rtx,gtx,geforce,radeon,nvidia,quadro,arc", "rtx-?\\d{3,4}\\w*", "gtx-?\\d{3,4}\\w*", "rx-?\\d{3,4}\\w*"),
        concept("cpu", "cpu,processor,ryzen,threadripper,xeon,cores,core i5,core i7,core i9", "i[3579]-?\\d{3,5}\\w*", "m[1-4](?:pro|max)?"),
        concept("computer", "laptop,notebook,computer,pc,desktop,macbook,thinkpad,rig,workstation,chromebook"),
        concept("phone", "phone,smartphone,iphone,pixel,galaxy,mobile,handset"),
        concept("ram", "ram,memory,ddr4,ddr5,dimm,sodimm"),
        concept("storage", "ssd,hdd,nvme,storage,disk,drive,harddrive,hard drive"),
        concept("network", "wifi,wi-fi,router,network,internet,ethernet,modem,broadband,mesh,lan"),
        concept("llm", "llm,llms,gpt,chatgpt,claude,gemini,llama,mistral,qwen,deepseek,ollama,phi,gemma,language model,large language model,chatbot,lm studio,gguf", "gpt-?\\d\\w*", "llama-?\\d\\w*"),
        concept("ai", "ai,artificial intelligence,machine learning,ml,neural,deep learning,model training"),
        concept("python", "python,pip,pandas,numpy,django,flask,pytorch,venv,py", "python\\d(?:\\.\\d+)?"),
        concept("javascript", "javascript,js,typescript,ts,node,nodejs,npm,react,deno"),
        concept("money", "money,finance,budget,cash,spend,spending,cost,price,savings,expense,expenses,afford,dollar,dollars"),
        concept("investing", "invest,investing,investment,stock,stocks,shares,etf,portfolio,dividend,crypto,bitcoin,ethereum"),
        concept("health", "health,fitness,exercise,workout,gym,running,diet,nutrition,weight,sleep"),
        concept("car", "car,vehicle,auto,engine,tyre,tire,mechanic,rego,registration"),
        concept("security", "password,passwords,security,2fa,mfa,encryption,hack,hacked,malware,phishing,breach"),
        concept("meeting", "meeting,meetings,standup,agenda,minutes,sync,catch-up,catchup"),
        concept("reading", "book,books,novel,author,reading,read,chapter"),
        concept("learning", "learn,learning,study,studying,course,tutorial,lesson,lecture,class"),
        concept("travel", "travel,trip,flight,flights,holiday,vacation,hotel,airbnb,itinerary"),
        concept("food", "food,recipe,recipes,cook,cooking,meal,dinner,lunch,breakfast"),
        concept("career", "job,career,employer,interview,resume,cv,salary,promotion,hiring"),
        concept("home", "house,home,apartment,flat,rent,mortgage,landlord,lease"),
        concept("code", "code,coding,programming,program,script,function,bug,debug,compile,repository,repo,git"),
        concept("android", "android,apk,kotlin,jetpack,compose,gradle,play store"),
        concept("server", "server,servers,vps,hosting,self-hosted,selfhosted,docker,container,homelab,nas"),
    )

    private fun matchingConcepts(stemmedTerms: Collection<String>, rawText: String? = null): List<Concept> {
        val lower = rawText?.lowercase()
        return concepts.filter { c ->
            stemmedTerms.any { t -> t in c.words || c.patterns.any { p -> p.matches(t) } } ||
                (lower != null && c.phrases.any { lower.contains(it) })
        }
    }

    /** Ids of concepts mentioned in [terms] (stemmed or raw tokens). */
    fun conceptIds(terms: Collection<String>, rawText: String? = null): Set<String> =
        matchingConcepts(terms.map(Stemmer::stem) + terms, rawText).map { it.id }.toSet()

    /** All member words of concepts touched by [terms]; used for keyword-profile matching. */
    fun conceptsFor(terms: Collection<String>): Set<String> =
        matchingConcepts(terms.map(Stemmer::stem) + terms).flatMap { it.words }.toSet()

    /** Extra query terms with weights, excluding the original terms. */
    fun expand(terms: Collection<String>, rawText: String? = null): Map<String, Double> {
        val original = terms.toSet()
        val out = mutableMapOf<String, Double>()
        matchingConcepts(terms, rawText).forEach { c -> c.words.filter { it !in original }.forEach { out[it] = 0.45 } }
        return out
    }
}

/** Deterministic hashed embedding (no model download, no network). */
object LocalEmbedder {
    const val MODEL_ID = "local-hash-v1"
    const val DIM = 384

    fun embed(text: String): FloatArray {
        val v = FloatArray(DIM)
        val terms = Tokenizer.terms(text)
        if (terms.isEmpty()) return v
        val counts = terms.groupingBy { it }.eachCount()
        for ((t, c) in counts) {
            val w = 1.0f + kotlin.math.ln(c.toFloat())
            add(v, "w:$t", w)
            if (t.length >= 5) t.windowed(4).forEach { add(v, "g:$it", 0.15f * w) }
        }
        for (id in ConceptExpander.conceptIds(counts.keys, text)) add(v, "c:$id", 2.2f)
        return Vectors.normalize(v)
    }

    private fun add(v: FloatArray, feature: String, weight: Float) {
        val h = feature.hashCode()
        val idx = Math.floorMod(h, DIM)
        val sign = if ((h ushr 16) and 1 == 0) 1f else -1f
        v[idx] += sign * weight
    }
}

object Vectors {
    fun normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x * x
        val n = sqrt(sum).toFloat()
        if (n == 0f) return v
        for (i in v.indices) v[i] /= n
        return v
    }

    fun cosine(a: FloatArray?, b: FloatArray?): Float {
        if (a == null || b == null || a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    fun toBytes(v: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        v.forEach { buf.putFloat(it) }
        return buf.array()
    }

    fun fromBytes(bytes: ByteArray?): FloatArray? {
        if (bytes == null || bytes.isEmpty() || bytes.size % 4 != 0) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buf.getFloat() }
    }
}
