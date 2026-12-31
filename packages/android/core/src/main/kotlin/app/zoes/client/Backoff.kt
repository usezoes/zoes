package app.zoes.client

import kotlin.random.Random

/** Redial delays: doubling from `first` up to `cap`, each picked in the upper half of its step so many phones don't redial in step. */
class Backoff(private val first: Double = 0.25, private val cap: Double = 8.0) {
    private var step = first

    /** Seconds to wait before the next dial; `random` is in 0..1. */
    fun next(random: Double = Random.nextDouble()): Double {
        val delay = step * (0.5 + 0.5 * random.coerceIn(0.0, 1.0))
        step = minOf(step * 2, cap)
        return delay
    }

    fun reset() {
        step = first
    }
}
