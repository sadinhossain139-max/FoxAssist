package com.foxassist.controller

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class ScrollDirection {
    UP, DOWN, LEFT, RIGHT
}

sealed class ParsedCommand {
    data class TapByIndex(val index: Int) : ParsedCommand()
    data class TapByText(val query: String) : ParsedCommand()
    data class TypeText(
        val text: String,
        val targetField: String? = null,
        val submit: Boolean = false
    ) : ParsedCommand()
    data class Navigate(val destination: String, val isSearch: Boolean = false) : ParsedCommand()
    data class Scroll(val direction: ScrollDirection) : ParsedCommand()
    object FocusUrlBar : ParsedCommand()
    object Back : ParsedCommand()
    object Forward : ParsedCommand()
    object Reload : ParsedCommand()
    object Home : ParsedCommand()
    object Recents : ParsedCommand()
    object OpenTabs : ParsedCommand()
    object NewTab : ParsedCommand()
    object OpenFirefox : ParsedCommand()
    object EnterKey : ParsedCommand()
    object ClearField : ParsedCommand()
    object ReadScreen : ParsedCommand()
    object DescribeScreen : ParsedCommand()
    object FillForm : ParsedCommand()
    data class FillField(val kind: FieldKind) : ParsedCommand()
    data class EnterOtp(val code: String) : ParsedCommand()
    object ContinueTask : ParsedCommand()
    object StopTask : ParsedCommand()
    object DesktopSite : ParsedCommand()
    data class SelectOption(val dropdown: String, val value: String) : ParsedCommand()
    object Help : ParsedCommand()
}

/**
 * 100% offline, sub-millisecond command parser and fuzzy element matcher.
 * Designed for broken-screen control and fast voice/text commands in Firefox.
 */
object OfflineCommandEngine {

    private val tapPrefixes = listOf(
        "tap on ", "tap ", "click on ", "click ", "press on ", "press ",
        "hit ", "select ", "touch ", "push ", "choose "
    )

    private val typePrefixes = listOf(
        "type ", "write ", "input ", "enter text ", "fill "
    )

    private val searchPrefixes = listOf(
        "search for ", "search ", "google ", "find "
    )

    private val goPrefixes = listOf(
        "go to ", "goto ", "open url ", "visit ", "browse ", "navigate to ", "go "
    )

    fun parse(rawInput: String): ParsedCommand {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ParsedCommand.ReadScreen

        val lower = trimmed.lowercase(Locale.US)

        // Direct numeric shortcut: "3" or "#3" -> tap item 3
        val bareNumber = lower.removePrefix("#").toIntOrNull()
        if (bareNumber != null && bareNumber > 0) {
            return ParsedCommand.TapByIndex(bareNumber)
        }

        // Exact quick commands
        when (lower) {
            "back", "go back", "previous" -> return ParsedCommand.Back
            "forward", "go forward", "next page" -> return ParsedCommand.Forward
            "reload", "refresh", "reload page", "refresh page" -> return ParsedCommand.Reload
            "home", "go home" -> return ParsedCommand.Home
            "recents", "recent", "recent apps", "apps" -> return ParsedCommand.Recents
            "tabs", "tab", "show tabs", "switch tab", "open tabs" -> return ParsedCommand.OpenTabs
            "new tab", "open new tab", "add tab" -> return ParsedCommand.NewTab
            "firefox", "open firefox", "launch firefox", "browser", "open browser" -> return ParsedCommand.OpenFirefox
            "url", "url bar", "address", "address bar", "search bar", "omnibox" -> return ParsedCommand.FocusUrlBar
            "enter", "submit", "done", "ok go", "go" -> return ParsedCommand.EnterKey
            "clear", "clear text", "erase", "delete all" -> return ParsedCommand.ClearField
            "read", "read screen", "scan", "list", "what is on screen", "whats on screen", "elements" -> return ParsedCommand.ReadScreen
            "where am i", "describe", "describe screen", "status" -> return ParsedCommand.DescribeScreen
            "fill form", "autofill", "auto fill", "fill details", "fill all" -> return ParsedCommand.FillForm
            "fill name", "put name" -> return ParsedCommand.FillField(FieldKind.FULL_NAME)
            "fill username", "put username" -> return ParsedCommand.FillField(FieldKind.USERNAME)
            "fill email", "put email" -> return ParsedCommand.FillField(FieldKind.EMAIL)
            "fill phone", "put phone" -> return ParsedCommand.FillField(FieldKind.PHONE)
            "fill password", "put password" -> return ParsedCommand.FillField(FieldKind.PASSWORD)
            "continue", "resume", "next step", "proceed" -> return ParsedCommand.ContinueTask
            "stop", "stop task", "cancel task", "abort" -> return ParsedCommand.StopTask
            "desktop", "desktop mode", "desktop site", "pc mode" -> return ParsedCommand.DesktopSite
            "help", "commands", "?" -> return ParsedCommand.Help
            "scroll down", "down", "page down", "swipe up" -> return ParsedCommand.Scroll(ScrollDirection.DOWN)
            "scroll up", "up", "page up", "swipe down" -> return ParsedCommand.Scroll(ScrollDirection.UP)
            "scroll left", "left", "swipe right" -> return ParsedCommand.Scroll(ScrollDirection.LEFT)
            "scroll right", "right", "swipe left" -> return ParsedCommand.Scroll(ScrollDirection.RIGHT)
        }

        // Dropdown selection: "year 2005", "month July", "day 15", "select year 2005"
        val dobMatch = Regex("^(?:select\\s+)?(day|month|year)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(trimmed)
        if (dobMatch != null) {
            val dropdown = dobMatch.groupValues[1].replaceFirstChar { it.uppercaseChar() }
            val value = dobMatch.groupValues[2].trim()
            if (value.isNotEmpty()) {
                return ParsedCommand.SelectOption(dropdown, value)
            }
        }

        // OTP entry: "otp 123456", "code 482910", "verify 123 456"
        val otpPrefixes = listOf("otp ", "code ", "verify ", "verification code ")
        for (prefix in otpPrefixes) {
            if (lower.startsWith(prefix)) {
                val digits = trimmed.substring(prefix.length).replace(" ", "").trim()
                if (digits.isNotEmpty()) {
                    return ParsedCommand.EnterOtp(digits)
                }
            }
        }

        // "tap 3" / "click #4" / "press button 2"
        for (prefix in tapPrefixes) {
            if (lower.startsWith(prefix)) {
                val arg = trimmed.substring(prefix.length).trim()
                val numArg = arg.lowercase(Locale.US)
                    .removePrefix("button ")
                    .removePrefix("item ")
                    .removePrefix("number ")
                    .removePrefix("#")
                    .trim()
                    .toIntOrNull()
                if (numArg != null && numArg > 0) {
                    return ParsedCommand.TapByIndex(numArg)
                }
                if (arg.isNotEmpty()) {
                    return ParsedCommand.TapByText(arg)
                }
            }
        }

        // "type hello" or "type hello into search" or "type hello and enter"
        for (prefix in typePrefixes) {
            if (lower.startsWith(prefix)) {
                var body = trimmed.substring(prefix.length).trim()
                var submit = false
                val bodyLower = body.lowercase(Locale.US)
                if (bodyLower.endsWith(" and enter") || bodyLower.endsWith(" and submit")) {
                    submit = true
                    body = body.substring(0, body.lastIndexOf(" and ", ignoreCase = true)).trim()
                }
                val intoIdx = body.lowercase(Locale.US).lastIndexOf(" into ")
                if (intoIdx > 0) {
                    val textToType = body.substring(0, intoIdx).trim()
                    val field = body.substring(intoIdx + 6).trim()
                    return ParsedCommand.TypeText(text = textToType, targetField = field, submit = submit)
                }
                return ParsedCommand.TypeText(text = body, targetField = null, submit = submit)
            }
        }

        // "search cats" -> navigate/search in Firefox URL bar
        for (prefix in searchPrefixes) {
            if (lower.startsWith(prefix)) {
                val query = trimmed.substring(prefix.length).trim()
                if (query.isNotEmpty()) {
                    return ParsedCommand.Navigate(destination = query, isSearch = true)
                }
            }
        }

        // "go to youtube.com" / "open url example.com"
        for (prefix in goPrefixes) {
            if (lower.startsWith(prefix)) {
                val dest = trimmed.substring(prefix.length).trim()
                if (dest.isNotEmpty()) {
                    val looksLikeUrl = dest.contains('.') && !dest.contains(' ')
                    return ParsedCommand.Navigate(destination = dest, isSearch = !looksLikeUrl)
                }
            }
        }

        // "open <something>" -> if it looks like a URL, navigate; otherwise tap it on screen
        if (lower.startsWith("open ")) {
            val rest = trimmed.substring(5).trim()
            if (rest.contains('.') && !rest.contains(' ')) {
                return ParsedCommand.Navigate(destination = rest, isSearch = false)
            }
            if (rest.isNotEmpty()) {
                return ParsedCommand.TapByText(rest)
            }
        }

        // Direct URL typed without prefix (e.g., "youtube.com" or "https://mozilla.org")
        if ((lower.startsWith("http://") || lower.startsWith("https://") ||
                (lower.contains('.') && !lower.contains(' ') && lower.length >= 4))
        ) {
            return ParsedCommand.Navigate(destination = trimmed, isSearch = false)
        }

        // Default: treat any plain phrase as a fast tap-by-text lookup!
        return ParsedCommand.TapByText(trimmed)
    }

    /**
     * Finds the best matching ScreenElement for a user query using multi-tier offline scoring.
     * Prefer clickable or editable targets when scores tie.
     */
    fun findBestMatch(
        query: String,
        elements: List<ScreenElement>,
        requireEditable: Boolean = false
    ): ScreenElement? {
        val q = normalize(query)
        if (q.isEmpty() || elements.isEmpty()) return null

        val candidates = if (requireEditable) {
            elements.filter { it.isEditable }
        } else {
            elements
        }
        if (candidates.isEmpty()) return null

        var bestElement: ScreenElement? = null
        var bestScore = 0

        for (el in candidates) {
            val score = scoreElement(q, el)
            if (score > bestScore) {
                bestScore = score
                bestElement = el
            }
        }

        // Minimum confidence threshold so we don't tap random unrelated buttons
        return if (bestScore >= 220) bestElement else null
    }

    private fun scoreElement(q: String, el: ScreenElement): Int {
        val fields = listOf(el.label, el.hint, el.viewId.substringAfterLast('/'))
            .map { normalize(it) }
            .filter { it.isNotEmpty() }

        var maxScore = 0
        for (field in fields) {
            val s = scoreString(q, field)
            if (s > maxScore) maxScore = s
        }

        if (maxScore == 0) return 0

        // Small priority bonus for interactive elements
        val bonus = when {
            el.isClickable || el.isEditable -> 40
            else -> 0
        }
        return maxScore + bonus
    }

    private fun scoreString(query: String, candidate: String): Int {
        if (candidate == query) return 1000
        if (candidate.startsWith(query)) return 820
        if (query.startsWith(candidate) && candidate.length >= 3) return 700

        // Whole-word match inside candidate
        val candidateWords = candidate.split(' ').filter { it.isNotEmpty() }
        val queryWords = query.split(' ').filter { it.isNotEmpty() }
        if (candidateWords.any { it == query }) return 760
        if (candidate.contains(query)) return 620

        // Token overlap
        if (queryWords.isNotEmpty() && candidateWords.isNotEmpty()) {
            val matched = queryWords.count { qw ->
                candidateWords.any { cw -> cw == qw || cw.startsWith(qw) || (qw.length >= 4 && levenshtein(qw, cw) <= 1) }
            }
            if (matched > 0) {
                val ratio = (matched * 100) / queryWords.size
                if (ratio >= 50) return 300 + (ratio * 3)
            }
        }

        // Fuzzy typo tolerance for single-word queries (e.g. "logn" -> "login", "serch" -> "search")
        if (query.length >= 3 && candidate.length <= query.length + 6) {
            val dist = levenshtein(query, candidate)
            val maxLen = max(query.length, candidate.length)
            val similarity = ((maxLen - dist) * 100) / maxLen
            if (similarity >= 65) {
                return similarity * 4
            }
        }

        return 0
    }

    private fun normalize(text: String): String {
        return text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m
        val prev = IntArray(n + 1) { it }
        val curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..n) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, n + 1)
        }
        return prev[n]
    }
}
