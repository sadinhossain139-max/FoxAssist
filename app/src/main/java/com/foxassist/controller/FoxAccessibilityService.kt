package com.foxassist.controller

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale

class FoxAccessibilityService : AccessibilityService(), TextToSpeech.OnInitListener {

    companion object {
        @Volatile
        var instance: FoxAccessibilityService? = null
            private set

        val FIREFOX_PACKAGES = listOf(
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix",
            "org.mozilla.focus"
        )

        private val URL_BAR_ID_HINTS = listOf(
            "mozac_browser_toolbar_edit_url_view",
            "mozac_browser_toolbar_url_view",
            "url_bar_title",
            "mozac_browser_toolbar_origin_view",
            "toolbar"
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var dockController: FloatingDockController? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    var voiceFeedbackEnabled: Boolean = true

    @Volatile
    var activeProfile: FormProfile = FormProfile()

    private var activeTask: GuidedTask? = null
    private var activeStepIndex: Int = 0
    private var taskPausedForUser: Boolean = false

    @Volatile
    var lastScannedElements: List<ScreenElement> = emptyList()
        private set

    private var lastAutoScanTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        tts = TextToSpeech(this, this)
        dockController = FloatingDockController(this).also {
            it.show()
        }
        mainHandler.postDelayed({ refreshScreenElements() }, 300)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            ttsReady = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        val now = System.currentTimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastAutoScanTime > 700)
        ) {
            lastAutoScanTime = now
            refreshScreenElements()
        }
    }

    override fun onInterrupt() {
        tts?.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        dockController?.destroy()
        dockController = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        if (instance === this) {
            instance = null
        }
    }

    fun speak(message: String, force: Boolean = false) {
        if ((voiceFeedbackEnabled || force) && ttsReady) {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "foxassist_tts")
        }
    }

    /**
     * Gets the active target app root node, ignoring FoxAssist's own overlay window.
     * Checks the active foreground window first so system dialogs on top of Firefox
     * (like "Set Firefox as your default browser app?") are seen and clickable.
     */
    private fun getTargetRootNode(): AccessibilityNodeInfo? {
        val allWindows = windows
        if (allWindows != null) {
            // 1. Always prefer the active foreground non-FoxAssist window (handles permission/default-browser dialogs!)
            for (win in allWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION && win.isActive) {
                    val root = win.root ?: continue
                    if (root.packageName?.toString() != packageName) {
                        return root
                    }
                }
            }
            // 2. Otherwise prefer a visible Firefox window
            for (win in allWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = win.root ?: continue
                    val pkg = root.packageName?.toString() ?: ""
                    if (pkg in FIREFOX_PACKAGES) {
                        return root
                    }
                }
            }
            // 3. Fallback to any non-FoxAssist application window
            for (win in allWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = win.root ?: continue
                    if (root.packageName?.toString() != packageName) {
                        return root
                    }
                }
            }
        }
        val active = rootInActiveWindow
        return if (active != null && active.packageName?.toString() != packageName) active else null
    }

    fun refreshScreenElements(): List<ScreenElement> {
        val root = getTargetRootNode() ?: run {
            lastScannedElements = emptyList()
            dockController?.updateElements(emptyList())
            return emptyList()
        }

        val results = mutableListOf<ScreenElement>()
        val seenKeys = HashSet<String>()
        val screenBounds = getScreenBounds()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28 || results.size >= 80) return
            if (!node.isVisibleToUser) return

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val onScreen = rect.width() > 4 && rect.height() > 4 &&
                Rect.intersects(rect, screenBounds)

            if (onScreen) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    node.hintText?.toString()?.trim().orEmpty()
                } else ""
                val label = when {
                    text.isNotEmpty() -> text
                    desc.isNotEmpty() -> desc
                    else -> ""
                }
                val viewId = node.viewIdResourceName.orEmpty()
                val cls = node.className?.toString().orEmpty()
                val clickable = node.isClickable
                val editable = node.isEditable || cls.contains("EditText", ignoreCase = true)

                if ((clickable || editable) && (label.isNotEmpty() || hint.isNotEmpty() || editable)) {
                    val key = "${label.lowercase(Locale.US)}|${rect.left / 16}|${rect.top / 16}"
                    if (seenKeys.add(key)) {
                        results.add(
                            ScreenElement(
                                index = results.size + 1,
                                label = label.take(60),
                                hint = hint.take(40),
                                viewId = viewId,
                                className = cls,
                                isClickable = clickable,
                                isEditable = editable,
                                isScrollable = node.isScrollable,
                                bounds = ElementBounds(rect.left, rect.top, rect.right, rect.bottom)
                            )
                        )
                    }
                } else if (!clickable && label.length in 2..50 && node.childCount == 0) {
                    // Include tappable web text spans that might have a clickable parent or need gesture tap
                    val key = "txt|${label.lowercase(Locale.US)}|${rect.left / 16}|${rect.top / 16}"
                    if (seenKeys.add(key)) {
                        results.add(
                            ScreenElement(
                                index = results.size + 1,
                                label = label,
                                hint = hint,
                                viewId = viewId,
                                className = cls,
                                isClickable = false,
                                isEditable = false,
                                isScrollable = false,
                                bounds = ElementBounds(rect.left, rect.top, rect.right, rect.bottom)
                            )
                        )
                    }
                }
            }

            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), depth + 1)
            }
        }

        traverse(root, 0)
        lastScannedElements = results
        dockController?.updateElements(results)
        return results
    }

    /**
     * Executes any natural offline command string and returns a short status message.
     */
    fun executeCommand(rawCommand: String): String {
        val parsed = OfflineCommandEngine.parse(rawCommand)
        val result = when (parsed) {
            is ParsedCommand.TapByIndex -> {
                val elements = if (lastScannedElements.isEmpty()) refreshScreenElements() else lastScannedElements
                val target = elements.getOrNull(parsed.index - 1)
                if (target != null) {
                    tapElement(target)
                } else {
                    "Item #${parsed.index} not found (${elements.size} on screen)"
                }
            }

            is ParsedCommand.TapByText -> {
                val elements = refreshScreenElements()
                val match = OfflineCommandEngine.findBestMatch(parsed.query, elements)
                if (match != null) {
                    tapElement(match)
                } else {
                    // Direct accessibility node text search fallback
                    if (clickByDirectNodeText(parsed.query)) {
                        "Tapped \"${parsed.query}\""
                    } else {
                        "Could not find \"${parsed.query}\" on screen"
                    }
                }
            }

            is ParsedCommand.TypeText -> {
                typeText(parsed.text, parsed.targetField, parsed.submit)
            }

            is ParsedCommand.Navigate -> {
                navigateInFirefox(parsed.destination)
            }

            is ParsedCommand.Scroll -> {
                performScroll(parsed.direction)
            }

            ParsedCommand.FocusUrlBar -> {
                if (focusFirefoxUrlBar()) "URL bar focused" else "URL bar not found — open Firefox first"
            }

            ParsedCommand.Back -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                "Pressed Back"
            }

            ParsedCommand.Forward -> {
                if (clickByDirectNodeText("Forward")) "Went Forward" else "Forward button not visible"
            }

            ParsedCommand.Reload -> {
                if (clickByDirectNodeText("Reload") || clickByDirectNodeText("Refresh")) {
                    "Reloaded page"
                } else {
                    "Reload button not visible (open menu first)"
                }
            }

            ParsedCommand.Home -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                "Went Home"
            }

            ParsedCommand.Recents -> {
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                "Opened Recent Apps"
            }

            ParsedCommand.OpenTabs -> {
                if (clickByDirectNodeText("Tabs") || clickByViewIdContains("counter_root") || clickByViewIdContains("tab_counter")) {
                    "Opened Tabs"
                } else {
                    "Tabs button not found"
                }
            }

            ParsedCommand.NewTab -> {
                if (clickByDirectNodeText("New tab") || clickByDirectNodeText("Add tab")) {
                    "Opened New Tab"
                } else {
                    // Open tabs drawer first then tap New tab
                    if (clickByViewIdContains("counter_root") || clickByDirectNodeText("Tabs")) {
                        mainHandler.postDelayed({
                            clickByDirectNodeText("New tab") || clickByDirectNodeText("Add tab")
                        }, 450)
                        "Opening New Tab..."
                    } else {
                        "New Tab button not found"
                    }
                }
            }

            ParsedCommand.OpenFirefox -> {
                launchFirefox()
            }

            ParsedCommand.EnterKey -> {
                pressEnterOnFocused()
            }

            ParsedCommand.ClearField -> {
                clearFocusedField()
            }

            ParsedCommand.ReadScreen -> {
                val elements = refreshScreenElements()
                val summary = if (elements.isEmpty()) {
                    "No readable items found"
                } else {
                    val topLabels = elements.take(6).joinToString(", ") { "${it.index} ${it.displayTitle}" }
                    "Found ${elements.size} items: $topLabels"
                }
                speak(summary, force = true)
                summary
            }

            ParsedCommand.DescribeScreen -> {
                describeCurrentScreen()
            }

            ParsedCommand.FillForm -> {
                fillVisibleFormFields(activeProfile)
            }

            is ParsedCommand.FillField -> {
                fillSingleField(parsed.kind, activeProfile)
            }

            is ParsedCommand.EnterOtp -> {
                enterOtpCode(parsed.code, autoTapContinue = true)
            }

            ParsedCommand.ContinueTask -> {
                resumeGuidedTask()
            }

            ParsedCommand.StopTask -> {
                stopGuidedTask()
            }

            ParsedCommand.DesktopSite -> {
                enableDesktopSiteMode(onDone = null)
                "Toggling Firefox Desktop site..."
            }

            is ParsedCommand.SelectOption -> {
                selectDropdownOption(parsed.dropdown, parsed.value, onDone = null)
                "Selecting ${parsed.dropdown}: ${parsed.value}..."
            }

            ParsedCommand.Help -> {
                "Commands: desktop, fill form, year 2005, month July, day 15, otp <code>, continue, stop, tap <text>, go <url>"
            }
        }

        dockController?.setStatus(result)
        speak(result, force = false)
        return result
    }

    fun startGuidedTask(task: GuidedTask) {
        activeProfile = task.profile
        activeTask = task
        activeStepIndex = 0
        taskPausedForUser = false
        val msg = "Starting ${task.title}."
        dockController?.setStatus(msg)
        speak(msg, force = true)
        runNextTaskStep()
    }

    fun resumeGuidedTask(): String {
        val task = activeTask ?: return "No active guided task"
        taskPausedForUser = false
        activeStepIndex++
        if (activeStepIndex >= task.steps.size) {
            activeTask = null
            return "Guided task finished!"
        }
        runNextTaskStep()
        return "Continuing ${task.title} (step ${activeStepIndex + 1}/${task.steps.size})"
    }

    fun stopGuidedTask(): String {
        if (activeTask == null) return "No task running"
        activeTask = null
        activeStepIndex = 0
        taskPausedForUser = false
        return "Stopped guided task"
    }

    private fun runNextTaskStep() {
        val task = activeTask ?: return
        if (activeStepIndex >= task.steps.size) {
            val done = "${task.title} completed!"
            activeTask = null
            dockController?.setStatus(done)
            speak(done, force = true)
            return
        }

        val currentElements = refreshScreenElements()
        if (TaskWorkflowFactory.detectCaptchaOnScreen(currentElements)) {
            taskPausedForUser = true
            val alert = "Security or CAPTCHA check detected on screen. Paused so you can complete it manually, then tap Next."
            dockController?.setStatus(alert)
            speak(alert, force = true)
            return
        }

        when (val step = task.steps[activeStepIndex]) {
            WorkflowStep.LaunchFirefox -> {
                val res = launchFirefox()
                dockController?.setStatus("Step ${activeStepIndex + 1}: $res")
                activeStepIndex++
                mainHandler.postDelayed({ runNextTaskStep() }, 1400)
            }

            WorkflowStep.DismissFirefoxOnboarding -> {
                dockController?.setStatus("Step ${activeStepIndex + 1}: Checking Firefox intro...")
                dismissFirefoxOnboardingIfPresent {
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 600)
                }
            }

            is WorkflowStep.OpenUrl -> {
                val res = navigateInFirefox(step.url)
                dockController?.setStatus("Step ${activeStepIndex + 1}: $res")
                speak(res, force = false)
                activeStepIndex++
                mainHandler.postDelayed({ runNextTaskStep() }, 2000)
            }

            is WorkflowStep.WaitForPageLoad -> {
                waitForPageKeywords(step.expectedKeywords, step.maxWaitSeconds) { loaded ->
                    if (activeTask == null || taskPausedForUser) return@waitForPageKeywords
                    if (!loaded) {
                        dockController?.setStatus("Slow network — continuing anyway...")
                    }
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 600)
                }
            }

            WorkflowStep.EnableDesktopSite -> {
                dockController?.setStatus("Step ${activeStepIndex + 1}: Opening 3-dot menu -> Desktop site...")
                enableDesktopSiteMode { msg ->
                    dockController?.setStatus("Step ${activeStepIndex + 1}: $msg")
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 1800)
                }
            }

            is WorkflowStep.AutoFillFieldsSequential -> {
                dockController?.setStatus("Step ${activeStepIndex + 1}: Filling ${step.hint}...")
                fillVisibleFormFieldsSequential(task.profile) { summary ->
                    dockController?.setStatus("Step ${activeStepIndex + 1}: $summary")
                    speak(summary, force = true)
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 800)
                }
            }

            is WorkflowStep.SelectDropdown -> {
                dockController?.setStatus("Step ${activeStepIndex + 1}: Setting ${step.dropdownLabel} = ${step.optionValue}")
                selectDropdownOption(step.dropdownLabel, step.optionValue) { msg ->
                    dockController?.setStatus("Step ${activeStepIndex + 1}: $msg")
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 700)
                }
            }

            is WorkflowStep.TapMatch -> {
                val elements = refreshScreenElements()
                val match = OfflineCommandEngine.findBestMatch(step.label, elements)
                if (match != null) {
                    val res = tapElement(match)
                    dockController?.setStatus("Step ${activeStepIndex + 1}: $res")
                    speak(res, force = true)
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 1600)
                } else if (step.optional) {
                    activeStepIndex++
                    mainHandler.postDelayed({ runNextTaskStep() }, 300)
                } else {
                    taskPausedForUser = true
                    val msg = "Could not find button ${step.label}. Tap it in the list or press Next."
                    dockController?.setStatus(msg)
                    speak(msg, force = true)
                }
            }

            is WorkflowStep.WaitForOtp -> {
                taskPausedForUser = true
                dockController?.setStatus(step.prompt)
                speak(step.prompt, force = true)
            }

            WorkflowStep.WaitForSuccess -> {
                waitForSuccessScreen(maxWaitSeconds = 35)
            }

            is WorkflowStep.WaitForUser -> {
                taskPausedForUser = true
                dockController?.setStatus(step.prompt)
                speak(step.prompt, force = true)
            }
        }
    }

    /**
     * Automatically skips Firefox first-run screens:
     * 1) "Welcome to Firefox" -> Continue
     * 2) "Set Firefox as your default browser app?" -> CANCEL
     * 3) "Open all your links with built-in privacy" -> Not now
     */
    private fun dismissFirefoxOnboardingIfPresent(attempt: Int = 0, onDone: () -> Unit) {
        if (attempt >= 8 || activeTask == null) {
            onDone()
            return
        }
        val elements = refreshScreenElements()
        val labels = elements.map { it.displayTitle.lowercase(Locale.US) }

        val hasWelcome = labels.any { it.contains("welcome to firefox") || it.contains("terms of use") }
        val hasCancel = labels.any { it == "cancel" } &&
            labels.any { it.contains("default browser") || it.contains("mi browser") || it.contains("chrome") }
        val hasNotNow = labels.any { it == "not now" } &&
            labels.any { it.contains("default browser") || it.contains("built-in privacy") || it.contains("spying") }

        when {
            hasWelcome -> {
                dockController?.setStatus("Skipping Firefox Welcome -> Continue")
                clickByDirectNodeText("Continue")
                mainHandler.postDelayed({ dismissFirefoxOnboardingIfPresent(attempt + 1, onDone) }, 1000)
            }
            hasCancel -> {
                dockController?.setStatus("Closing default browser popup -> CANCEL")
                clickByDirectNodeText("CANCEL")
                mainHandler.postDelayed({ dismissFirefoxOnboardingIfPresent(attempt + 1, onDone) }, 1000)
            }
            hasNotNow -> {
                dockController?.setStatus("Skipping default browser -> Not now")
                clickByDirectNodeText("Not now")
                mainHandler.postDelayed({ dismissFirefoxOnboardingIfPresent(attempt + 1, onDone) }, 1000)
            }
            else -> onDone()
        }
    }

    /**
     * Patiently waits for a webpage to finish loading (handles slow mobile networks).
     */
    private fun waitForPageKeywords(
        keywords: List<String>,
        maxWaitSeconds: Int,
        elapsedSeconds: Int = 0,
        onReady: (Boolean) -> Unit
    ) {
        if (activeTask == null) return
        val elements = refreshScreenElements()
        if (TaskWorkflowFactory.detectCaptchaOnScreen(elements)) {
            taskPausedForUser = true
            val alert = "Security / CAPTCHA check detected! Please complete it manually, then tap Next."
            dockController?.setStatus(alert)
            speak(alert, force = true)
            return
        }

        val combined = elements.joinToString(" ") { "${it.label} ${it.hint}" }.lowercase(Locale.US)
        val matched = keywords.any { kw -> combined.contains(kw.lowercase(Locale.US)) }
        if (matched) {
            onReady(true)
            return
        }

        if (elapsedSeconds >= maxWaitSeconds) {
            onReady(false)
            return
        }

        dockController?.setStatus("⏳ Waiting for page (network)... ${elapsedSeconds + 1}s")
        mainHandler.postDelayed({
            waitForPageKeywords(keywords, maxWaitSeconds, elapsedSeconds + 1, onReady)
        }, 1200)
    }

    /**
     * Watches for the Instagram account creation success screen and celebrates!
     */
    private fun waitForSuccessScreen(maxWaitSeconds: Int, elapsedSeconds: Int = 0) {
        if (activeTask == null) return
        val elements = refreshScreenElements()

        if (TaskWorkflowFactory.detectCaptchaOnScreen(elements)) {
            taskPausedForUser = true
            val alert = "Security check detected! Please complete it manually."
            dockController?.setStatus(alert)
            speak(alert, force = true)
            return
        }

        if (TaskWorkflowFactory.detectSuccessOnScreen(elements)) {
            // Dismiss "Turn on notifications" -> Not Now if shown
            if (elements.any { it.displayTitle.equals("Not Now", ignoreCase = true) }) {
                clickByDirectNodeText("Not Now")
            }
            activeTask = null
            taskPausedForUser = false
            val congrats = "🎉 Congratulations! Account created successfully!"
            dockController?.setStatus(congrats)
            speak("Congratulations! Your account has been created successfully!", force = true)
            return
        }

        if (elapsedSeconds >= maxWaitSeconds) {
            activeTask = null
            dockController?.setStatus("Finished waiting — check Firefox screen.")
            return
        }

        dockController?.setStatus("⏳ Checking account creation... ${elapsedSeconds + 1}s")
        mainHandler.postDelayed({
            waitForSuccessScreen(maxWaitSeconds, elapsedSeconds + 1)
        }, 1300)
    }

    /**
     * Fills visible form fields one-by-one with a short delay between each field so
     * React/Meta web forms don't drop values during re-renders.
     */
    private fun fillVisibleFormFieldsSequential(profile: FormProfile, onDone: (String) -> Unit) {
        val order = listOf(FieldKind.EMAIL, FieldKind.PASSWORD, FieldKind.FULL_NAME, FieldKind.USERNAME)
        val filled = mutableListOf<String>()

        fun fillAt(idx: Int) {
            if (idx >= order.size) {
                val summary = if (filled.isEmpty()) {
                    "No matching form fields found — tap Scan or Fill"
                } else {
                    "Filled ${filled.joinToString(", ")}"
                }
                onDone(summary)
                return
            }
            val kind = order[idx]
            val value = TaskWorkflowFactory.valueForKind(profile, kind)
            if (value.isBlank()) {
                fillAt(idx + 1)
                return
            }

            val elements = refreshScreenElements()
            val match = elements.firstOrNull { TaskWorkflowFactory.classifyEditableField(it) == kind }
            val root = getTargetRootNode()
            if (match != null && root != null) {
                val node = findNodeByBoundsAndLabel(root, match.bounds, match.label)
                if (node != null && injectTextIntoNode(node, value)) {
                    filled.add(kind.name.lowercase(Locale.US).replace('_', ' '))
                }
            }
            mainHandler.postDelayed({ fillAt(idx + 1) }, 450)
        }

        fillAt(0)
    }

    /**
     * Opens Firefox's 3-dot menu and turns ON "Desktop site" if it is not already enabled.
     */
    fun enableDesktopSiteMode(onDone: ((String) -> Unit)?) {
        var openedMenu = clickByViewIdContains("mozac_browser_toolbar_menu") ||
            clickByViewIdContains("menuButton") ||
            clickByDirectNodeText("Menu") ||
            clickByDirectNodeText("More options") ||
            clickByDirectNodeText("Open menu")

        // Fallback: tap the top-right 3-dot toolbar icon by bounds if label/ID changed
        if (!openedMenu) {
            val screen = getScreenBounds()
            val topRightBtn = refreshScreenElements()
                .filter { it.isClickable && it.bounds.top < screen.height() * 0.14 && it.bounds.right > screen.width() * 0.82 }
                .maxByOrNull { it.bounds.right }
            if (topRightBtn != null) {
                tapElement(topRightBtn)
                openedMenu = true
            }
        }

        if (!openedMenu) {
            val msg = "Firefox 3-dot menu not found"
            dockController?.setStatus(msg)
            onDone?.invoke(msg)
            return
        }

        mainHandler.postDelayed({
            val root = getTargetRootNode()
            val desktopNode = findFirstNode(root) { n ->
                if (!n.isVisibleToUser) return@findFirstNode false
                val t = n.text?.toString().orEmpty()
                val d = n.contentDescription?.toString().orEmpty()
                t.contains("Desktop site", ignoreCase = true) ||
                    d.contains("Desktop site", ignoreCase = true) ||
                    t.contains("Desktop mode", ignoreCase = true)
            }

            if (desktopNode != null) {
                val alreadyOn = isNodeOrSiblingChecked(desktopNode)
                if (alreadyOn) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    val msg = "Desktop site is already ON"
                    dockController?.setStatus(msg)
                    onDone?.invoke(msg)
                } else {
                    clickNodeOrParent(desktopNode)
                    val msg = "Turned ON Desktop site"
                    dockController?.setStatus(msg)
                    onDone?.invoke(msg)
                }
            } else {
                // Scroll the menu down once in case "Desktop site" is below the fold
                performScroll(ScrollDirection.DOWN)
                mainHandler.postDelayed({
                    val found = clickByDirectNodeText("Desktop site")
                    val msg = if (found) "Turned ON Desktop site" else "Desktop site option not found"
                    dockController?.setStatus(msg)
                    onDone?.invoke(msg)
                }, 650)
            }
        }, 800)
    }

    private fun isNodeOrSiblingChecked(node: AccessibilityNodeInfo): Boolean {
        if (node.isCheckable && node.isChecked) return true
        val parent = node.parent ?: return false
        if (parent.isCheckable && parent.isChecked) return true
        for (i in 0 until parent.childCount) {
            val child = parent.getChild(i) ?: continue
            if (child.isCheckable && child.isChecked) return true
        }
        return false
    }

    /**
     * Taps a dropdown (Day / Month / Year) and picks the matching option, scrolling if needed.
     */
    fun selectDropdownOption(dropdownLabel: String, optionValue: String, onDone: ((String) -> Unit)?) {
        val elements = refreshScreenElements()
        val trigger = OfflineCommandEngine.findBestMatch(dropdownLabel, elements)
        if (trigger == null) {
            val msg = "Dropdown '$dropdownLabel' not found"
            dockController?.setStatus(msg)
            onDone?.invoke(msg)
            return
        }

        tapElement(trigger)
        mainHandler.postDelayed({
            pickDropdownItemWithScroll(optionValue, trigger.bounds, attemptsLeft = 4) { picked ->
                val msg = if (picked) "Selected $dropdownLabel: $optionValue" else "Option '$optionValue' not found"
                dockController?.setStatus(msg)
                onDone?.invoke(msg)
            }
        }, 750)
    }

    private fun pickDropdownItemWithScroll(
        optionValue: String,
        anchorBounds: ElementBounds,
        attemptsLeft: Int,
        onFinished: (Boolean) -> Unit
    ) {
        val root = getTargetRootNode()
        val exactNode = findFirstNode(root) { n ->
            if (!n.isVisibleToUser) return@findFirstNode false
            val t = n.text?.toString()?.trim().orEmpty()
            val d = n.contentDescription?.toString()?.trim().orEmpty()
            t.equals(optionValue, ignoreCase = true) || d.equals(optionValue, ignoreCase = true)
        }
        if (exactNode != null && clickNodeOrParent(exactNode)) {
            onFinished(true)
            return
        }

        if (attemptsLeft <= 0) {
            onFinished(false)
            return
        }

        // Scroll inside the open dropdown column
        val screen = getScreenBounds()
        val swipeX = if (!anchorBounds.isEmpty) anchorBounds.centerX().toFloat() else screen.width() * 0.5f
        val path = Path().apply {
            moveTo(swipeX, screen.height() * 0.78f)
            lineTo(swipeX, screen.height() * 0.42f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        dispatchGesture(gesture, null, null)

        mainHandler.postDelayed({
            pickDropdownItemWithScroll(optionValue, anchorBounds, attemptsLeft - 1, onFinished)
        }, 500)
    }

    fun fillVisibleFormFields(profile: FormProfile): String {
        val elements = refreshScreenElements()
        if (TaskWorkflowFactory.detectCaptchaOnScreen(elements)) {
            return "Security check detected — please complete it manually first"
        }
        val root = getTargetRootNode() ?: return "No active Firefox window"
        val filledNames = mutableListOf<String>()

        for (el in elements) {
            val kind = TaskWorkflowFactory.classifyEditableField(el) ?: continue
            if (kind == FieldKind.OTP_CODE) continue
            val value = TaskWorkflowFactory.valueForKind(profile, kind)
            if (value.isBlank()) continue

            val node = findNodeByBoundsAndLabel(root, el.bounds, el.label) ?: continue
            if (injectTextIntoNode(node, value)) {
                filledNames.add(kind.name.lowercase(Locale.US).replace('_', ' '))
            }
        }

        return if (filledNames.isEmpty()) {
            "No matching form fields found on screen. Scroll or tap Scan."
        } else {
            "Filled ${filledNames.joinToString(", ")}"
        }
    }

    fun fillSingleField(kind: FieldKind, profile: FormProfile): String {
        val value = TaskWorkflowFactory.valueForKind(profile, kind)
        if (value.isBlank()) return "No saved ${kind.name.lowercase(Locale.US)} in profile"
        val elements = refreshScreenElements()
        val match = elements.firstOrNull { TaskWorkflowFactory.classifyEditableField(it) == kind }
            ?: elements.firstOrNull { it.isEditable }
            ?: return "No text input found on screen"
        val root = getTargetRootNode() ?: return "No active window"
        val node = findNodeByBoundsAndLabel(root, match.bounds, match.label) ?: return "Input unavailable"
        return if (injectTextIntoNode(node, value)) {
            "Filled ${kind.name.lowercase(Locale.US).replace('_', ' ')}"
        } else {
            "Could not fill ${kind.name.lowercase(Locale.US)}"
        }
    }

    fun enterOtpCode(code: String, autoTapContinue: Boolean = true): String {
        val cleanCode = code.replace(" ", "").trim()
        if (cleanCode.isEmpty()) return "Enter OTP digits first"

        val elements = refreshScreenElements()
        val otpField = elements.firstOrNull { TaskWorkflowFactory.classifyEditableField(it) == FieldKind.OTP_CODE }
            ?: elements.firstOrNull { it.isEditable }
            ?: return "No Confirmation code field found on screen"
        val root = getTargetRootNode() ?: return "No active window"
        val node = findNodeByBoundsAndLabel(root, otpField.bounds, otpField.label) ?: return "OTP field unavailable"
        val ok = injectTextIntoNode(node, cleanCode)
        if (ok && autoTapContinue) {
            mainHandler.postDelayed({
                if (clickByDirectNodeText("Continue") || clickByDirectNodeText("Next") || clickByDirectNodeText("Confirm")) {
                    dockController?.setStatus("OTP entered & tapped Continue! Checking result...")
                    speak("OTP entered and tapped Continue", force = true)
                    val task = activeTask
                    if (task != null && taskPausedForUser && task.steps.getOrNull(activeStepIndex) is WorkflowStep.WaitForOtp) {
                        taskPausedForUser = false
                        activeStepIndex++
                        mainHandler.postDelayed({ runNextTaskStep() }, 2000)
                    }
                }
            }, 450)
            return "Entered OTP $cleanCode -> tapping Continue..."
        }
        return if (ok) "Entered OTP code $cleanCode" else "Focused OTP box — could not set text"
    }

    private fun describeCurrentScreen(): String {
        val root = getTargetRootNode()
        val pkg = root?.packageName?.toString() ?: "unknown app"
        val elements = refreshScreenElements()
        val inputs = elements.filter { it.isEditable }
        val buttons = elements.filter { it.isClickable && !it.isEditable }
        val captchaNote = if (TaskWorkflowFactory.detectCaptchaOnScreen(elements)) " Security check visible." else ""
        val appLabel = if (pkg in FIREFOX_PACKAGES) "Firefox" else pkg.substringAfterLast('.')
        val summary = "You are in $appLabel. ${inputs.size} input boxes and ${buttons.size} buttons visible." +
            (if (inputs.isNotEmpty()) " Inputs: ${inputs.take(3).joinToString(", ") { it.displayTitle }}." else "") +
            (if (buttons.isNotEmpty()) " Buttons: ${buttons.take(4).joinToString(", ") { it.displayTitle }}." else "") +
            captchaNote
        speak(summary, force = true)
        return summary
    }

    private fun injectTextIntoNode(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("foxassist", text))
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun tapElement(element: ScreenElement): String {
        val root = getTargetRootNode()
        if (root != null) {
            val node = findNodeByBoundsAndLabel(root, element.bounds, element.label)
            if (node != null && clickNodeOrParent(node)) {
                mainHandler.postDelayed({ refreshScreenElements() }, 450)
                return "Tapped \"${element.displayTitle}\""
            }
        }
        // Fallback: dispatch exact coordinate tap gesture (works even on custom webviews/canvas!)
        if (!element.bounds.isEmpty) {
            dispatchTapGesture(element.bounds.centerX().toFloat(), element.bounds.centerY().toFloat())
            mainHandler.postDelayed({ refreshScreenElements() }, 450)
            return "Tapped \"${element.displayTitle}\""
        }
        return "Could not tap \"${element.displayTitle}\""
    }

    private fun clickByDirectNodeText(query: String): Boolean {
        val root = getTargetRootNode() ?: return false
        val matches = root.findAccessibilityNodeInfosByText(query)
        if (!matches.isNullOrEmpty()) {
            for (m in matches) {
                if (m.isVisibleToUser && clickNodeOrParent(m)) return true
            }
        }
        // Also scan contentDescriptions
        val descMatch = findFirstNode(root) { node ->
            node.isVisibleToUser &&
                node.contentDescription?.toString()?.contains(query, ignoreCase = true) == true
        }
        if (descMatch != null && clickNodeOrParent(descMatch)) return true
        return false
    }

    private fun clickByViewIdContains(idPart: String): Boolean {
        val root = getTargetRootNode() ?: return false
        val node = findFirstNode(root) { n ->
            n.isVisibleToUser &&
                n.viewIdResourceName?.contains(idPart, ignoreCase = true) == true
        }
        return node != null && clickNodeOrParent(node)
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 6) {
            if (current.isClickable) {
                if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            current = current.parent
            hops++
        }
        // Gesture fallback on node bounds
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            dispatchTapGesture(rect.centerX().toFloat(), rect.centerY().toFloat())
            return true
        }
        return false
    }

    private fun focusFirefoxUrlBar(): Boolean {
        val root = getTargetRootNode() ?: return false

        // 1. Try known Firefox toolbar view IDs
        for (idHint in URL_BAR_ID_HINTS) {
            val node = findFirstNode(root) { n ->
                n.isVisibleToUser && n.viewIdResourceName?.contains(idHint, ignoreCase = true) == true
            }
            if (node != null && clickNodeOrParent(node)) {
                return true
            }
        }

        // 2. Try matching common Firefox address bar labels
        val labelMatch = findFirstNode(root) { n ->
            if (!n.isVisibleToUser) return@findFirstNode false
            val t = n.text?.toString().orEmpty()
            val d = n.contentDescription?.toString().orEmpty()
            t.contains("Search or enter address", ignoreCase = true) ||
                d.contains("Search or enter address", ignoreCase = true) ||
                d.contains("Address bar", ignoreCase = true)
        }
        if (labelMatch != null && clickNodeOrParent(labelMatch)) {
            return true
        }
        return false
    }

    private fun navigateInFirefox(destination: String): String {
        val root = getTargetRootNode()
        val isFirefoxForeground = root?.packageName?.toString() in FIREFOX_PACKAGES

        if (!isFirefoxForeground) {
            launchFirefox()
            mainHandler.postDelayed({
                if (focusFirefoxUrlBar()) {
                    mainHandler.postDelayed({
                        typeText(destination, targetField = null, submit = true)
                    }, 350)
                }
            }, 850)
            return "Opening Firefox -> $destination"
        }

        if (focusFirefoxUrlBar()) {
            mainHandler.postDelayed({
                typeText(destination, targetField = null, submit = true)
            }, 300)
            return "Going to $destination"
        }
        return "Could not find Firefox URL bar"
    }

    private fun typeText(text: String, targetField: String?, submit: Boolean): String {
        val root = getTargetRootNode() ?: return "No active app window"

        val targetNode: AccessibilityNodeInfo? = when {
            !targetField.isNullOrBlank() -> {
                val elements = refreshScreenElements()
                val match = OfflineCommandEngine.findBestMatch(targetField, elements, requireEditable = true)
                    ?: OfflineCommandEngine.findBestMatch(targetField, elements, requireEditable = false)
                if (match != null) findNodeByBoundsAndLabel(root, match.bounds, match.label) else null
            }
            else -> {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?: findFirstNode(root) { n ->
                        n.isVisibleToUser && (n.isEditable || n.className?.toString()?.contains("EditText") == true)
                    }
            }
        }

        if (targetNode == null) {
            return "No text box found — tap an INPUT item first"
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var ok = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        // Clipboard paste fallback for web inputs that reject ACTION_SET_TEXT
        if (!ok) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("foxassist", text))
            ok = targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }

        if (submit) {
            mainHandler.postDelayed({
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sent = targetNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    if (!sent) pressEnterOnFocused()
                } else {
                    pressEnterOnFocused()
                }
            }, 200)
        }

        return if (ok) "Typed \"$text\"" else "Focused field, please check text"
    }

    private fun clearFocusedField(): String {
        val root = getTargetRootNode() ?: return "No active window"
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstNode(root) { it.isVisibleToUser && it.isEditable }
            ?: return "No text box found"
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            "Cleared text"
        } else {
            "Could not clear text"
        }
    }

    private fun pressEnterOnFocused(): String {
        val root = getTargetRootNode() ?: return "No active window"
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstNode(root) { it.isVisibleToUser && it.isEditable }
        if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return "Submitted"
            }
        }
        // Fallback: look for Search / Go / Submit button
        if (clickByDirectNodeText("Go") || clickByDirectNodeText("Search") || clickByDirectNodeText("Submit")) {
            return "Submitted"
        }
        return "Could not submit"
    }

    fun performScroll(direction: ScrollDirection): String {
        val bounds = getScreenBounds()
        val cx = bounds.width() * 0.5f
        val cy = bounds.height() * 0.5f
        val path = Path()

        when (direction) {
            ScrollDirection.DOWN -> {
                path.moveTo(cx, bounds.height() * 0.72f)
                path.lineTo(cx, bounds.height() * 0.25f)
            }
            ScrollDirection.UP -> {
                path.moveTo(cx, bounds.height() * 0.28f)
                path.lineTo(cx, bounds.height() * 0.75f)
            }
            ScrollDirection.LEFT -> {
                path.moveTo(bounds.width() * 0.25f, cy)
                path.lineTo(bounds.width() * 0.80f, cy)
            }
            ScrollDirection.RIGHT -> {
                path.moveTo(bounds.width() * 0.80f, cy)
                path.lineTo(bounds.width() * 0.25f, cy)
            }
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        dispatchGesture(gesture, null, null)
        mainHandler.postDelayed({ refreshScreenElements() }, 450)
        return "Scrolled ${direction.name.lowercase(Locale.US)}"
    }

    private fun dispatchTapGesture(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 45))
            .build()
        dispatchGesture(gesture, null, null)
    }

    fun launchFirefox(): String {
        for (pkg in FIREFOX_PACKAGES) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return "Opened Firefox"
            }
        }
        return "Firefox is not installed on this device"
    }

    private fun findNodeByBoundsAndLabel(
        root: AccessibilityNodeInfo,
        targetBounds: ElementBounds,
        targetLabel: String
    ): AccessibilityNodeInfo? {
        return findFirstNode(root) { node ->
            if (!node.isVisibleToUser) return@findFirstNode false
            val r = Rect()
            node.getBoundsInScreen(r)
            val boundsMatch = r.left == targetBounds.left && r.top == targetBounds.top &&
                r.right == targetBounds.right && r.bottom == targetBounds.bottom
            if (!boundsMatch) return@findFirstNode false
            if (targetLabel.isEmpty()) return@findFirstNode true
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            t.equals(targetLabel, ignoreCase = true) || d.equals(targetLabel, ignoreCase = true)
        }
    }

    private fun findFirstNode(
        root: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val curr = queue.removeFirst()
            visited++
            if (predicate(curr)) return curr
            for (i in 0 until curr.childCount) {
                curr.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun getScreenBounds(): Rect {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }
}
