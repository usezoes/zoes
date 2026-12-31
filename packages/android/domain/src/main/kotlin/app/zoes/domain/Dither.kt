package app.zoes.domain

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Port of the iOS app's `Dither`, line for line, so the same parameters give the same pixels. */
data class Dither(
    val scene: Scene,
    /** Tones from light to strong, `0xRRGGBBAA`; null lets the surface show through. */
    val palette: List<Long?>,
    /** Dp per cell. */
    val cell: Float = 3f,
    /** 4 or 8. */
    val bayer: Int = 4,
    /** The fade-out band, as fractions of the height; `reversed` fades upward instead. */
    val fadeFrom: Double = 0.55,
    val fadeTo: Double = 1.0,
    val reversed: Boolean = false,
    val seed: Int = 7,
    val gain: Double = 1.0,
) {
    enum class Scene { FIELD, HORIZON, ORB, GLOW }

    fun columns(width: Float): Int = ceil(width / cell).toInt()

    fun rows(height: Float): Int = ceil(height / cell).toInt()

    fun indices(cols: Int, rows: Int): ByteArray {
        val matrix = matrix(bayer)
        val top = palette.size - 1
        val aspect = rows.toDouble() / cols
        val out = ByteArray(cols * rows)
        for (y in 0 until rows) {
            val w = y.toDouble() / rows
            val mask = mask(w)
            for (x in 0 until cols) {
                val v = clamp(value(x.toDouble() / cols, w, aspect) * gain) * mask
                val t = v * top
                val i = floor(t)
                val index = i.toInt() + if (t - i > matrix[y % bayer][x % bayer]) 1 else 0
                out[y * cols + x] = min(index, top).toByte()
            }
        }
        return out
    }

    /** One `0xAARRGGBB` a cell, not premultiplied. */
    fun pixels(cols: Int, rows: Int): IntArray {
        val argb = IntArray(palette.size) { i ->
            val rgba = palette[i] ?: 0L
            (((rgba and 0xFF) shl 24) or (rgba shr 8)).toInt()
        }
        val indices = indices(cols, rows)
        return IntArray(indices.size) { argb[indices[it].toInt()] }
    }

    private fun mask(w: Double): Double =
        if (reversed) smoothstep(1 - fadeTo, 1 - fadeFrom, w) else 1 - smoothstep(fadeFrom, fadeTo, w)

    private fun value(u: Double, w: Double, a: Double): Double = when (scene) {
        Scene.FIELD ->
            0.78 * gauss(u, w, 0.86, 0.02, 0.46, a) + 0.6 * gauss(u, w, 0.1, -0.06, 0.38, a) + 0.28 * gauss(u, w, 0.45, 0.32, 0.3, a) +
                0.16 * (1 - w) + 0.2 * (noise(u * 6, w * 6 * a, seed) - 0.5)
        Scene.HORIZON -> {
            val sky = 0.42 * (1 - w) + 0.12
            var sun = gauss(u, w, 0.68, 0.34, 0.2, a) * 0.75
            if (hypot(u - 0.68, (w - 0.34) * a) < 0.105) sun = 1.0
            val ridge1 = 0.43 + 0.07 * noise(u * 3.2, 1.0, seed) + 0.03 * noise(u * 11, 2.0, seed)
            val ridge2 = 0.53 + 0.06 * noise(u * 2.4 + 7, 3.0, seed) + 0.025 * noise(u * 14, 4.0, seed)
            when {
                w > ridge2 -> 0.88 - (w - ridge2) * 0.6
                w > ridge1 -> 0.62 + 0.18 * noise(u * 20, w * 20, seed + 3)
                else -> max(sky, sun)
            }
        }
        Scene.ORB -> 0.95 * gauss(u, w, 0.5, 0.36, 0.42, a) + 0.35 * gauss(u, w, 0.5, 0.36, 0.8, a)
        Scene.GLOW -> 1.05 * gauss(u, w, 0.5, 1.02, 0.62, a) + 0.25 * gauss(u, w, 0.5, 1.1, 1.1, a)
    }

    companion object {
        /** The hand-written order-4 matrix differs from the recursive one. */
        private fun matrix(n: Int): Array<DoubleArray> {
            var m = if (n == 4) arrayOf(intArrayOf(0, 8, 2, 10), intArrayOf(12, 4, 14, 6), intArrayOf(3, 11, 1, 9), intArrayOf(15, 7, 13, 5)) else arrayOf(intArrayOf(0))
            var s = m.size
            while (s < n) {
                val last = m
                val half = s
                m = Array(half * 2) { y ->
                    IntArray(half * 2) { x -> last[y % half][x % half] * 4 + QUADRANT[(if (y < half) 0 else 2) + (if (x < half) 0 else 1)] }
                }
                s *= 2
            }
            return Array(n) { y -> DoubleArray(n) { x -> (m[y][x] + 0.5) / (n * n) } }
        }

        private val QUADRANT = intArrayOf(0, 2, 3, 1)

        /** JavaScript's integer hash, its double multiply and `| 0` included, so the noise matches the design's. */
        private fun hash(x: Int, y: Int, s: Int): Double {
            fun int32(d: Double): Int = d.toLong().toInt()
            var h = int32(x * 374_761_393.0 + y * 668_265_263.0 + s * 2_147_483_647.0)
            h = int32((h xor (h ushr 13)) * 1_274_126_177.0)
            return ((h xor (h ushr 16)).toLong() and 0xFFFF_FFFFL) / 4_294_967_295.0
        }

        private fun noise(x: Double, y: Double, s: Int): Double {
            val xi = floor(x)
            val yi = floor(y)
            val xf = x - xi
            val yf = y - yi
            val u = xf * xf * (3 - 2 * xf)
            val v = yf * yf * (3 - 2 * yf)
            val ix = xi.toInt()
            val iy = yi.toInt()
            val a = hash(ix, iy, s)
            val b = hash(ix + 1, iy, s)
            val c = hash(ix, iy + 1, s)
            val d = hash(ix + 1, iy + 1, s)
            return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
        }

        private fun gauss(u: Double, w: Double, cx: Double, cy: Double, r: Double, aspect: Double): Double {
            val dx = u - cx
            val dy = (w - cy) * aspect
            return exp(-(dx * dx + dy * dy) / (r * r))
        }

        private fun smoothstep(a: Double, b: Double, x: Double): Double {
            val t = clamp((x - a) / (b - a))
            return t * t * (3 - 2 * t)
        }

        private fun clamp(v: Double) = v.coerceIn(0.0, 1.0)

        fun home(dark: Boolean) =
            if (dark) Dither(Scene.FIELD, listOf(null, 0x1C1A2AFF, 0x2C2650FF, 0x4A3E92FF, 0xC9845FFF), fadeFrom = 0.42, fadeTo = 0.98, seed = 11, gain = 0.9)
            else Dither(Scene.FIELD, listOf(null, 0xECEAF3FF, 0xDEDAEEFF, 0xCFC8E8FF), fadeFrom = 0.42, fadeTo = 0.98, seed = 11)

        fun onboarding(dark: Boolean) =
            if (dark) Dither(Scene.FIELD, listOf(null, 0x1C1A2AFF, 0x2C2650FF, 0x4A3E92FF, 0xC9845FFF), fadeFrom = 0.45, seed = 5, gain = 0.9)
            else Dither(Scene.FIELD, listOf(null, 0xECEAF3FF, 0xDEDAEEFF, 0xCFC8E8FF, 0xE9C2AAFF), fadeFrom = 0.45, seed = 5)

        fun newSession(provider: String, dark: Boolean) =
            Dither(Scene.HORIZON, listOf<Long?>(null) + tones(provider, dark), fadeFrom = 0.62, seed = 21, gain = if (dark) 1.08 else 0.95)

        fun composerGlow(provider: String, dark: Boolean): Dither {
            val tones = tones(provider, dark)
            return Dither(
                Scene.GLOW, listOf<Long?>(null) + if (dark) tones else tones.take(2), bayer = 8, fadeFrom = 0.0, fadeTo = 0.75, reversed = true, seed = 4,
                gain = if (dark) 1.0 else 0.85,
            )
        }

        val confirm = Dither(Scene.FIELD, listOf(null, 0xECEAF3FF, 0xDEDAEEFF, 0xCFC8E8FF), fadeFrom = 0.4, seed = 7)

        fun ended(fade: Double = 0.4) = Dither(Scene.FIELD, listOf(null, 0xF1ECEAFF, 0xEADCD9FF, 0xE2CBC7FF), fadeFrom = fade, seed = 9)

        val welcome = Dither(Scene.FIELD, listOf(null, 0xECEAF3FF, 0xDEDAEEFF, 0xCFC8E8FF, 0xE9C2AAFF), fadeFrom = 0.45, seed = 5)

        /** Behind the mascot on a notification's icon. */
        val notification = Dither(Scene.FIELD, listOf(0x1B1730FF, 0x2C2650FF, 0x4A3E92FF, 0xE59A6BFF), cell = 2f, fadeFrom = 2.0, fadeTo = 3.0)

        val scanner = Dither(Scene.ORB, listOf(null, 0x1A1A19FF, 0x262624FF, 0x333331FF), bayer = 8, fadeFrom = 2.0, fadeTo = 3.0, seed = 3)

        /** An agent's three tones, light to strong. */
        private fun tones(provider: String, dark: Boolean): List<Long> = when (provider) {
            "claude" -> if (dark) listOf(0x3B2218FF, 0x7A3D24FF, 0xD9714AFF) else listOf(0xF6D9C9FF, 0xEDB396FF, 0xE08A62FF)
            "cursor" -> if (dark) listOf(0x1D1834FF, 0x332B66FF, 0x7F70D6FF) else listOf(0xE2E0F3FF, 0xC2BEEAFF, 0x9893DAFF)
            "opencode" -> if (dark) listOf(0x142A1EFF, 0x1F5236FF, 0x3FB461FF) else listOf(0xD8EDE1FF, 0xA9D6BBFF, 0x6DB98DFF)
            "antigravity" -> if (dark) listOf(0x162036FF, 0x233F78FF, 0x4C7BE0FF) else listOf(0xDFE8F7FF, 0xB9CCF0FF, 0x83A3E6FF)
            "omp" -> if (dark) listOf(0x2C1828FF, 0x55284CFF, 0xA64C90FF) else listOf(0xF1DDEBFF, 0xE2B6D4FF, 0xC97AB0FF)
            else -> if (dark) listOf(0x1E1E1CFF, 0x353532FF, 0x6E6E68FF) else listOf(0xE6E6E2FF, 0xCDCDC8FF, 0xA9A9A3FF)
        }
    }
}
