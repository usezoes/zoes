package app.zoes.highlight

/** A token's class, mapped to the desktop's Xcode palette. */
enum class HighlightKind { PLAIN, KEYWORD, STRING, COMMENT, NUMBER, TYPE, TITLE, FUNCTION, PROPERTY, PREPROC, ATTRIBUTE, URL }

/** A coloured run from [start] until [end], in UTF-16 offsets of the highlighted text. */
data class HighlightSpan(val start: Int, val end: Int, val kind: HighlightKind)

object Highlighter {
    /**
     * Spans of [code] in [language] (a protocol.md language id or a fence label), sorted, non-overlapping.
     * Pure and thread-safe; call it off the main thread.
     */
    fun spans(code: String, language: String): List<HighlightSpan> {
        val lang = Language.of(language(language))
        if (lang == Language.TEXT || code.isEmpty()) return emptyList()
        val lexer = Lexer(code)
        lexer.lex(lang)
        return lexer.out
    }

    /** The language id for a file path or fence label ("sh" → "bash"), "text" when unknown. */
    fun language(name: String): String {
        val file = (name.split('/').lastOrNull { it.isNotEmpty() } ?: name).lowercase()
        (names[file] ?: labels[file])?.let { return it }
        if (file.startsWith("dockerfile") || file.endsWith(".dockerfile") || file.startsWith("containerfile")) return "dockerfile"
        val dot = file.lastIndexOf('.')
        if (dot >= 0) labels[file.substring(dot + 1)]?.let { return it }
        return "text"
    }

    /** Whole file names whose language their extension doesn't tell. */
    private val names = mapOf(
        "makefile" to "makefile", "gnumakefile" to "makefile", "justfile" to "makefile",
        ".bashrc" to "bash", ".bash_profile" to "bash", ".zshrc" to "bash", ".zprofile" to "bash", ".profile" to "bash", ".envrc" to "bash",
        ".env" to "bash", "pkgbuild" to "bash", "cargo.lock" to "toml", "pipfile" to "toml", ".babelrc" to "json", ".eslintrc" to "json",
        ".prettierrc" to "json", "package.json" to "json", "tsconfig.json" to "json", "podfile" to "text", "gemfile" to "text",
    )

    /** Fence labels and file extensions. */
    private val labels = mapOf(
        "bash" to "bash", "sh" to "bash", "shell" to "bash", "zsh" to "bash", "console" to "bash", "shellsession" to "bash", "sh-session" to "bash",
        "terminal" to "bash", "ksh" to "bash", "command" to "bash", "fish" to "bash",
        "css" to "css", "scss" to "css", "less" to "css", "pcss" to "css", "postcss" to "css",
        "go" to "go", "golang" to "go",
        "html" to "html", "htm" to "html", "xhtml" to "html", "xml" to "html", "svg" to "html", "plist" to "html", "vue" to "html", "svelte" to "html",
        "java" to "java",
        "javascript" to "javascript", "js" to "javascript", "mjs" to "javascript", "cjs" to "javascript", "jsx" to "javascript", "node" to "javascript",
        "kotlin" to "kotlin", "kt" to "kotlin", "kts" to "kotlin",
        "markdown" to "markdown", "md" to "markdown", "mdx" to "markdown", "mkd" to "markdown",
        "python" to "python", "py" to "python", "py3" to "python", "python3" to "python", "pyi" to "python", "pyw" to "python", "gyp" to "python",
        "rust" to "rust", "rs" to "rust",
        "swift" to "swift",
        "toml" to "toml",
        "tsx" to "tsx",
        "typescript" to "typescript", "ts" to "typescript", "mts" to "typescript", "cts" to "typescript",
        "yaml" to "yaml", "yml" to "yaml",
        "json" to "json", "jsonc" to "json", "json5" to "json", "geojson" to "json", "jsonl" to "json", "webmanifest" to "json",
        "dockerfile" to "dockerfile", "docker" to "dockerfile", "containerfile" to "dockerfile",
        "makefile" to "makefile", "make" to "makefile", "mk" to "makefile", "mak" to "makefile",
    )
}

/** The languages with a lexer. */
internal enum class Language {
    BASH, DOCKERFILE, MAKEFILE, CSS, GO, HTML, JAVA, JAVASCRIPT, KOTLIN, MARKDOWN, PYTHON, RUST, SWIFT, TOML, TSX, TYPESCRIPT, YAML, JSON, TEXT;

    companion object {
        private val byId = entries.associateBy { it.name.lowercase() }

        fun of(id: String): Language = byId[id] ?: TEXT
    }
}

internal fun Lexer.lex(language: Language) {
    when (language) {
        Language.BASH -> shell(ShellFlavor.BASH)
        Language.DOCKERFILE -> shell(ShellFlavor.DOCKERFILE)
        Language.MAKEFILE -> shell(ShellFlavor.MAKEFILE)
        Language.CSS -> css()
        Language.HTML -> html()
        Language.MARKDOWN -> markdown()
        Language.TOML -> toml()
        Language.YAML -> yaml()
        Language.JSON -> json()
        Language.GO -> clike(Specs.go)
        Language.JAVA -> clike(Specs.java)
        Language.JAVASCRIPT -> clike(Specs.javascript)
        Language.KOTLIN -> clike(Specs.kotlin)
        Language.PYTHON -> clike(Specs.python)
        Language.RUST -> clike(Specs.rust)
        Language.SWIFT -> clike(Specs.swift)
        Language.TSX -> clike(Specs.tsx)
        Language.TYPESCRIPT -> clike(Specs.typescript)
        Language.TEXT -> {}
    }
}

internal object Specs {
    val rust = CSpec(
        keywords = Words("as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod move mut pub ref return self Self static struct super trait true type unsafe use where while union macro_rules yield"),
        types = Words("i8 i16 i32 i64 i128 isize u8 u16 u32 u64 u128 usize f32 f64 bool char str"),
        functionDecl = Words("fn"), typeDecl = Words("struct enum trait type union"),
        strings = CSpec.Strings.RUST, nestedComments = true, hashAttributes = true, macros = true,
    )

    val swift = CSpec(
        keywords = Words("associatedtype class deinit enum extension fileprivate func import init inout internal let open operator private precedencegroup protocol public rethrows static struct subscript typealias var break case catch continue default defer do else fallthrough for guard if in repeat return throw throws switch where while as false is nil self Self super true try async await actor some any nonisolated isolated consuming borrowing sending mutating nonmutating override required convenience final lazy weak unowned indirect willSet didSet"),
        functionDecl = Words("func"), typeDecl = Words("class struct enum protocol extension actor typealias associatedtype"),
        strings = CSpec.Strings.SWIFT, nestedComments = true, annotations = true, hashDirectives = true, screamingConstants = false,
    )

    val go = CSpec(
        keywords = Words("break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var true false nil iota"),
        types = Words("bool byte complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint uint8 uint16 uint32 uint64 uintptr any comparable"),
        functionDecl = Words("func"), typeDecl = Words("type"),
        strings = CSpec.Strings.GO, screamingConstants = false,
    )

    val java = CSpec(
        keywords = Words("abstract assert break case catch class const continue default do else enum extends final finally for goto if implements import instanceof interface native new package private protected public return static strictfp super switch synchronized this throw throws transient try volatile while var record sealed permits yield true false null"),
        types = Words("boolean byte char double float int long short void"),
        typeDecl = Words("class interface enum record"),
        strings = CSpec.Strings.JAVA, annotations = true,
    )

    val kotlin = CSpec(
        keywords = Words("as break class continue do else false for fun if in interface is null object package return super this throw true try typealias typeof val var when while by catch constructor finally import init where actual abstract annotation companion const crossinline data enum expect external final infix inline inner internal lateinit noinline open operator out override private protected public reified sealed suspend tailrec vararg"),
        functionDecl = Words("fun"), typeDecl = Words("class interface object typealias"),
        strings = CSpec.Strings.KOTLIN, nestedComments = true, annotations = true,
    )

    val python = CSpec(
        keywords = Words("False None True and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield match case self cls"),
        types = Words("int float str bool bytes list dict set tuple object type complex frozenset bytearray"),
        functionDecl = Words("def"), typeDecl = Words("class"),
        strings = CSpec.Strings.PYTHON, slashComments = false, hashComments = true, annotations = true,
    )

    private const val JS_KEYWORDS = "async await break case catch class const continue debugger default delete do else export extends finally for from function get if import in instanceof let new of return set static super switch this throw try typeof var void while with yield true false null undefined as"
    private const val TS_KEYWORDS = "$JS_KEYWORDS abstract declare enum implements interface keyof namespace private protected public readonly type infer is satisfies override asserts module unique accessor"

    val javascript = CSpec(
        keywords = Words(JS_KEYWORDS),
        functionDecl = Words("function"), typeDecl = Words("class"),
        strings = CSpec.Strings.JS, regex = true, jsx = true, objectKeys = true,
    )

    val typescript = CSpec(
        keywords = Words(TS_KEYWORDS),
        types = Words("string number boolean any unknown never void object bigint symbol"),
        functionDecl = Words("function"), typeDecl = Words("class interface type enum namespace"),
        strings = CSpec.Strings.JS, annotations = true, regex = true, objectKeys = true,
    )

    val tsx = typescript.copy(jsx = true)
}

/**
 * sRGB colour as 0xRRGGBB: Xcode's default syntax colours, as the desktop's code blocks use whatever the chosen theme
 * (`packages/desktop/crates/theme/src/theme.rs markdown_highlight_theme`). null means the text's own colour.
 */
object SyntaxPalette {
    fun rgb(kind: HighlightKind, dark: Boolean): Int? = when (kind) {
        HighlightKind.PLAIN -> null
        HighlightKind.KEYWORD -> if (dark) 0xfc5fa3 else 0x9b2393
        HighlightKind.STRING -> if (dark) 0xfc6a5d else 0xc41a16
        HighlightKind.COMMENT -> if (dark) 0x6c7986 else 0x5d6c79
        HighlightKind.NUMBER -> if (dark) 0xd0bf69 else 0x1c00cf
        HighlightKind.TYPE -> if (dark) 0xd0a8ff else 0x3900a0
        HighlightKind.TITLE -> if (dark) 0x5dd8ff else 0x0b4f79
        HighlightKind.FUNCTION -> if (dark) 0x41a1c0 else 0x0f68a0
        HighlightKind.PROPERTY -> if (dark) 0x67b7a4 else 0x326d74
        HighlightKind.PREPROC -> if (dark) 0xfd8f3f else 0x643820
        HighlightKind.ATTRIBUTE -> if (dark) 0xbf8555 else 0x815f03
        HighlightKind.URL -> if (dark) 0x5482ff else 0x0e0eff
    }
}
