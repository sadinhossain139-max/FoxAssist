package com.foxassist.controller

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusBadge: TextView
    private lateinit var micButton: Button
    private lateinit var ttsSwitch: Switch

    private lateinit var urlInput: EditText
    private lateinit var nameInput: EditText
    private lateinit var usernameInput: EditText
    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var birthDayInput: EditText
    private lateinit var birthMonthInput: EditText
    private lateinit var birthYearInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
        }

        // Header
        root.addView(TextView(this).apply {
            text = "🦊 FoxAssist"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.DEFAULT_BOLD
        })

        root.addView(TextView(this).apply {
            text = "100% Offline, Voice-Guided Firefox Controller for Broken Displays.\nAuto-speaks every step, fills forms, enters OTPs, and pauses for security checks."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(6), 0, dp(16))
        })

        // Live Service Status Badge
        statusBadge = TextView(this).apply {
            text = "Checking Accessibility Service..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        root.addView(statusBadge)

        // Step 1: Enable Accessibility Service
        root.addView(primaryButton("1. Enable FoxAssist Accessibility Service", "#EA580C") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Find 'FoxAssist Browser Controller' and turn it ON", Toast.LENGTH_LONG).show()
        })

        // Step 2: Mic Permission for Offline Voice
        micButton = primaryButton("2. Allow Microphone (Offline Voice)", "#0284C7") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            } else {
                Toast.makeText(this, "Microphone already granted!", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(micButton)

        // Step 3: Launch Firefox
        root.addView(primaryButton("3. Open Firefox Browser", "#16A34A") {
            val svc = FoxAccessibilityService.instance
            if (svc != null) {
                Toast.makeText(this, svc.launchFirefox(), Toast.LENGTH_SHORT).show()
            } else if (!launchFirefoxFallback()) {
                Toast.makeText(this, "Firefox not found — install Firefox first", Toast.LENGTH_LONG).show()
            }
        })

        // Voice Feedback Toggle (ON by default for broken/black displays)
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#1E293B", 12, "#334155")
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(16) }
        }
        toggleRow.addView(TextView(this).apply {
            text = "Eyes-Free Voice Guide (Offline TTS)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        ttsSwitch = Switch(this).apply {
            isChecked = true
            setOnCheckedChangeListener { _, isChecked ->
                FoxAccessibilityService.instance?.voiceFeedbackEnabled = isChecked
            }
        }
        toggleRow.addView(ttsSwitch)
        root.addView(toggleRow)

        // Create New Guided Task Card (Sign-Up / Login / Form Fill)
        val taskCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#1E293B", 14, "#475569")
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        taskCard.addView(TextView(this).apply {
            text = "Create New Guided Task (100% Local)"
            setTextColor(Color.parseColor("#FDBA74"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        })

        taskCard.addView(TextView(this).apply {
            text = "No microphone needed! FoxAssist skips Firefox intro, turns ON Desktop site, fills Name/Email/Username/Password + Date of Birth, and waits for your 1-tap OTP."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(10))
        })

        urlInput = formField("Website URL (default: instagram.com/accounts/emailsignup/)")
        nameInput = formField("Full Name")
        usernameInput = formField("Username")
        emailInput = formField("Mobile Number or Email", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        passwordInput = formField("Password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        val dobRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        birthDayInput = formField("Day (15)", InputType.TYPE_CLASS_NUMBER).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        birthMonthInput = formField("Month (July)").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                marginStart = dp(6)
            }
        }
        birthYearInput = formField("Year (2004)", InputType.TYPE_CLASS_NUMBER).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f).apply {
                marginStart = dp(6)
            }
        }
        dobRow.addView(birthDayInput)
        dobRow.addView(birthMonthInput)
        dobRow.addView(birthYearInput)

        taskCard.addView(urlInput)
        taskCard.addView(nameInput)
        taskCard.addView(usernameInput)
        taskCard.addView(emailInput)
        taskCard.addView(passwordInput)
        taskCard.addView(dobRow)

        taskCard.addView(primaryButton("Start Guided Sign-Up (Auto Desktop Mode)", "#EA580C") {
            val svc = FoxAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Enable FoxAssist Accessibility Service first (Step 1)", Toast.LENGTH_LONG).show()
                return@primaryButton
            }
            val profile = readProfileFromInputs()
            val task = TaskWorkflowFactory.createSignupHelperTask(urlInput.text.toString(), profile)
            svc.startGuidedTask(task)
        })

        taskCard.addView(primaryButton("Start Guided Login Helper", "#0284C7") {
            val svc = FoxAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Enable FoxAssist Accessibility Service first (Step 1)", Toast.LENGTH_LONG).show()
                return@primaryButton
            }
            val profile = readProfileFromInputs()
            val task = TaskWorkflowFactory.createLoginHelperTask(urlInput.text.toString(), profile)
            svc.startGuidedTask(task)
        })

        taskCard.addView(primaryButton("Save Details (Tap 'Fill' in Floating Dock)", "#334155") {
            val profile = readProfileFromInputs()
            FoxAccessibilityService.instance?.activeProfile = profile
            Toast.makeText(this, "Saved locally! Tap 'Fill' or 'Desktop' in the floating dock anytime.", Toast.LENGTH_SHORT).show()
        })

        root.addView(taskCard)

        // Offline Command Cheat Sheet
        val guideCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#1E293B", 14, "#334155")
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        guideCard.addView(TextView(this).apply {
            text = "Fast Offline Voice & Text Commands"
            setTextColor(Color.parseColor("#FDBA74"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        })
        guideCard.addView(TextView(this).apply {
            text = """
                • fill form — Auto-fill Name, Email, Username, Password
                • otp <code > — Enter verification code (e.g. "otp 482910")
                • continue / stop — Resume or stop guided task
                • describe — Speak what page, inputs & buttons are on screen
                • tap <text> or tap <number> — Click any button/link
                • type <text> into <field> — Type into a specific box
                • go <url> / search <query> — Open site or search in Firefox
                • scroll down / scroll up / back / url / tabs / reload
            """.trimIndent()
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        root.addView(guideCard)

        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun readProfileFromInputs(): FormProfile {
        val emailOrPhone = emailInput.text.toString().trim()
        val isEmail = emailOrPhone.contains("@")
        return FormProfile(
            fullName = nameInput.text.toString().trim(),
            username = usernameInput.text.toString().trim(),
            email = if (isEmail) emailOrPhone else "",
            phone = if (!isEmail) emailOrPhone else "",
            password = passwordInput.text.toString(),
            birthDay = birthDayInput.text.toString().trim(),
            birthMonth = birthMonthInput.text.toString().trim(),
            birthYear = birthYearInput.text.toString().trim()
        )
    }

    private fun refreshStatus() {
        val active = FoxAccessibilityService.instance != null
        if (active) {
            statusBadge.text = "✓ FoxAssist Service is ACTIVE — Floating 🦊 pill is ready"
            statusBadge.background = roundedBg("#14532D", 12, "#22C55E")
            ttsSwitch.isChecked = FoxAccessibilityService.instance?.voiceFeedbackEnabled ?: true
        } else {
            statusBadge.text = "⚠ Accessibility Service is OFF — Tap Step 1 below"
            statusBadge.background = roundedBg("#7C2D12", 12, "#EA580C")
        }

        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        micButton.text = if (micGranted) {
            "✓ Microphone Allowed (Offline Voice Ready)"
        } else {
            "2. Allow Microphone (Offline Voice)"
        }
    }

    private fun launchFirefoxFallback(): Boolean {
        for (pkg in FoxAccessibilityService.FIREFOX_PACKAGES) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                startActivity(intent)
                return true
            }
        }
        return false
    }

    private fun formField(hintText: String, inputTypeFlags: Int = InputType.TYPE_CLASS_TEXT): EditText {
        return EditText(this).apply {
            hint = hintText
            inputType = inputTypeFlags
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setSingleLine(true)
            background = roundedBg("#0F172A", 10, "#475569")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
    }

    private fun primaryButton(label: String, colorHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(colorHex, 12)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { onClick() }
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
            resources.displayMetrics
        ).toInt()
    }
}
