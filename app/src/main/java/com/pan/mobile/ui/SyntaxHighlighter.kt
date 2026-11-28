package com.pan.mobile.ui

import android.text.Spannable
import android.text.style.ForegroundColorSpan
import java.util.regex.Pattern

/**
 * 原生代码语法高亮。
 *
 * 规则从 `/storage/emulated/0/MobiCode Studio/语法/` 下的
 * xml/json/js/html/css/bat.mtsx 提取，集中在本类中实现：
 *   · XML/HTML：标签、属性、字符串、注释、实体、DOCTYPE；
 *   · JSON：键、字符串、数字、true/false/null、注释；
 *   · JS：注释、字符串/模板字符串、关键字、数字；
 *   · CSS：注释、字符串、@规则、选择器、属性名、颜色/数字；
 *   · BAT：注释、变量、命令关键字、标签、路径、数字。
 *
 * HTML 只用于源码/编辑态；渲染预览由 WebView 处理，不调用本类。
 */
enum class CodeSyntax { XML, JSON, JS, HTML, CSS, BAT }

object SyntaxHighlighter {

    private enum class Role {
        KEYWORD, STRING, COMMENT, NUMBER, TAG, ATTR, OPERATOR, META, ESCAPE, ERROR, PROPERTY, SELECTOR, VARIABLE, LABEL, PATH
    }

    private data class Rule(val pattern: Pattern, val role: Role, val group: Int = 0)

    private val xmlRules = listOf(
        rule("<!--[\\s\\S]*?-->", Role.COMMENT),
        rule("<!\\[CDATA\\[[\\s\\S]*?\\]\\]>", Role.STRING),
        rule("<\\?[\\s\\S]*?\\?>", Role.META),
        rule("<!DOCTYPE[^>]*>", Role.META, flags = Pattern.CASE_INSENSITIVE),
        rule("<\\/?([A-Za-z_][\\w:.\\-]*)", Role.TAG, 1),
        rule("([A-Za-z_][\\w:.\\-]*)\\s*=", Role.ATTR, 1),
        rule("\"[^\"]*\"|'[^']*'", Role.STRING),
        rule("&(?:[A-Za-z_][\\w:.#-]*|#\\d+|#x[0-9a-fA-F]+);", Role.ESCAPE),
        rule("\\b\\d+(?:\\.\\d+)?\\b", Role.NUMBER)
    )

    private val htmlRules = listOf(
        rule("<!--[\\s\\S]*?-->", Role.COMMENT),
        rule("<!DOCTYPE[^>]*>", Role.META, flags = Pattern.CASE_INSENSITIVE),
        rule("<\\/?([A-Za-z_][\\w:.\\-]*)", Role.TAG, 1),
        rule("([A-Za-z_][\\w:.\\-]*)\\s*=", Role.ATTR, 1),
        rule("\"[^\"]*\"|'[^']*'", Role.STRING),
        rule("&(?:[A-Za-z_][\\w:.#-]*|#\\d+|#x[0-9a-fA-F]+);", Role.ESCAPE),
        rule("\\b\\d+(?:\\.\\d+)?\\b", Role.NUMBER)
    )

    private val jsonRules = listOf(
        rule("//[^\\n]*|/\\*[\\s\\S]*?\\*/|#[^\\n]*", Role.COMMENT),
        rule("\"(?:\\\\.|[^\"\\\\])*\"(?=\\s*:)", Role.PROPERTY),
        rule("\"(?:\\\\.|[^\"\\\\])*\"", Role.STRING),
        rule("'(?:\\\\.|[^'\\\\])*'", Role.STRING),
        rule("[+-]?\\b(?:\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)\\b", Role.NUMBER),
        rule("\\b(?:true|false|null|Infinity|NaN)\\b", Role.KEYWORD)
    )

    private val jsRules = listOf(
        rule("//[^\\n]*|/\\*[\\s\\S]*?\\*/", Role.COMMENT),
        rule("'(?:\\\\.|[^'\\\\])*'", Role.STRING),
        rule("\"(?:\\\\.|[^\"\\\\])*\"", Role.STRING),
        rule("`(?:\\\\.|[^`\\\\])*`", Role.STRING),
        rule("\\b(?:break|case|catch|class|const|continue|debugger|default|delete|do|else|enum|export|extends|false|finally|for|function|if|implements|import|in|instanceof|interface|let|new|null|package|private|protected|public|return|static|super|switch|this|throw|true|try|typeof|var|void|while|yield|async|await|of)\\b", Role.KEYWORD),
        rule("\\b\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b", Role.NUMBER),
        rule("[=+\\-*/%<>!&|?:]+", Role.OPERATOR)
    )

    private val cssRules = listOf(
        rule("/\\*[\\s\\S]*?\\*/", Role.COMMENT),
        rule("\"[^\"]*\"|'[^']*'", Role.STRING),
        rule("@[A-Za-z-]+", Role.META),
        rule("\\.[A-Za-z_][\\w-]*", Role.SELECTOR),
        rule("#[A-Za-z_][\\w-]*", Role.SELECTOR),
        rule("::?[A-Za-z-]+", Role.SELECTOR),
        rule("([A-Za-z-]+)\\s*(?=:)", Role.PROPERTY, 1),
        rule("#[0-9a-fA-F]{3,8}\\b", Role.NUMBER),
        rule("\\b\\d+(?:\\.\\d+)?(?:ch|cm|deg|dpcm|dpi|dppx|em|ex|fr|grad|hz|in|khz|mm|ms|pc|pt|px|q|rad|rem|s|turn|vh|vmax|vmin|vw|%)?\\b", Role.NUMBER),
        rule("!important\\b", Role.KEYWORD, flags = Pattern.CASE_INSENSITIVE),
        rule("\\b(?:inherit|initial|unset|revert|auto|none|block|inline|flex|grid|absolute|relative|fixed|sticky|solid|dashed|dotted|center|left|right|top|bottom|hidden|visible|transparent|currentcolor|bold|normal|pointer|cover|contain)\\b", Role.KEYWORD)
    )

    private val batRules = listOf(
        rule("(?m)^\\s*::.*$", Role.COMMENT),
        rule("(?im)^\\s*rem\\b.*$", Role.COMMENT),
        rule("\"[^\"]*\"", Role.STRING),
        rule("!\\w+!|%%?\\w+|%[\\w:,~\\-=]+%|%[0-9*]|%~[fpdnxsatz]*[0-9]", Role.VARIABLE),
        rule("(?m)^\\s*:\\w+", Role.LABEL),
        rule("\\b(?:echo|set|call|exit|goto|if|else|not|exist|defined|errorlevel|for|in|do|shift|choice|copy|xcopy|move|del|erase|ren|rename|mkdir|md|rmdir|rd|type|find|findstr|more|attrib|cd|chdir|dir|pushd|popd|cls|color|date|time|ver|vol|path|prompt|start|cmd|pause|timeout|tasklist|taskkill|ping|telnet|ipconfig|netstat|reg|regedit|setlocal|endlocal|assoc|ftype|mklink|shutdown|adb|fastboot|java|python|pip|wget|curl|busybox)\\b", Role.KEYWORD, flags = Pattern.CASE_INSENSITIVE),
        rule("[<>|&]+", Role.OPERATOR),
        rule("==|\\b(?:EQU|NEQ|LSS|LEQ|GTR|GEQ)\\b", Role.OPERATOR, flags = Pattern.CASE_INSENSITIVE),
        rule("\\b\\d+\\b", Role.NUMBER),
        rule("[A-Za-z]:[\\\\/][\\w\\-\\u0080-\\uffff#$.,\\\\/]*", Role.PATH),
        rule("(?:\\\\\\\\)[\\w.\\-]+\\\\[\\w\\-\\u0080-\\uffff#$.,\\\\/]*", Role.PATH)
    )

    private fun rule(regex: String, role: Role, group: Int = 0, flags: Int = 0): Rule =
        Rule(Pattern.compile(regex, flags), role, group)

    fun detect(fileName: String): CodeSyntax? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "xml", "kml", "plist" -> CodeSyntax.XML
            "json", "json5", "hjson", "jsonl" -> CodeSyntax.JSON
            "js", "es", "mjs", "cjs", "jsx", "ts", "tsx" -> CodeSyntax.JS
            "html", "htm", "xhtml" -> CodeSyntax.HTML
            "css", "scss", "less" -> CodeSyntax.CSS
            "bat", "cmd" -> CodeSyntax.BAT
            else -> null
        }
    }

    /** 对 Editable 直接加/刷新 ForegroundColorSpan，不改变文本和光标位置。 */
    fun apply(text: Spannable, syntax: CodeSyntax, dark: Boolean) {
        if (text.length == 0) return
        val old = text.getSpans(0, text.length, ForegroundColorSpan::class.java)
        for (span in old) text.removeSpan(span)
        if (text.length > 300_000) return

        val rules = when (syntax) {
            CodeSyntax.XML -> xmlRules
            CodeSyntax.HTML -> htmlRules
            CodeSyntax.JSON -> jsonRules
            CodeSyntax.JS -> jsRules
            CodeSyntax.CSS -> cssRules
            CodeSyntax.BAT -> batRules
        }
        val covered = BooleanArray(text.length)
        var spanCount = 0
        for (rule in rules) {
            val matcher = rule.pattern.matcher(text)
            while (matcher.find()) {
                val start: Int
                val end: Int
                if (rule.group > 0 && rule.group <= matcher.groupCount()) {
                    start = matcher.start(rule.group)
                    end = matcher.end(rule.group)
                } else {
                    start = matcher.start()
                    end = matcher.end()
                }
                if (start < 0 || end <= start) continue
                var free = true
                for (i in start until end) {
                    if (covered[i]) { free = false; break }
                }
                if (!free) continue
                for (i in start until end) covered[i] = true
                text.setSpan(
                    ForegroundColorSpan(color(rule.role, dark)),
                    start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spanCount++
                if (spanCount > 6000) return
            }
        }
    }

    private fun color(role: Role, dark: Boolean): Int {
        if (dark) {
            return when (role) {
                Role.KEYWORD -> 0xFF82AAFF.toInt()
                Role.STRING -> 0xFFC3E88D.toInt()
                Role.COMMENT -> 0xFF6B7A8F.toInt()
                Role.NUMBER -> 0xFFF78C6C.toInt()
                Role.TAG -> 0xFFC792EA.toInt()
                Role.ATTR -> 0xFFFFCB6B.toInt()
                Role.OPERATOR -> 0xFF89DDFF.toInt()
                Role.META -> 0xFF9AA8BB.toInt()
                Role.ESCAPE -> 0xFFF07178.toInt()
                Role.ERROR -> 0xFFE5484D.toInt()
                Role.PROPERTY -> 0xFF7FDBCA.toInt()
                Role.SELECTOR -> 0xFFFFCB6B.toInt()
                Role.VARIABLE -> 0xFFF78C6C.toInt()
                Role.LABEL -> 0xFFC792EA.toInt()
                Role.PATH -> 0xFFC3E88D.toInt()
            }
        }
        return when (role) {
            Role.KEYWORD -> 0xFF2B6DE8.toInt()
            Role.STRING -> 0xFF1F9D55.toInt()
            Role.COMMENT -> 0xFF8A919E.toInt()
            Role.NUMBER -> 0xFFD97706.toInt()
            Role.TAG -> 0xFF9C27B0.toInt()
            Role.ATTR -> 0xFFB45309.toInt()
            Role.OPERATOR -> 0xFF6C5CE7.toInt()
            Role.META -> 0xFF6B7280.toInt()
            Role.ESCAPE -> 0xFFC026D3.toInt()
            Role.ERROR -> 0xFFE5484D.toInt()
            Role.PROPERTY -> 0xFF0E7490.toInt()
            Role.SELECTOR -> 0xFFB45309.toInt()
            Role.VARIABLE -> 0xFFD97706.toInt()
            Role.LABEL -> 0xFF9C27B0.toInt()
            Role.PATH -> 0xFF1F9D55.toInt()
        }
    }
}
