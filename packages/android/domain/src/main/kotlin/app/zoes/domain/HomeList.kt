package app.zoes.domain

object HomeList {
    /** Mirrors `project::scratch::made`: a folder directly in `<home>/{.anywhere,.zoes}/sessions`. */
    fun isScratch(path: String): Boolean {
        val slash = path.lastIndexOf('/')
        if (slash < 0 || slash == path.lastIndex) return false
        val parent = path.substring(0, slash)
        return listOf(".anywhere", ".zoes").any { parent.endsWith("/$it/sessions") }
    }
}
