package com.foxassist.controller

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/**
 * Movable floating control dock attached to FoxAccessibilityService via TYPE_ACCESSIBILITY_OVERLAY.
 * Can be dragged to any working region of a cracked/broken mobile display.
 */
class FloatingDockController(private val service: FoxAccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var collapsedPill: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var commandInput: EditText? = null
    private var statusText: TextView? = null
    private var elementsContainer: LinearLayout? = null
    private var micButton: Button? = null

    private var layoutParams: WindowManager.LayoutParams? = null
    private var isExpanded = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    fun show() {
        mainHandler.post {
            if (rootView != null) return@post

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(16)
                y = dp(180)
            }
            layoutParams = params

            val root = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
            }

            val pill = buildCollapsedPill()
            val panel = buildExpandedPanel()
            panel.visibility = View.GONE

            root.addView(pill)
            root.addView(panel)

            collapsedPill = pill
            expandedPanel = panel
            rootView = root

            try {
                wm.addView(root, params)
            } catch (_: Exception) {
                // Service window unavailable
            }
        }
    }

    fun destroy() {
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = null
                rootView?.let { wm.removeView(it) }
            } catch (_: Exception) {
            }
            rootView = null
        }
    }

    fun setStatus(message: String) {
        mainHandler.post {
            statusText?.text = message
        }
    }

    fun updateElements(elements: List<ScreenElement>) {
        mainHandler.post {
            val container = elementsContainer ?: return@post
            container.removeAllViews()

            if (elements.isEmpty()) {
                container.addView(TextView(service).apply {
                    text = "Tap 'Scan' while Firefox is open to list buttons & links"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                })
                return@post
            }

            for (el in elements.take(35)) {
                val row = LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg("#1E293B", 8, "#334155")
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                    isClickable = true
                    setOnClickListener {
                        runWithTemporaryUnfocus {
                            val msg = service.tapElement(el)
                            setStatus(msg)
                            if (el.isEditable) {
                                mainHandler.postDelayed({
                                    commandInput?.setText("type ")
                                    commandInput?.setSelection(5)
                                }, 250)
                            }
                        }
                    }
                }

                val badgeColor = when (el.badge) {
                    "INPUT" -> "#0284C7"
                    "BTN" -> "#EA580C"
                    else -> "#475569"
                }

                val badgeView = TextView(service).apply {
                    text = "#${el.index} ${el.badge}"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = roundedBg(badgeColor, 6)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                }

                val titleView = TextView(service).apply {
                    text = el.displayTitle
                    setTextColor(Color.parseColor("#F8FAFC"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(8)
                    }
                }

                row.addView(badgeView)
                row.addView(titleView)
                container.addView(row)
            }
        }
    }

    private fun buildCollapsedPill(): TextView {
        return TextView(service).apply {
            text = "🦊 Fox"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg("#EA580C", 24, "#FDBA74")
            setPadding(dp(16), dp(11), dp(16), dp(11))
            elevation = dp(6).toFloat()
            attachDragAndClick(this) {
                toggleExpanded(true)
            }
        }
    }

    private fun buildExpandedPanel(): LinearLayout {
        val panelWidth = (service.resources.displayMetrics.widthPixels * 0.88f).toInt().coerceAtMost(dp(340))
        val panel = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#0F172A", 16, "#334155")
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(panelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
            elevation = dp(10).toFloat()
        }

        // 1. Draggable header bar
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        val dragTitle = TextView(service).apply {
            text = "🦊 FoxAssist (Drag here)"
            setTextColor(Color.parseColor("#FDBA74"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            attachDragAndClick(this, onClick = null)
        }
        val speakBtn = smallHeaderButton("🔊") {
            service.executeCommand("read")
        }
        val hideBtn = smallHeaderButton("—") {
            toggleExpanded(false)
        }
        header.addView(dragTitle)
        header.addView(speakBtn)
        header.addView(hideBtn)
        panel.addView(header)

        // 2. Command input row (Text + Run + Offline Voice Mic)
        val inputRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }

        val edit = EditText(service).apply {
            hint = "tap Login / type hi / go google.com"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            background = roundedBg("#1E293B", 8, "#475569")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, _, _ ->
                submitCurrentInput()
                true
            }
        }
        commandInput = edit

        val runBtn = Button(service).apply {
            text = "Go"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = roundedBg("#EA580C", 8)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(38)
            ).apply { marginStart = dp(6) }
            setOnClickListener { submitCurrentInput() }
        }

        val mic = Button(service).apply {
            text = "🎤"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = roundedBg("#0284C7", 8)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(38)
            ).apply { marginStart = dp(5) }
            setOnClickListener { startOfflineVoiceCommand() }
        }
        micButton = mic

        inputRow.addView(edit)
        inputRow.addView(runBtn)
        inputRow.addView(mic)
        panel.addView(inputRow)

        // 2b. No-Mic OTP Quick Bar: [ 6-digit OTP ] [ Send OTP ] [ 📋 Paste ]
        val otpRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val otpEdit = EditText(service).apply {
            hint = "6-digit OTP code"
            inputType = InputType.TYPE_CLASS_NUMBER
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            background = roundedBg("#1E293B", 8, "#475569")
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sendOtpBtn = Button(service).apply {
            text = "Send OTP"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = roundedBg("#16A34A", 8)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginStart = dp(5) }
            setOnClickListener {
                val code = otpEdit.text?.toString()?.trim().orEmpty()
                if (code.isNotEmpty()) {
                    otpEdit.setText("")
                    runCommand("otp $code")
                } else {
                    setStatus("Type OTP or tap 📋 Paste")
                }
            }
        }
        val pasteOtpBtn = Button(service).apply {
            text = "📋 Paste"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = roundedBg("#475569", 8)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginStart = dp(5) }
            setOnClickListener {
                val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(service)?.toString().orEmpty()
                val digits = Regex("\\b\\d{4,8}\\b").find(clipText)?.value ?: clipText.filter { it.isDigit() }
                if (digits.isNotEmpty()) {
                    otpEdit.setText(digits)
                    runCommand("otp $digits")
                } else {
                    setStatus("No OTP digits found in clipboard")
                }
            }
        }
        otpRow.addView(otpEdit)
        otpRow.addView(sendOtpBtn)
        otpRow.addView(pasteOtpBtn)
        panel.addView(otpRow)

        // 3. Quick Firefox action buttons (3 compact rows)
        panel.addView(buildActionRow(listOf(
            "Firefox" to { runCommand("firefox") },
            "Desktop" to { runCommand("desktop") },
            "URL" to { runCommand("url") },
            "Back" to { runCommand("back") },
            "Tabs" to { runCommand("tabs") }
        )))
        panel.addView(buildActionRow(listOf(
            "Up ↑" to { runCommand("scroll up") },
            "Down ↓" to { runCommand("scroll down") },
            "Enter" to { runCommand("enter") },
            "Reload" to { runCommand("reload") },
            "Scan" to {
                val list = service.refreshScreenElements()
                setStatus("Scanned ${list.size} items on screen")
            }
        )))
        panel.addView(buildActionRow(listOf(
            "Fill" to { runCommand("fill form") },
            "Next" to { runCommand("continue") },
            "Describe" to { runCommand("describe") },
            "Stop" to { runCommand("stop") }
        )))

        // 4. Status strip
        val status = TextView(service).apply {
            text = "Offline ready • Tap any item below or type a command"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 2
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }
        statusText = status
        panel.addView(status)

        // 5. Scrollable live clickable elements list
        val scroll = ScrollView(service).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(175)
            )
        }
        val listContainer = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
        }
        elementsContainer = listContainer
        scroll.addView(listContainer)
        panel.addView(scroll)

        return panel
    }

    private fun buildActionRow(actions: List<Pair<String, () -> Unit>>): LinearLayout {
        return LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }

            actions.forEachIndexed { idx, (label, action) ->
                val btn = Button(service).apply {
                    text = label
                    isAllCaps = false
                    setTextColor(Color.parseColor("#F8FAFC"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    background = roundedBg("#1E293B", 8, "#334155")
                    minWidth = 0
                    minimumWidth = 0
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                        if (idx > 0) marginStart = dp(4)
                    }
                    setOnClickListener { action() }
                }
                addView(btn)
            }
        }
    }

    private fun smallHeaderButton(label: String, onClick: () -> Unit): TextView {
        return TextView(service).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            background = roundedBg("#334155", 8)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }
    }

    private fun submitCurrentInput() {
        val text = commandInput?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            service.refreshScreenElements()
            return
        }
        commandInput?.setText("")
        runCommand(text)
    }

    private fun runCommand(cmd: String) {
        runWithTemporaryUnfocus {
            service.executeCommand(cmd)
        }
    }

    /**
     * Temporarily makes the overlay non-focusable while executing an action on Firefox,
     * so Firefox receives clicks, text input, and IME Enter cleanly.
     */
    private fun runWithTemporaryUnfocus(block: () -> Unit) {
        setWindowFocusable(false)
        mainHandler.postDelayed({
            block()
            if (isExpanded) {
                mainHandler.postDelayed({ setWindowFocusable(true) }, 350)
            }
        }, 80)
    }

    private fun toggleExpanded(expand: Boolean) {
        isExpanded = expand
        collapsedPill?.visibility = if (expand) View.GONE else View.VISIBLE
        expandedPanel?.visibility = if (expand) View.VISIBLE else View.GONE
        setWindowFocusable(expand)
        if (expand) {
            service.refreshScreenElements()
        }
    }

    private fun setWindowFocusable(focusable: Boolean) {
        val params = layoutParams ?: return
        val root = rootView ?: return
        params.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        try {
            wm.updateViewLayout(root, params)
        } catch (_: Exception) {
        }
    }

    private fun startOfflineVoiceCommand() {
        if (!SpeechRecognizer.isRecognitionAvailable(service)) {
            setStatus("Offline speech recognizer not available — type command instead")
            return
        }
        if (isListening) {
            speechRecognizer?.stopListening()
            isListening = false
            micButton?.background = roundedBg("#0284C7", 8)
            return
        }

        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(service).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            isListening = true
                            micButton?.background = roundedBg("#DC2626", 8)
                            setStatus("Listening offline... say tap/type/go/scroll")
                        }

                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            isListening = false
                            micButton?.background = roundedBg("#0284C7", 8)
                        }

                        override fun onError(error: Int) {
                            isListening = false
                            micButton?.background = roundedBg("#0284C7", 8)
                            setStatus("Voice error ($error) — grant mic permission or type command")
                        }

                        override fun onResults(results: Bundle?) {
                            isListening = false
                            micButton?.background = roundedBg("#0284C7", 8)
                            val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                            if (!spoken.isNullOrEmpty()) {
                                setStatus("Heard: \"$spoken\"")
                                runCommand(spoken)
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            setStatus("Voice unavailable: ${e.message}")
        }
    }

    private fun attachDragAndClick(view: View, onClick: (() -> Unit)?) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            val root = rootView ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        try {
                            wm.updateViewLayout(root, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onClick?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun roundedBg(fillHex: String, radiusDp: Int, strokeHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            service.resources.displayMetrics
        ).toInt()
    }
}
