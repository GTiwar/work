package com.example.asrvalidation

class CtcDecoder(private val blankId: Int) {
    private val tokenIds = mutableListOf<Int>()
    private var previous: Int? = null

    fun step(probs: FloatArray): List<Int> {
        var best = 0
        var bestValue = Float.NEGATIVE_INFINITY
        for (i in probs.indices) {
            if (probs[i] > bestValue) {
                bestValue = probs[i]
                best = i
            }
        }
        return stepIndex(best)
    }

    fun stepIndex(tokenId: Int): List<Int> {
        if (tokenId != blankId && tokenId != previous) {
            tokenIds.add(tokenId)
        }
        previous = tokenId
        return tokenIds.toList()
    }

    fun text(vocab: List<String>): String {
        return tokenIds.joinToString("") { vocab.getOrNull(it) ?: "<$it>" }
    }

    fun reset() {
        tokenIds.clear()
        previous = null
    }

    fun size(): Int = tokenIds.size
}
