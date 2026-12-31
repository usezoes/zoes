package app.zoes.highlight

import app.zoes.highlight.HighlightKind.ATTRIBUTE
import app.zoes.highlight.HighlightKind.COMMENT
import app.zoes.highlight.HighlightKind.FUNCTION
import app.zoes.highlight.HighlightKind.KEYWORD
import app.zoes.highlight.HighlightKind.NUMBER
import app.zoes.highlight.HighlightKind.PLAIN
import app.zoes.highlight.HighlightKind.PREPROC
import app.zoes.highlight.HighlightKind.PROPERTY
import app.zoes.highlight.HighlightKind.STRING
import app.zoes.highlight.HighlightKind.TITLE
import app.zoes.highlight.HighlightKind.TYPE
import app.zoes.highlight.HighlightKind.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private data class Token(val text: String, val kind: HighlightKind)

private fun tokens(code: String, language: String): List<Token> =
    Highlighter.spans(code, language).map { Token(code.substring(it.start, it.end), it.kind) }

/** Every span of `code` reads as `expected` says, in order; spans not listed may sit between them. */
private fun expectTokens(code: String, language: String, vararg expected: Token) {
    val found = tokens(code, language)
    var at = 0
    for (token in expected) {
        val k = found.subList(at, found.size).indexOf(token)
        if (k < 0) fail("$token not found after $at in $found")
        at += k + 1
    }
}

private fun expectPlain(code: String, language: String, text: String) {
    val found = tokens(code, language)
    assertFalse("$text should be plain in $found", found.any { text in it.text })
}

private fun lines(vararg line: String) = line.joinToString("\n")

private val rustCode = lines(
    "#[derive(Debug, Clone)]",
    "pub struct Point<'a> { x: i32, name: &'a str }",
    "/* outer /* nested */ still comment */",
    "fn main() {",
    "    let s = r#\"raw \"quoted\" string\"#;",
    "    let c = 'x'; let b = b'\\n'; let t = \"multi",
    "line\";",
    "    println!(\"{} {}\", s, c);",
    "    let n = 0xFF_u8 + 1_000 + 2.5e-3;",
    "    // see https://doc.rust-lang.org/std.",
    "    self.items.len();",
    "    MAX_SIZE",
    "}",
)

class HighlightTest {
    @Test
    fun `a path or fence label names its language`() {
        val cases = listOf(
            "sh" to "bash", "shell" to "bash", "zsh" to "bash", "console" to "bash", "Bash" to "bash", "deploy.sh" to "bash",
            "js" to "javascript", "mjs" to "javascript", "cjs" to "javascript", "jsx" to "javascript", "App.jsx" to "javascript",
            "ts" to "typescript", "mts" to "typescript", "cts" to "typescript", "src/index.ts" to "typescript", "tsx" to "tsx", "View.tsx" to "tsx",
            "yml" to "yaml", ".github/workflows/ci.yml" to "yaml", "kt" to "kotlin", "build.gradle.kts" to "kotlin", "md" to "markdown",
            "README.md" to "markdown", "rs" to "rust", "crates/pocket/src/main.rs" to "rust", "py" to "python", "Swift" to "swift",
            "Package.swift" to "swift", "Cargo.toml" to "toml", "Cargo.lock" to "toml", "package.json" to "json", "go" to "go",
            "main.go" to "go", "index.html" to "html", "Main.java" to "java", "style.css" to "css", "Dockerfile" to "dockerfile",
            "Dockerfile.dev" to "dockerfile", "Makefile" to "makefile", "rules.mk" to "makefile", "mermaid" to "text", "notes.txt" to "text",
            "" to "text",
        )
        for ((input, expected) in cases) assertEquals(input, expected, Highlighter.language(input))
    }

    @Test
    fun `an unknown language renders unhighlighted`() {
        assertTrue(Highlighter.spans("let a = 1", "brainfuck").isEmpty())
        assertTrue(Highlighter.spans("", "rust").isEmpty())
    }

    @Test
    fun `the palette is Xcode's default light and dark colours`() {
        val light = mapOf(KEYWORD to 0x9b2393, STRING to 0xc41a16, COMMENT to 0x5d6c79, NUMBER to 0x1c00cf, TYPE to 0x3900a0, TITLE to 0x0b4f79, FUNCTION to 0x0f68a0, PROPERTY to 0x326d74, PREPROC to 0x643820, ATTRIBUTE to 0x815f03, URL to 0x0e0eff)
        val dark = mapOf(KEYWORD to 0xfc5fa3, STRING to 0xfc6a5d, COMMENT to 0x6c7986, NUMBER to 0xd0bf69, TYPE to 0xd0a8ff, TITLE to 0x5dd8ff, FUNCTION to 0x41a1c0, PROPERTY to 0x67b7a4, PREPROC to 0xfd8f3f, ATTRIBUTE to 0xbf8555, URL to 0x5482ff)
        for (kind in HighlightKind.entries.filter { it != PLAIN }) {
            assertEquals(light[kind], SyntaxPalette.rgb(kind, dark = false))
            assertEquals(dark[kind], SyntaxPalette.rgb(kind, dark = true))
        }
        assertEquals(null, SyntaxPalette.rgb(PLAIN, dark = false))
    }

    @Test
    fun `rust reads attributes, lifetimes, raw strings, macros and nested comments`() {
        expectTokens(
            rustCode, "rs",
            Token("#[derive(Debug, Clone)]", ATTRIBUTE), Token("pub", KEYWORD), Token("struct", KEYWORD), Token("Point", TYPE),
            Token("i32", TYPE), Token("str", TYPE), Token("/* outer /* nested */ still comment */", COMMENT), Token("fn", KEYWORD),
            Token("main", FUNCTION), Token("let", KEYWORD), Token("r#\"raw \"quoted\" string\"#", STRING), Token("'x'", STRING),
            Token("b'\\n'", STRING), Token("\"multi\nline\"", STRING), Token("println!", FUNCTION), Token("\"{} {}\"", STRING),
            Token("0xFF_u8", NUMBER), Token("1_000", NUMBER), Token("2.5e-3", NUMBER), Token("// see ", COMMENT),
            Token("https://doc.rust-lang.org/std", URL), Token(".", COMMENT), Token("self", KEYWORD), Token("items", PROPERTY),
            Token("len", FUNCTION), Token("MAX_SIZE", PROPERTY),
        )
        expectPlain(rustCode, "rust", "'a")
    }

    @Test
    fun `a raw identifier and a range aren't strings or properties`() {
        expectPlain("let r#type = 1;", "rust", "type")
        expectPlain("for i in 0..len {}", "rust", "len")
    }

    @Test
    fun `swift reads attributes, directives, interpolation and multi-line and raw strings`() {
        val code = lines(
            "@MainActor",
            "final class Model: ObservableObject {",
            "    #if os(iOS)",
            "    let title = \"Hi \\(name.count + 1) there\"",
            "    #endif",
            "    let raw = #\"a \"b\" \\(c)\"#",
            "    let block = \"\"\"",
            "        line \\(x)",
            "        \"\"\"",
            "    /* a /* b */ c */",
            "    func load(_ id: Int) async throws -> [String] { try await fetch(id) }",
            "}",
        )
        expectTokens(
            code, "swift",
            Token("@MainActor", ATTRIBUTE), Token("final", KEYWORD), Token("class", KEYWORD), Token("Model", TYPE),
            Token("ObservableObject", TYPE), Token("#if", PREPROC), Token("os", FUNCTION), Token("let", KEYWORD),
            Token("\"Hi ", STRING), Token("count", PROPERTY), Token("1", NUMBER), Token(" there\"", STRING), Token("#endif", PREPROC),
            Token("#\"a \"b\" \\(c)\"#", STRING), Token("\"\"\"\n        line ", STRING), Token("\n        \"\"\"", STRING),
            Token("/* a /* b */ c */", COMMENT), Token("func", KEYWORD), Token("load", FUNCTION), Token("Int", TYPE),
            Token("async", KEYWORD), Token("throws", KEYWORD), Token("String", TYPE), Token("try", KEYWORD), Token("await", KEYWORD),
            Token("fetch", FUNCTION),
        )
    }

    @Test
    fun `swift keeps SCREAMING names as types, not constants`() {
        expectTokens("let u = URL.init", "swift", Token("URL", TYPE))
    }

    @Test
    fun `go reads raw strings across lines, runes and builtin types`() {
        val code = lines(
            "package main",
            "",
            "import \"fmt\"",
            "",
            "type Server struct{ Addr string }",
            "",
            "func (s *Server) Start(port int) error {",
            "    q := `select *",
            "from t`",
            "    r := 'x'",
            "    fmt.Println(q, r, 42, nil)",
            "    return http.ErrServerClosed",
            "}",
        )
        expectTokens(
            code, "go",
            Token("package", KEYWORD), Token("import", KEYWORD), Token("\"fmt\"", STRING), Token("type", KEYWORD), Token("Server", TYPE),
            Token("struct", KEYWORD), Token("string", TYPE), Token("func", KEYWORD), Token("Start", FUNCTION), Token("int", TYPE),
            Token("error", TYPE), Token("`select *\nfrom t`", STRING), Token("'x'", STRING), Token("Println", FUNCTION),
            Token("42", NUMBER), Token("nil", KEYWORD), Token("return", KEYWORD), Token("ErrServerClosed", TYPE),
        )
    }

    @Test
    fun `javascript reads template literals with nested code, regexes and object keys`() {
        val code = lines(
            "const re = /ab+c\\/[a-z]/gi;",
            "const total = a / b / c;",
            "const msg = `Hello \${user.name + `!\${n}`} and",
            "more`;",
            "export default { port: 8080, host: \"x\" };",
            "async function load() { return fetch(url) }",
        )
        expectTokens(
            code, "javascript",
            Token("const", KEYWORD), Token("/ab+c\\/[a-z]/gi", STRING), Token("const", KEYWORD), Token("`Hello ", STRING),
            Token("name", PROPERTY), Token("`!", STRING), Token("`", STRING), Token(" and\nmore`", STRING), Token("export", KEYWORD),
            Token("default", KEYWORD), Token("port", PROPERTY), Token("8080", NUMBER), Token("host", PROPERTY), Token("\"x\"", STRING),
            Token("async", KEYWORD), Token("function", KEYWORD), Token("load", FUNCTION), Token("fetch", FUNCTION),
        )
        assertFalse(tokens(code, "js").any { it.text.startsWith("/ b") })
    }

    @Test
    fun `jsx reads tags, components, attributes and embedded code`() {
        val code = lines(
            "const App = () => (",
            "  <div className=\"app\" onClick={() => go(1)}>",
            "    <Header title={`t`} />",
            "    text {count}",
            "  </div>",
            ");",
        )
        expectTokens(
            code, "jsx",
            Token("div", KEYWORD), Token("className", ATTRIBUTE), Token("\"app\"", STRING), Token("onClick", ATTRIBUTE),
            Token("go", FUNCTION), Token("1", NUMBER), Token("Header", TYPE), Token("title", ATTRIBUTE), Token("`t`", STRING),
            Token("div", KEYWORD),
        )
        expectPlain(code, "jsx", "text")
    }

    @Test
    fun `typescript reads types, interfaces, decorators and generics`() {
        val code = lines(
            "@Component({ selector: \"app\" })",
            "export interface User<T> { id: number; tags: string[] }",
            "type Id = string | number;",
            "const xs = new Map<string, User<T>>();",
            "function f<T>(a: T): Promise<void> { return a < b ? x : y }",
        )
        expectTokens(
            code, "ts",
            Token("@Component", ATTRIBUTE), Token("selector", PROPERTY), Token("\"app\"", STRING), Token("export", KEYWORD),
            Token("interface", KEYWORD), Token("User", TYPE), Token("T", TYPE), Token("number", TYPE), Token("string", TYPE),
            Token("type", KEYWORD), Token("Id", TYPE), Token("new", KEYWORD), Token("Map", TYPE), Token("function", KEYWORD),
            Token("f", FUNCTION), Token("Promise", TYPE), Token("void", KEYWORD),
        )
    }

    @Test
    fun `a plain typescript file reads a less-than sign as a comparison, not a tag`() {
        expectPlain("if (a <b) { c }", "typescript", "b")
    }

    @Test
    fun `tsx tells type parameters from elements`() {
        val code = "const f = <T,>(x: T) => <Box value={x} />;\nconst g = <T extends object>(y: T) => y;"
        expectTokens(code, "tsx", Token("T", TYPE), Token("Box", TYPE), Token("value", ATTRIBUTE), Token("T", TYPE), Token("extends", KEYWORD))
    }

    @Test
    fun `python reads decorators, f-strings, triple quotes and prefixes`() {
        val code = lines(
            "@app.route(\"/\")",
            "def index(self, n: int = 3) -> str:",
            "    \"\"\"Docs",
            "    over lines\"\"\"",
            "    path = rb'C:\\x'",
            "    x = f\"{n + 1} items {{literal}}\"",
            "    return None if n @ m else print(x)  # done",
            "class Model(Base):",
            "    pass",
        )
        expectTokens(
            code, "python",
            Token("@app.route", ATTRIBUTE), Token("\"/\"", STRING), Token("def", KEYWORD), Token("index", FUNCTION),
            Token("self", KEYWORD), Token("int", TYPE), Token("3", NUMBER), Token("str", TYPE), Token("\"\"\"Docs\n    over lines\"\"\"", STRING),
            Token("rb'C:\\x'", STRING), Token("f\"", STRING), Token("1", NUMBER), Token(" items {{literal}}\"", STRING),
            Token("return", KEYWORD), Token("None", KEYWORD), Token("print", FUNCTION), Token("# done", COMMENT), Token("class", KEYWORD),
            Token("Model", TYPE), Token("Base", TYPE), Token("pass", KEYWORD),
        )
        expectPlain(code, "python", "@ m")
    }

    @Test
    fun `java reads annotations, text blocks and primitive types`() {
        val code = lines(
            "@Override",
            "public static void main(String[] args) {",
            "    String q = \"\"\"",
            "        SELECT 1",
            "        \"\"\";",
            "    char c = 'a'; long n = 10L;",
            "    System.out.println(q);",
            "}",
        )
        expectTokens(
            code, "java",
            Token("@Override", ATTRIBUTE), Token("public", KEYWORD), Token("static", KEYWORD), Token("void", TYPE), Token("main", FUNCTION),
            Token("String", TYPE), Token("\"\"\"\n        SELECT 1\n        \"\"\"", STRING), Token("char", TYPE), Token("'a'", STRING),
            Token("long", TYPE), Token("10L", NUMBER), Token("System", TYPE), Token("out", PROPERTY), Token("println", FUNCTION),
        )
    }

    @Test
    fun `kotlin reads string templates, raw strings and nested comments`() {
        val code = lines(
            "@JvmStatic",
            "fun greet(name: String): String = \"Hi \$name, \${name.length} chars\"",
            "val raw = \"\"\"",
            "    path: C:\\dir \$home",
            "\"\"\"",
            "/* a /* b */ c */",
            "data class P(val x: Int)",
        )
        expectTokens(
            code, "kotlin",
            Token("@JvmStatic", ATTRIBUTE), Token("fun", KEYWORD), Token("greet", FUNCTION), Token("String", TYPE),
            Token("\"Hi ", STRING), Token(", ", STRING), Token("length", PROPERTY), Token(" chars\"", STRING), Token("val", KEYWORD),
            Token("\"\"\"\n    path: C:\\dir ", STRING), Token("\n\"\"\"", STRING), Token("/* a /* b */ c */", COMMENT),
            Token("data", KEYWORD), Token("class", KEYWORD), Token("P", TYPE), Token("Int", TYPE),
        )
    }

    @Test
    fun `bash reads commands, variables, strings, substitutions and comments`() {
        val code = lines(
            "#!/usr/bin/env bash",
            "set -euo pipefail",
            "NAME=\"world\" ./run.sh --flag \"\$NAME \${HOME}/x\" 'lit \$x' \$(date +%s) # trailing",
            "if [ -f \"\$f\" ]; then echo ok | grep -q o; fi",
            "for x in a b; do printf '%s' \"\$x\"; done",
            "exit 1",
        )
        expectTokens(
            code, "sh",
            Token("#!/usr/bin/env bash", COMMENT), Token("set", FUNCTION), Token("NAME", PROPERTY), Token("\"world\"", STRING),
            Token("./run.sh", FUNCTION), Token("\"", STRING), Token("\$NAME", PROPERTY), Token(" ", STRING), Token("\${HOME}", PROPERTY),
            Token("/x\"", STRING), Token("'lit \$x'", STRING), Token("date", FUNCTION), Token("# trailing", COMMENT), Token("if", KEYWORD),
            Token("\$f", PROPERTY), Token("then", KEYWORD), Token("echo", FUNCTION), Token("grep", FUNCTION),
            Token("fi", KEYWORD), Token("for", KEYWORD), Token("in", KEYWORD), Token("do", KEYWORD), Token("printf", FUNCTION),
            Token("'%s'", STRING), Token("done", KEYWORD), Token("exit", KEYWORD), Token("1", NUMBER),
        )
        expectPlain(code, "bash", "pipefail")
    }

    @Test
    fun `a heredoc's body is a string through its delimiter line`() {
        val code = "cat <<-'EOF' > out.txt\n\techo \$NOT_A_VAR\n\tEOF\necho done"
        expectTokens(code, "bash", Token("cat", FUNCTION), Token("'EOF'", STRING), Token("\techo \$NOT_A_VAR\n\tEOF", STRING), Token("echo", FUNCTION))
    }

    @Test
    fun `a console session reads its commands after the prompt`() {
        expectTokens("\$ npm install\n\$ make app", "console", Token("npm", FUNCTION), Token("make", FUNCTION))
    }

    @Test
    fun `a dockerfile reads instructions and shell commands`() {
        val code = "FROM node:22 AS build\n# deps\nRUN npm ci && npm run build\nENV PORT=3000\nCMD [\"node\", \"server.js\"]"
        expectTokens(
            code, "Dockerfile",
            Token("FROM", KEYWORD), Token("AS", KEYWORD), Token("# deps", COMMENT), Token("RUN", KEYWORD), Token("npm", FUNCTION),
            Token("npm", FUNCTION), Token("ENV", KEYWORD), Token("CMD", KEYWORD), Token("\"node\"", STRING),
        )
    }

    @Test
    fun `a makefile reads targets, variables and recipes`() {
        val code = ".PHONY: app test\nCC ?= clang\nAPP := pocket\n\napp: build\n\t@cargo build --release -p \$(APP)\n# done"
        expectTokens(
            code, "Makefile",
            Token(".PHONY", KEYWORD), Token("CC", PROPERTY), Token("APP", PROPERTY), Token("app", FUNCTION), Token("cargo", FUNCTION),
            Token("\$(APP)", PROPERTY), Token("# done", COMMENT),
        )
    }

    @Test
    fun `html reads tags, attributes, comments and embedded script and style`() {
        val code = lines(
            "<!DOCTYPE html>",
            "<!-- a",
            "comment -->",
            "<div class=\"a\" hidden>Text &amp; more</div>",
            "<script>const x = 1;</script>",
            "<style>.a { color: red; }</style>",
        )
        expectTokens(
            code, "html",
            Token("<!DOCTYPE html>", KEYWORD), Token("<!-- a\ncomment -->", COMMENT), Token("div", KEYWORD), Token("class", ATTRIBUTE),
            Token("\"a\"", STRING), Token("hidden", ATTRIBUTE), Token("div", KEYWORD), Token("script", KEYWORD), Token("const", KEYWORD),
            Token("1", NUMBER), Token("script", KEYWORD), Token("style", KEYWORD), Token(".a", PROPERTY), Token("color", PROPERTY),
            Token("style", KEYWORD),
        )
        expectPlain(code, "html", "Text")
    }

    @Test
    fun `markdown reads headings, code, links and fenced code in its own language`() {
        val code = lines(
            "# Title",
            "Some `code` and a [link](https://x.dev) <https://y.dev>.",
            "",
            "- item",
            "1. first",
            "> quote",
            "",
            "```rust",
            "fn main() {}",
            "```",
        )
        expectTokens(
            code, "md",
            Token("# Title", TITLE), Token("`code`", STRING), Token("https://x.dev", URL), Token("https://y.dev", URL),
            Token("-", KEYWORD), Token("1.", KEYWORD), Token(">", KEYWORD), Token("```rust", STRING), Token("fn", KEYWORD),
            Token("main", FUNCTION), Token("```", STRING),
        )
    }

    @Test
    fun `markdown's unclosed fence highlights to the end`() {
        expectTokens("```python\ndef f(): pass", "markdown", Token("```python", STRING), Token("def", KEYWORD), Token("f", FUNCTION))
    }

    @Test
    fun `json tells keys from strings`() {
        expectTokens(
            "{\"name\": \"x\", \"n\": -1.5e3, \"ok\": true, \"none\": null, \"list\": [\"a\"]} // c", "json",
            Token("\"name\"", PROPERTY), Token("\"x\"", STRING), Token("\"n\"", PROPERTY), Token("-1.5e3", NUMBER), Token("\"ok\"", PROPERTY),
            Token("true", KEYWORD), Token("null", KEYWORD), Token("\"a\"", STRING), Token("// c", COMMENT),
        )
    }

    @Test
    fun `yaml reads keys, scalars, anchors, block scalars and comments`() {
        val code = lines(
            "# config",
            "name: zoes",
            "on:",
            "  push:",
            "    branches: [main, \"release/*\"]",
            "steps:",
            "  - name: Build",
            "    run: |",
            "      make app",
            "      make test",
            "    retries: 3",
            "    enabled: true # yes",
            "  - &anchor key: *ref",
        )
        expectTokens(
            code, "yaml",
            Token("# config", COMMENT), Token("name", PROPERTY), Token("zoes", STRING), Token("on", PROPERTY), Token("push", PROPERTY),
            Token("branches", PROPERTY), Token("main", STRING), Token("\"release/*\"", STRING), Token("steps", PROPERTY), Token("name", PROPERTY),
            Token("Build", STRING), Token("run", PROPERTY), Token("\n      make app\n      make test", STRING), Token("retries", PROPERTY),
            Token("3", NUMBER), Token("enabled", PROPERTY), Token("true", KEYWORD), Token("# yes", COMMENT),
        )
    }

    @Test
    fun `toml reads tables, keys, strings, multi-line strings and values`() {
        val code = lines(
            "[package]",
            "name = \"pocket\" # app",
            "version = \"0.1.13\"",
            "[[bin]]",
            "path = 'src/main.rs'",
            "doc = \"\"\"",
            "many",
            "lines\"\"\"",
            "debug = true",
            "opt-level = 2",
            "deps = { serde = \"1\", tokio.workspace = true }",
        )
        expectTokens(
            code, "toml",
            Token("package", PROPERTY), Token("name", PROPERTY), Token("\"pocket\"", STRING), Token("# app", COMMENT), Token("version", PROPERTY),
            Token("bin", PROPERTY), Token("path", PROPERTY), Token("'src/main.rs'", STRING), Token("doc", PROPERTY),
            Token("\"\"\"\nmany\nlines\"\"\"", STRING), Token("debug", PROPERTY), Token("true", KEYWORD), Token("opt-level", PROPERTY), Token("2", NUMBER),
            Token("serde", PROPERTY), Token("\"1\"", STRING), Token("tokio.workspace", PROPERTY), Token("true", KEYWORD),
        )
    }

    @Test
    fun `css reads selectors, properties, values and at-rules`() {
        val code = lines(
            "/* theme",
            "   colours */",
            "@media (max-width: 600px) {",
            "  .card > a:hover, #main { color: #fff; margin: 0 -2px 1.5em; background: url(img.png) !important; }",
            "  &:focus { outline: none }",
            "}",
        )
        expectTokens(
            code, "css",
            Token("/* theme\n   colours */", COMMENT), Token("@media", KEYWORD), Token("max-width", PROPERTY), Token("600px", NUMBER),
            Token(".card", PROPERTY), Token("a", KEYWORD), Token(":hover", ATTRIBUTE), Token("#main", PROPERTY), Token("color", PROPERTY),
            Token("#fff", NUMBER), Token("margin", PROPERTY), Token("0", NUMBER), Token("-2px", NUMBER), Token("1.5em", NUMBER),
            Token("background", PROPERTY), Token("url", FUNCTION), Token("img.png", STRING), Token("!important", KEYWORD), Token(":focus", ATTRIBUTE),
            Token("outline", PROPERTY),
        )
    }

    @Test
    fun `spans are sorted, apart, inside the text and never split a character, whatever is cut off`() {
        val samples = listOf(
            "rust" to rustCode, "swift" to "let a = \"é😀\\(b)\" // 👍 https://x.dev/é\nlet 变量 = 1", "javascript" to "const s = `\${a`\${b}`}`; /x/.test('😀')",
            "python" to "s = f'{a!r:>{w}}' # 中文", "bash" to "echo \"\$(ls \"\$d\")\" <<EOF\nbody 😀\nEOF\n", "html" to "<p title='é'>😀<script>let x='é'</script>",
            "markdown" to "# 😀\n```js\nlet é = `x`\n```\n", "yaml" to "k: 'é'\n- [a, {b: c}]", "toml" to "a = \"é\"\n[t]", "json" to "{\"é\": [1, \"😀\"]}",
            "css" to "a::after { content: \"😀\" }", "go" to "s := `é`", "java" to "char c = '😀';", "kotlin" to "\"\$é \${x}\"", "tsx" to "<A b={<C/>}>é</A>",
            "typescript" to "let x: Map<string, T> = new Map()", "dockerfile" to "RUN echo é", "makefile" to "a:\n\techo \$(B)", "bash" to "\\😀x; \\é(y)",
        )
        for ((language, sample) in samples) {
            var cut = 0
            while (true) {
                val code = sample.substring(0, cut)
                var last = 0
                for (span in Highlighter.spans(code, language)) {
                    assertTrue("$language $code $span", span.start >= last && span.start < span.end && span.end <= code.length)
                    assertFalse("$language splits a character at $span", code[span.start].isLowSurrogate())
                    if (span.end < code.length) assertFalse("$language splits a character at $span", code[span.end].isLowSurrogate())
                    last = span.end
                }
                if (cut == sample.length) break
                cut = sample.offsetByCodePoints(cut, 1)
            }
        }
    }

    @Test
    fun `non-ASCII text maps spans to UTF-16 offsets`() {
        assertEquals(listOf(Token("let", KEYWORD), Token("\"😀\"", STRING), Token("// x", COMMENT)), tokens("let é = \"😀\"; // x", "rust"))
    }
}
