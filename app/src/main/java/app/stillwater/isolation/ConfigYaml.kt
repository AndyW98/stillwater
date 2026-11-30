package app.stillwater.isolation

/**
 * The small part of YAML that model training configs use, read the way PyYAML's `FullLoader` reads it:
 * block mappings and sequences by indentation (a sequence may sit at its key's indentation), flow
 * sequences (`[a, b]`, also over several lines), comments, quoted strings, and PyYAML's (YAML 1.1) plain
 * scalars: bools (`true`, `False`, `yes`, `off`, …), `null`/`~`, ints, floats (need a `.`). Tags such as
 * `!!python/tuple` are ignored, so a tuple reads as a list. Anything else is a [ConfigYamlException].
 *
 * Values: `Map<String, Any?>` (insertion order), `List<Any?>`, `String`, `Long`, `Double`, `Boolean`, `null`.
 */
internal object ConfigYaml {

    fun parse(text: String): Map<String, Any?> {
        val lines = logicalLines(text)
        if (lines.isEmpty()) return emptyMap()
        val parser = Parser(lines)
        val root = parser.block(lines[0].indent)
        if (parser.pos != lines.size) fail(lines[parser.pos], "unexpected indentation")
        @Suppress("UNCHECKED_CAST")
        return root as? Map<String, Any?> ?: fail(lines[0], "the top level is not a mapping")
    }

    private class Line(val number: Int, val indent: Int, val text: String)

    private fun fail(line: Line, message: String): Nothing =
        throw ConfigYamlException("line ${line.number}: $message")

    /** Non-blank lines without comments; a flow sequence spread over lines is joined into one. */
    private fun logicalLines(text: String): List<Line> {
        val out = ArrayList<Line>()
        var pending: Line? = null  // the start of a flow sequence still open
        for ((index, raw) in text.lines().withIndex()) {
            if ('\t' in raw.takeWhile { it == ' ' || it == '\t' }) {
                throw ConfigYamlException("line ${index + 1}: tabs are not allowed for indentation")
            }
            val content = stripComment(raw).trimEnd()
            if (content.isBlank()) continue
            val open = pending
            val line = if (open != null) {
                Line(open.number, open.indent, open.text + " " + content.trim())
            } else {
                Line(index + 1, content.length - content.trimStart().length, content.trim())
            }
            if (bracketDepth(line.text) > 0) {
                pending = line
            } else {
                out += line
                pending = null
            }
        }
        pending?.let { fail(it, "unclosed '['") }
        return out
    }

    /** Drops a `#` comment (at the line start or after a space, outside quotes). */
    private fun stripComment(line: String): String {
        var quote: Char? = null
        for (i in line.indices) {
            val c = line[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '#' && (i == 0 || line[i - 1] == ' ') -> return line.substring(0, i)
            }
        }
        return line
    }

    private fun bracketDepth(text: String): Int {
        var depth = 0
        var quote: Char? = null
        for (c in text) {
            when {
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '[' || c == '{' -> depth++
                c == ']' || c == '}' -> depth--
            }
        }
        return depth
    }

    private class Parser(val lines: List<Line>) {
        var pos = 0

        fun block(indent: Int): Any? {
            val first = lines[pos]
            return if (isItem(first.text)) sequence(indent) else mapping(indent)
        }

        private fun isItem(text: String) = text == "-" || text.startsWith("- ")

        private fun mapping(indent: Int): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            while (pos < lines.size) {
                val line = lines[pos]
                if (line.indent < indent) break
                if (line.indent > indent) fail(line, "unexpected indentation")
                if (isItem(line.text)) break
                val (key, rest) = splitKey(line)
                pos++
                map[key] = value(rest, indent, line)
            }
            return map
        }

        private fun sequence(indent: Int): List<Any?> {
            val list = ArrayList<Any?>()
            while (pos < lines.size) {
                val line = lines[pos]
                if (line.indent != indent || !isItem(line.text)) {
                    if (line.indent > indent) fail(line, "unexpected indentation")
                    break
                }
                pos++
                val rest = line.text.removePrefix("-").trim()
                if (rest.isNotEmpty() && looksLikeKey(rest)) fail(line, "mappings inside sequences are not supported")
                list += value(rest, indent, line)
            }
            return list
        }

        /** The value after `key:` or `-`: inline, or the block on the following lines. */
        private fun value(inline: String, indent: Int, line: Line): Any? {
            val rest = stripTag(inline)
            if (rest.isNotEmpty()) return scalarOrFlow(rest, line)
            if (pos < lines.size) {
                val next = lines[pos]
                if (next.indent > indent) return block(next.indent)
                // A block sequence may sit at its key's own indentation.
                if (next.indent == indent && isItem(next.text) && !isItem(line.text)) return sequence(indent)
            }
            return null
        }

        private fun looksLikeKey(text: String) = !text.startsWith("[") && !text.startsWith("'") &&
            !text.startsWith("\"") && (text.contains(": ") || text.endsWith(":"))

        private fun splitKey(line: Line): Pair<String, String> {
            val text = line.text
            val colon = if (text.startsWith("'") || text.startsWith("\"")) {
                val close = text.indexOf(text[0], 1)
                if (close < 0) fail(line, "unclosed quote")
                text.indexOf(':', close)
            } else {
                text.indexOf(": ").takeIf { it >= 0 } ?: if (text.endsWith(":")) text.length - 1 else -1
            }
            if (colon <= 0) fail(line, "expected 'key: value'")
            val key = unquote(text.substring(0, colon).trim())
            return key to text.substring(colon + 1).trim()
        }

        private fun stripTag(text: String): String {
            if (!text.startsWith("!")) return text
            val space = text.indexOf(' ')
            return if (space < 0) "" else text.substring(space + 1).trim()
        }

        private fun scalarOrFlow(text: String, line: Line): Any? {
            if (text.startsWith("{")) fail(line, "flow mappings are not supported")
            if (!text.startsWith("[")) return scalar(text, line)
            if (!text.endsWith("]")) fail(line, "unexpected text after ']'")
            val inner = text.substring(1, text.length - 1).trim()
            if (inner.isEmpty()) return emptyList<Any?>()
            val items = ArrayList<String>()
            var depth = 0
            var quote: Char? = null
            val current = StringBuilder()
            for (c in inner) {
                when {
                    quote != null -> { if (c == quote) quote = null; current.append(c) }
                    c == '\'' || c == '"' -> { quote = c; current.append(c) }
                    c == '[' -> { depth++; current.append(c) }
                    c == ']' -> { depth--; current.append(c) }
                    c == ',' && depth == 0 -> { items += current.toString().trim(); current.clear() }
                    else -> current.append(c)
                }
            }
            if (current.isNotBlank()) items += current.toString().trim()
            return items.map { scalarOrFlow(stripTag(it), line) }
        }

        private fun scalar(text: String, line: Line): Any? {
            if (text.startsWith("'") || text.startsWith("\"")) {
                if (text.length < 2 || text.last() != text[0]) fail(line, "unclosed quote")
                return unquote(text)
            }
            return when {
                text in NULLS -> null
                text in TRUES -> true
                text in FALSES -> false
                INT.matches(text) -> text.replace("_", "").toLongOrNull() ?: fail(line, "integer out of range: $text")
                FLOAT.matches(text) -> text.replace("_", "").toDouble()
                else -> text
            }
        }

        private fun unquote(text: String): String = when {
            text.length >= 2 && text[0] == '\'' && text.last() == '\'' ->
                text.substring(1, text.length - 1).replace("''", "'")
            text.length >= 2 && text[0] == '"' && text.last() == '"' ->
                text.substring(1, text.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
            else -> text
        }
    }

    private val NULLS = setOf("~", "null", "Null", "NULL")
    private val TRUES = setOf("yes", "Yes", "YES", "true", "True", "TRUE", "on", "On", "ON")
    private val FALSES = setOf("no", "No", "NO", "false", "False", "FALSE", "off", "Off", "OFF")
    private val INT = Regex("[-+]?(0|[1-9][0-9_]*)")
    private val FLOAT = Regex("[-+]?([0-9][0-9_]*\\.[0-9_]*|\\.[0-9_]+)([eE][-+][0-9]+)?")
}

internal class ConfigYamlException(message: String) : IllegalArgumentException(message)
