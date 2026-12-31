package app.zoes.domain

import kotlin.math.floor
import kotlin.math.roundToInt

/** The effort slider's colours: each level has its own by name, and one the scale doesn't name takes the colour of its place. */
object EffortScale {
    private val SCALE = listOf(
        setOf("low", "minimal", "default") to 0x70859C, setOf("medium") to 0x6E9CD7, setOf("high") to 0x8497F4,
        setOf("extra high", "xhigh", "very high") to 0xA294EF, setOf("max", "maximum") to 0xBB9FEB,
    )

    /** 0xRRGGBB at `position` between levels, 0 being the first. */
    fun color(position: Float, levels: List<String>): Int {
        if (levels.isEmpty()) return SCALE[0].second
        val low = floor(position).toInt().coerceIn(levels.indices)
        val high = (low + 1).coerceAtMost(levels.lastIndex)
        return mix(level(levels[low], low, levels.size), level(levels[high], high, levels.size), position - low)
    }

    fun lighter(rgb: Int): Int = mix(rgb, 0xFFFFFF, 0.17f)

    private fun level(name: String, index: Int, count: Int): Int {
        SCALE.firstOrNull { name.lowercase() in it.first }?.let { return it.second }
        val place = if (count > 1) index.toFloat() / (count - 1) else 0f
        return SCALE[(place * (SCALE.size - 1)).roundToInt()].second
    }

    private fun mix(a: Int, b: Int, t: Float): Int = listOf(16, 8, 0).fold(0) { out, shift ->
        val x = a shr shift and 0xFF
        val y = b shr shift and 0xFF
        out or ((x + (y - x) * t).roundToInt() shl shift)
    }
}
