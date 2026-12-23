package br.controle.ir

/** Um código é texto: "PROTO endereço comando" (hex) ou "RAW freq t1 t2 ..." (µs). */
object Ir {
    fun encode(code: String): Pair<Int, IntArray> {
        val p = code.trim().split(Regex("[\\s,]+"))
        val proto = p[0].uppercase()
        if (proto == "RAW") return p[1].toInt() to p.drop(2).map { it.toInt() }.toIntArray()
        val a = p[1].toInt(16); val c = p[2].toInt(16)
        return when (proto) {
            "NEC" -> 38000 to distance(9000, 4500, a or ((a xor 255) shl 8) or (c shl 16) or ((c xor 255) shl 24))
            "NECEXT" -> 38000 to distance(9000, 4500, a or (c shl 16))
            "SAMSUNG32" -> 38000 to distance(4500, 4500, a or (a shl 8) or (c shl 16) or ((c xor 255) shl 24))
            "SIRC" -> sony(a, c, 5)
            "SIRC15" -> sony(a, c, 8)
            "SIRC20" -> sony(a, c, 13)
            "RC5", "RC5X" -> 36000 to rc5(a, c)
            else -> error("Protocolo $proto não suportado")
        }
    }
    private fun distance(hm: Int, hs: Int, data: Int): IntArray {
        val o = mutableListOf(hm, hs)
        for (i in 0 until 32) { o += 560; o += if ((data ushr i) and 1 == 1) 1690 else 560 }
        o += 560
        return o.toIntArray()
    }
    private fun sony(a: Int, c: Int, bits: Int): Pair<Int, IntArray> {
        val data = c or (a shl 7)
        val f = mutableListOf(2400, 600)
        for (i in 0 until 7 + bits) { f += if ((data shr i) and 1 == 1) 1200 else 600; f += 600 }
        val gap = 45000 - f.sum() + f.last()
        f[f.lastIndex] = gap
        return 40000 to (f + f + f).toIntArray()
    }
    private fun rc5(a: Int, c: Int): IntArray {
        val bits = mutableListOf(1, if (c and 64 == 0) 1 else 0, 0)
        for (i in 4 downTo 0) bits += (a shr i) and 1
        for (i in 5 downTo 0) bits += (c shr i) and 1
        val half = bits.flatMap { if (it == 1) listOf(false, true) else listOf(true, false) }.drop(1)
        val o = mutableListOf<Int>(); var last: Boolean? = null
        for (mark in half) { if (mark == last) o[o.lastIndex] += 889 else o += 889; last = mark }
        return o.toIntArray()
    }
    /** Lê arquivos .ir do Flipper Zero. Devolve nome -> código. */
    fun parseFlipper(text: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        for (block in text.split(Regex("(?m)^#.*$|(?=^name:)"))) {
            val m = block.lines().filter { ':' in it }
                .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
            val name = m["name"] ?: continue
            fun le(s: String) = s.split(" ").reversed().joinToString("").toLong(16).toString(16)
            val code = if (m["type"] == "raw") "RAW ${m["frequency"]} ${m["data"]}"
                else "${m["protocol"]} ${le(m["address"] ?: continue)} ${le(m["command"] ?: continue)}"
            if (runCatching { encode(code) }.isSuccess) out[name] = code
        }
        return out
    }
}
