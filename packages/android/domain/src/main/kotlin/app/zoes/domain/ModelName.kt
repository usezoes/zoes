package app.zoes.domain

/**
 * "claude-haiku-4-5-20251001" reads as "Haiku 4.5", "openai-codex/gpt-5.4" as "GPT 5.4": the id without who serves it, its
 * date or "claude-", numbers joined by a dot. Claude's "[1m]" for its 1M-context window stays as written.
 * DeepSeek Harness's `["provider","model"]` reads as the model. The desktop's `agents::model_name` is the reference:
 * this follows it, never the other way round.
 */
fun modelName(model: String): String {
    val model = jsonModel(model) ?: model
    var id = model.substringAfterLast('/')
    // Hermes writes "provider:model"; Bedrock ends an id in ":0".
    val colon = id.lastIndexOf(':')
    if (colon >= 0 && !isNumber(id.substring(colon + 1))) id = id.substring(colon + 1)
    val window = id.indexOf('[').let { if (it < 0) "" else id.substring(it) }
    id = id.removeSuffix(window)
    // Bedrock leads with where and who, as "us.anthropic."; the dot of a version, as "v3.2", has no two letters after it.
    val dot = id.indices.lastOrNull { id[it] == '.' && isLetter(id.getOrNull(it + 1)) && isLetter(id.getOrNull(it + 2)) }
    if (dot != null) id = id.substring(dot + 1)
    val name = StringBuilder()
    var afterNumber = false
    for (word in id.removePrefix("claude-").split('-')) {
        val number = isNumber(word)
        if (word.isEmpty() || (word.length >= 8 && number)) continue
        if (name.isNotEmpty()) name.append(if (afterNumber && number) '.' else ' ')
        // A word without a vowel is initials, as "gpt".
        name.append(if (word.any { it in "aeiouy" }) word.replaceFirstChar { it.uppercaseChar() } else word.uppercase())
        afterNumber = number
    }
    return name.append(window).toString()
}

private fun isNumber(word: String) = word.isNotEmpty() && word.all { it in '0'..'9' }

private fun isLetter(c: Char?) = c != null && (c in 'a'..'z' || c in 'A'..'Z')

/** The model inside DeepSeek Harness's `["provider","model"]`, when `raw` is exactly that pair. */
private fun jsonModel(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.length < 2 || trimmed.first() != '[' || trimmed.last() != ']') return null
    val (_, rest) = quoted(trimmed.substring(1, trimmed.lastIndex).trim()) ?: return null
    val afterComma = rest.trimStart()
    if (!afterComma.startsWith(",")) return null
    val (model, tail) = quoted(afterComma.substring(1).trimStart()) ?: return null
    return if (tail.trim().isEmpty()) model else null
}

/** One double-quoted string and what follows it. A backslash means this is not a plain model id. */
private fun quoted(text: String): Pair<String, String>? {
    if (!text.startsWith("\"")) return null
    val end = text.indexOf('"', 1)
    if (end < 0 || text.substring(1, end).contains('\\')) return null
    return text.substring(1, end) to text.substring(end + 1)
}
