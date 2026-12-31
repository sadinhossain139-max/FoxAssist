package com.foxassist.controller

/**
 * Pure Kotlin screen bounds so ScreenElement stays fast and 100% testable without Android stubs.
 */
data class ElementBounds(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
) {
    val isEmpty: Boolean
        get() = right <= left || bottom <= top

    fun centerX(): Int = (left + right) / 2
    fun centerY(): Int = (top + bottom) / 2
}

/**
 * Lightweight, immutable snapshot of an interactive or readable element on screen.
 * Safe to pass to UI lists and offline matchers without holding onto AccessibilityNodeInfo refs.
 */
data class ScreenElement(
    val index: Int,
    val label: String,
    val hint: String = "",
    val viewId: String = "",
    val className: String = "",
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isScrollable: Boolean = false,
    val bounds: ElementBounds = ElementBounds()
) {
    val displayTitle: String
        get() = when {
            label.isNotBlank() -> label
            hint.isNotBlank() -> hint
            viewId.isNotBlank() -> viewId.substringAfterLast('/')
            else -> className.substringAfterLast('.')
        }

    val badge: String
        get() = when {
            isEditable -> "INPUT"
            isClickable -> "BTN"
            else -> "TXT"
        }
}
