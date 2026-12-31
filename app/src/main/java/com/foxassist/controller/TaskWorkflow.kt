package com.foxassist.controller

import java.util.Locale

/**
 * Local-only user form details used by the Broken-Screen Guided Form Helper.
 * Never transmitted over any network — stays strictly on the device.
 */
data class FormProfile(
    val fullName: String = "",
    val username: String = "",
    val email: String = "",
    val phone: String = "",
    val password: String = "",
    val birthDay: String = "",
    val birthMonth: String = "",
    val birthYear: String = ""
)

enum class FieldKind {
    FULL_NAME,
    USERNAME,
    EMAIL,
    PHONE,
    PASSWORD,
    OTP_CODE
}

sealed class WorkflowStep {
    object LaunchFirefox : WorkflowStep()
    object DismissFirefoxOnboarding : WorkflowStep()
    data class OpenUrl(val url: String) : WorkflowStep()
    data class WaitForPageLoad(val expectedKeywords: List<String>, val maxWaitSeconds: Int = 30) : WorkflowStep()
    object EnableDesktopSite : WorkflowStep()
    data class AutoFillFieldsSequential(val hint: String = "form") : WorkflowStep()
    data class SelectDropdown(val dropdownLabel: String, val optionValue: String) : WorkflowStep()
    data class TapMatch(val label: String, val optional: Boolean = false) : WorkflowStep()
    data class WaitForOtp(val prompt: String = "Confirmation code screen ready! Paste or type 6-digit OTP and tap Send OTP.") : WorkflowStep()
    object WaitForSuccess : WorkflowStep()
    data class WaitForUser(val prompt: String) : WorkflowStep()
}

data class GuidedTask(
    val title: String,
    val profile: FormProfile,
    val steps: List<WorkflowStep>
)

object TaskWorkflowFactory {

    const val DEFAULT_SIGNUP_URL = "https://www.instagram.com/accounts/emailsignup/"
    const val DEFAULT_LOGIN_URL = "https://www.instagram.com/accounts/login/"

    private val captchaKeywords = listOf(
        "captcha", "recaptcha", "hcaptcha", "verify you are human",
        "i'm not a robot", "i am not a robot", "security check",
        "prove you are human", "cloudflare", "turnstile"
    )

    private val successKeywords = listOf(
        "welcome to instagram",
        "turn on notifications",
        "save your login info"
    )

    fun createSignupHelperTask(url: String, profile: FormProfile): GuidedTask {
        val cleanUrl = url.trim().ifEmpty { DEFAULT_SIGNUP_URL }
        val steps = mutableListOf<WorkflowStep>(
            // 1. Open Firefox first, then skip Welcome -> Cancel default browser -> Not now
            WorkflowStep.LaunchFirefox,
            WorkflowStep.DismissFirefoxOnboarding,
            // 2. Paste full URL & load page (wait patiently if network is slow)
            WorkflowStep.OpenUrl(cleanUrl),
            WorkflowStep.WaitForPageLoad(
                expectedKeywords = listOf("mobile number", "email", "instagram", "sign up", "meta"),
                maxWaitSeconds = 30
            ),
            // 3. Open 3-dot menu -> turn ON Desktop site -> wait for desktop form to load
            WorkflowStep.EnableDesktopSite,
            WorkflowStep.WaitForPageLoad(
                expectedKeywords = listOf("full name", "username", "password", "date of birth", "submit"),
                maxWaitSeconds = 30
            ),
            // 4. Fill Mobile/Email, Password, Full Name, Username one by one
            WorkflowStep.AutoFillFieldsSequential("desktop sign-up form")
        )

        // 5. Select Date of Birth dropdowns (Year -> Month -> Day)
        if (profile.birthYear.isNotBlank()) {
            steps.add(WorkflowStep.SelectDropdown("Year", profile.birthYear.trim()))
        }
        if (profile.birthMonth.isNotBlank()) {
            steps.add(WorkflowStep.SelectDropdown("Month", profile.birthMonth.trim()))
        }
        if (profile.birthDay.isNotBlank()) {
            steps.add(WorkflowStep.SelectDropdown("Day", profile.birthDay.trim()))
        }

        // 6. Tap Submit / Next, then wait patiently (slow network safe) for Confirmation Code screen
        steps.add(WorkflowStep.TapMatch("Submit", optional = true))
        steps.add(WorkflowStep.TapMatch("Next", optional = true))
        steps.add(
            WorkflowStep.WaitForPageLoad(
                expectedKeywords = listOf("confirmation code", "6-digit", "didn't get the code"),
                maxWaitSeconds = 35
            )
        )

        // 7. Pause for user to paste/type OTP in the floating dock -> Send OTP taps Continue -> watch for Success!
        steps.add(
            WorkflowStep.WaitForOtp(
                "Confirmation code screen ready! Tap 📋 Paste or type 6-digit OTP and tap Send OTP."
            )
        )
        steps.add(WorkflowStep.WaitForSuccess)

        return GuidedTask(
            title = "Guided Sign-Up",
            profile = profile,
            steps = steps
        )
    }

    fun createLoginHelperTask(url: String, profile: FormProfile): GuidedTask {
        val cleanUrl = url.trim().ifEmpty { DEFAULT_LOGIN_URL }
        return GuidedTask(
            title = "Guided Login",
            profile = profile,
            steps = listOf(
                WorkflowStep.LaunchFirefox,
                WorkflowStep.DismissFirefoxOnboarding,
                WorkflowStep.OpenUrl(cleanUrl),
                WorkflowStep.WaitForPageLoad(listOf("password", "log in", "instagram"), maxWaitSeconds = 30),
                WorkflowStep.EnableDesktopSite,
                WorkflowStep.WaitForPageLoad(listOf("password", "log in"), maxWaitSeconds = 30),
                WorkflowStep.AutoFillFieldsSequential("login form"),
                WorkflowStep.TapMatch("Log in", optional = true),
                WorkflowStep.WaitForOtp("If OTP is asked, paste/type it in the dock and tap Send OTP."),
                WorkflowStep.WaitForSuccess
            )
        )
    }

    fun detectCaptchaOnScreen(elements: List<ScreenElement>): Boolean {
        return elements.any { el ->
            val combined = "${el.label} ${el.hint} ${el.viewId}".lowercase(Locale.US)
            captchaKeywords.any { kw -> combined.contains(kw) }
        }
    }

    fun detectSuccessOnScreen(elements: List<ScreenElement>): Boolean {
        return elements.any { el ->
            val combined = "${el.label} ${el.hint}".lowercase(Locale.US)
            successKeywords.any { kw -> combined.contains(kw) }
        }
    }

    /**
     * Classifies a visible editable field on a webpage into a known form field type
     * using offline keyword matching on label, hint, and viewId.
     */
    fun classifyEditableField(element: ScreenElement): FieldKind? {
        if (!element.isEditable) return null
        val text = "${element.label} ${element.hint} ${element.viewId}".lowercase(Locale.US)
        return when {
            text.contains("otp") || text.contains("verification") ||
                text.contains("confirmation code") || text.contains("security code") ||
                text.contains("6-digit") || text.contains("enter code") -> FieldKind.OTP_CODE
            text.contains("password") || text.contains("passcode") -> FieldKind.PASSWORD
            text.contains("email") || text.contains("e-mail") ||
                text.contains("mobile number or email") -> FieldKind.EMAIL
            text.contains("username") || text.contains("user name") || text.contains("handle") -> FieldKind.USERNAME
            text.contains("full name") || text.contains("your name") || text.contains("first name") ||
                text.trim() == "name" -> FieldKind.FULL_NAME
            text.contains("phone") || text.contains("mobile") || text.contains("number") -> FieldKind.PHONE
            else -> null
        }
    }

    fun valueForKind(profile: FormProfile, kind: FieldKind): String {
        return when (kind) {
            FieldKind.FULL_NAME -> profile.fullName
            FieldKind.USERNAME -> profile.username
            FieldKind.EMAIL -> profile.email.ifBlank { profile.phone }
            FieldKind.PHONE -> profile.phone.ifBlank { profile.email }
            FieldKind.PASSWORD -> profile.password
            FieldKind.OTP_CODE -> ""
        }
    }
}
