package app.zoes.domain

/** A GitHub pull request, as a URL names it. */
data class PrLink(val owner: String, val repo: String, val number: Int) {
    /** GitHub names are case-insensitive. */
    fun same(other: PrLink): Boolean = number == other.number && owner.equals(other.owner, ignoreCase = true) && repo.equals(other.repo, ignoreCase = true)

    companion object {
        private val URL = Regex("https?://(?:www\\.)?[gG][iI][tT][hH][uU][bB]\\.[cC][oO][mM]/([^/#?]+)/([^/#?]+)/pull/([0-9]+)(?:[/#?].*)?")

        /** The PR a github.com URL points at, whatever follows its number. */
        fun of(url: String): PrLink? {
            val (owner, repo, number) = URL.matchEntire(url)?.destructured ?: return null
            return PrLink(owner, repo, number.toIntOrNull() ?: return null)
        }
    }
}
