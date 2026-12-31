package com.foxassist.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCommandEngineTest {

    @Test
    fun parseQuickBrowserCommands() {
        assertEquals(ParsedCommand.Back, OfflineCommandEngine.parse("back"))
        assertEquals(ParsedCommand.Reload, OfflineCommandEngine.parse("refresh"))
        assertEquals(ParsedCommand.OpenTabs, OfflineCommandEngine.parse("tabs"))
        assertEquals(ParsedCommand.NewTab, OfflineCommandEngine.parse("new tab"))
        assertEquals(ParsedCommand.FocusUrlBar, OfflineCommandEngine.parse("url bar"))
        assertEquals(ParsedCommand.OpenFirefox, OfflineCommandEngine.parse("open firefox"))
        assertEquals(ParsedCommand.Scroll(ScrollDirection.DOWN), OfflineCommandEngine.parse("scroll down"))
        assertEquals(ParsedCommand.Scroll(ScrollDirection.UP), OfflineCommandEngine.parse("up"))
    }

    @Test
    fun parseTapCommands() {
        assertEquals(ParsedCommand.TapByIndex(3), OfflineCommandEngine.parse("3"))
        assertEquals(ParsedCommand.TapByIndex(2), OfflineCommandEngine.parse("tap 2"))
        assertEquals(ParsedCommand.TapByIndex(5), OfflineCommandEngine.parse("click #5"))
        assertEquals(ParsedCommand.TapByText("Sign in"), OfflineCommandEngine.parse("tap Sign in"))
        assertEquals(ParsedCommand.TapByText("Downloads"), OfflineCommandEngine.parse("Downloads"))
    }

    @Test
    fun parseTypeAndNavigateCommands() {
        assertEquals(
            ParsedCommand.TypeText("hello world", null, false),
            OfflineCommandEngine.parse("type hello world")
        )
        assertEquals(
            ParsedCommand.TypeText("secret123", "password", true),
            OfflineCommandEngine.parse("type secret123 into password and enter")
        )
        assertEquals(
            ParsedCommand.Navigate("youtube.com", isSearch = false),
            OfflineCommandEngine.parse("go to youtube.com")
        )
        assertEquals(
            ParsedCommand.Navigate("firefox tips", isSearch = true),
            OfflineCommandEngine.parse("search firefox tips")
        )
        assertEquals(
            ParsedCommand.Navigate("mozilla.org", isSearch = false),
            OfflineCommandEngine.parse("mozilla.org")
        )
    }

    @Test
    fun fuzzyElementMatchingWorksOffline() {
        val elements = listOf(
            ScreenElement(index = 1, label = "Search or enter address", isClickable = true, isEditable = true),
            ScreenElement(index = 2, label = "Sign in", isClickable = true),
            ScreenElement(index = 3, label = "Download APK", isClickable = true),
            ScreenElement(index = 4, label = "Settings", isClickable = true)
        )

        val exact = OfflineCommandEngine.findBestMatch("sign in", elements)
        assertNotNull(exact)
        assertEquals(2, exact?.index)

        val typo = OfflineCommandEngine.findBestMatch("setings", elements)
        assertNotNull(typo)
        assertEquals(4, typo?.index)

        val partial = OfflineCommandEngine.findBestMatch("download", elements)
        assertNotNull(partial)
        assertEquals(3, partial?.index)

        val editableOnly = OfflineCommandEngine.findBestMatch("search", elements, requireEditable = true)
        assertTrue(editableOnly?.isEditable == true)

        val unrelated = OfflineCommandEngine.findBestMatch("zzzzzzzz", elements)
        assertNull(unrelated)
    }

    @Test
    fun parseGuidedTaskAndOtpCommands() {
        assertEquals(ParsedCommand.FillForm, OfflineCommandEngine.parse("fill form"))
        assertEquals(ParsedCommand.FillField(FieldKind.EMAIL), OfflineCommandEngine.parse("fill email"))
        assertEquals(ParsedCommand.FillField(FieldKind.PASSWORD), OfflineCommandEngine.parse("fill password"))
        assertEquals(ParsedCommand.EnterOtp("482910"), OfflineCommandEngine.parse("otp 482 910"))
        assertEquals(ParsedCommand.ContinueTask, OfflineCommandEngine.parse("continue"))
        assertEquals(ParsedCommand.StopTask, OfflineCommandEngine.parse("stop task"))
        assertEquals(ParsedCommand.DescribeScreen, OfflineCommandEngine.parse("where am i"))
    }

    @Test
    fun classifyFieldsAndDetectCaptcha() {
        val emailEl = ScreenElement(index = 1, label = "", hint = "Mobile Number or Email", isEditable = true)
        val passEl = ScreenElement(index = 2, label = "Password", isEditable = true)
        val otpEl = ScreenElement(index = 3, label = "Confirmation Code", isEditable = true)
        val captchaEl = ScreenElement(index = 4, label = "I'm not a robot", isClickable = true)

        assertEquals(FieldKind.EMAIL, TaskWorkflowFactory.classifyEditableField(emailEl))
        assertEquals(FieldKind.PASSWORD, TaskWorkflowFactory.classifyEditableField(passEl))
        assertEquals(FieldKind.OTP_CODE, TaskWorkflowFactory.classifyEditableField(otpEl))
        assertTrue(TaskWorkflowFactory.detectCaptchaOnScreen(listOf(emailEl, captchaEl)))
    }

    @Test
    fun parseDesktopAndDobDropdownCommands() {
        assertEquals(ParsedCommand.DesktopSite, OfflineCommandEngine.parse("desktop"))
        assertEquals(ParsedCommand.DesktopSite, OfflineCommandEngine.parse("desktop site"))
        assertEquals(ParsedCommand.SelectOption("Year", "2007"), OfflineCommandEngine.parse("year 2007"))
        assertEquals(ParsedCommand.SelectOption("Month", "July"), OfflineCommandEngine.parse("select month July"))
        assertEquals(ParsedCommand.SelectOption("Day", "15"), OfflineCommandEngine.parse("day 15"))

        val profile = FormProfile(
            fullName = "Test User",
            username = "testuser99",
            email = "test@example.com",
            password = "secret",
            birthDay = "15",
            birthMonth = "July",
            birthYear = "2005"
        )
        val task = TaskWorkflowFactory.createSignupHelperTask("", profile)
        assertTrue(task.steps.any { it is WorkflowStep.EnableDesktopSite })
        assertTrue(task.steps.any { it == WorkflowStep.SelectDropdown("Year", "2005") })
        assertTrue(task.steps.any { it == WorkflowStep.SelectDropdown("Month", "July") })
        assertTrue(task.steps.any { it == WorkflowStep.SelectDropdown("Day", "15") })
    }
}
