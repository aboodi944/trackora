package com.example

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import com.example.ui.screens.AssetLabel
import com.example.ui.screens.labelPaper
import com.example.data.AssetEntity
import com.example.data.CustodyEvent
import com.example.ui.screens.CustodyDocument
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Use only on a fresh, isolated emulator with no backend. Never touch existing inventory. */
class OfflineEmulatorTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun isolated() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolated") == "yes")
        assertTrue(BuildConfig.DEBUG)
        assertFalse(BuildConfig.LEGACY_CONFIGURED)
        assertEquals("com.trackora.itassets.debug", ui.activity.packageName)
    }

    private fun node(tag: String) = ui.onNodeWithTag(tag)

    // Android 10+ only lets the focused app read the clipboard, and the text selection toolbar can
    // hold focus for a moment. Read it with the test runner's shell permission so a real copy is
    // never missed; the app itself still has to perform the copy.
    private fun readClipboard(clipboard: android.content.ClipboardManager): String? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.adoptShellPermissionIdentity("android.permission.READ_CLIPBOARD_IN_BACKGROUND")
        return try {
            ui.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }
        } catch (_: SecurityException) {
            null
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }
    private fun waitForTag(tag: String) {
        ui.waitUntil(20000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }
    }

    private fun checkInventory() {
        waitForTag("home_overview_card")
        node("nav_assets").performClick()
        waitForTag("asset_item_EMU-701")
        node("asset_item_EMU-701").performClick()
        waitForTag("detail_serial_value")
        node("detail_serial_value").assertTextEquals("000719")
    }

    @Test fun blankFormAndOfflineCreate() {
        isolated()
        waitForTag("home_empty_card")
        node("nav_settings").performClick()
        waitForTag("settings_pending_mutations")
        for (label in listOf(R.string.debug_guest_import, R.string.guest_restore_action)) {
            ui.onNodeWithText(ui.activity.getString(label), useUnmergedTree = true).assertDoesNotExist()
        }
        node("nav_home").performClick()
        waitForTag("home_empty_card")
        node("home_add_asset_button").performClick()
        waitForTag("input_asset_tag")
        // Sections must be reachable on the real phone, not merely represented in a preview.
        ui.onNodeWithText(ui.activity.getString(R.string.asset_form_identity)).assertIsDisplayed()
        node("scan_tag").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        node("input_location").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(ui.activity.getString(R.string.asset_form_organization)).performScrollTo().assertIsDisplayed()
        node("save_asset_button").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val values = mapOf("input_asset_tag" to "EMU-701", "input_manufacturer" to "Test",
            "input_model" to "Offline", "input_serial" to "000719", "input_location" to "Lab")
        for (field in values.keys) {
            assertEquals("", node(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
        node("save_asset_button").performScrollTo().performClick()
        for (id in listOf(R.string.error_tag_required, R.string.error_manufacturer_required, R.string.error_model_required)) {
            val message = ui.activity.getString(id)
            ui.waitUntil(10000) { ui.onAllNodesWithText(message, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        }
        for ((field, value) in values) node(field).performScrollTo().performTextReplacement(value)
        node("save_asset_button").performScrollTo().performClick()
        checkInventory()
        assertTrue(ui.activity.getDatabasePath("trackora_2_inventory.db").isFile)
        assertFalse(ui.activity.getDatabasePath("trackora_native_v2.db").exists())
    }

    // Run in a second instrumentation process after force-stopping only the disposable app.
    @Test fun savedRecordAfterProcessRestart() {
        isolated()
        checkInventory()
    }

    @Test fun printDialogAndReadableQr() {
        isolated()
        checkInventory()
        node("print_label_button").performScrollTo().performClick()
        waitForTag("confirm_label_print")
        node("save_label_pdf").assertIsDisplayed()
        val context = ui.activity.applicationContext
        for (compact in listOf(false, true)) {
            val tag = if (compact) "أصل-٤٣" else "EMU-701"
            val item = AssetEntity("a", "default", tag, tag.lowercase(), "Test", "Offline", "000719",
                "Lab", "LAPTOP", "AVAILABLE", createdAt = 1, updatedAt = 1)
            val file = java.io.File.createTempFile("label", ".pdf", context.cacheDir)
            try {
                file.outputStream().use { output ->
                    AssetLabel(item, compact, 5).write(context, labelPaper(), output)
                }
                val pdf = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
                try {
                    assertEquals(1, pdf.pageCount)
                    val page = pdf.openPage(0)
                    try {
                        val side = if (compact) 310 else 460
                        val image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                        image.eraseColor(android.graphics.Color.WHITE)
                        page.render(image, null, android.graphics.Matrix().apply { setScale(4f, 4f) },
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pixels = IntArray(side * side)
                        image.getPixels(pixels, 0, side, 0, 0, side, side)
                        val source = RGBLuminanceSource(side, side, pixels)
                        assertEquals(tag, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
                        image.recycle()
                    } finally { page.close() }
                } finally { pdf.close() }
            } finally { file.delete() }
        }
        node("confirm_label_print").performClick()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.waitUntil(20000) {
            automation.rootInActiveWindow?.packageName?.toString() == "com.android.printspooler"
        }
        automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
    }

    @Test fun copySerialBetweenEditableFields() {
        isolated()
        checkInventory()
        node("edit_asset_button").performClick()
        waitForTag("input_serial")
        val serial = node("input_serial")
        serial.performScrollTo()
        val pixelsPerDp = ui.activity.resources.displayMetrics.density
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Android window focus is independent of Compose focus. Report only synthetic-emulator
        // focus metadata, including at the first destination-focus failure, not clipboard data.
        fun appWindowFocused(): Boolean = ui.runOnIdle { ui.activity.hasWindowFocus() }
        fun fieldFocused(field: SemanticsNodeInteraction): Boolean {
            val state = field.fetchSemanticsNode().config
            return state.contains(SemanticsProperties.Focused) && state[SemanticsProperties.Focused]
        }
        fun windowFocusEvidence(): String = try {
            val state = ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("dumpsys window")
            ).bufferedReader().useLines { lines ->
                lines.filter { line ->
                    listOf("mCurrentFocus=", "mFocusedApp=", "mTopFocusedDisplayId=",
                        "mInputMethodTarget=", "imeInputTarget", "imeLayeringTarget", "imeControlTarget")
                        .any { marker -> line.contains(marker) }
                }.take(12).joinToString(";") { it.trim() }
            }
            val root = automation.rootInActiveWindow
            "activePackage=${root?.packageName}; activeClass=${root?.className}; $state"
        } catch (failure: Exception) {
            "window diagnostic unavailable: ${failure.javaClass.simpleName}"
        }
        var launcherRecovered = false
        // The prior API35 runner proved an unrelated Nexus Launcher ANR was stealing the actual
        // window focus. Recover only that exact external dialog, only on the disposable emulator.
        // Never dismiss a Trackora or unidentified ANR, reset data, or manufacture clipboard text.
        fun recoverKnownLauncherAnr(): Boolean {
            if (launcherRecovered || appWindowFocused()) return false
            val evidence = windowFocusEvidence()
            val parts = evidence.split(';').map { it.trim() }
            val exactLauncherAnr = parts.any {
                it.startsWith("mCurrentFocus=Window{") &&
                    it.endsWith("Application Not Responding: com.google.android.apps.nexuslauncher}")
            }
            val trackoraIsTarget = parts.any {
                it.startsWith("mFocusedApp=ActivityRecord{") &&
                    it.contains(" com.trackora.itassets.debug/com.example.MainActivity ")
            }
            if (!parts.contains("activePackage=android") || !exactLauncherAnr || !trackoraIsTarget) {
                return false
            }
            assertTrue("Launcher recovery is restricted to a disposable Android emulator",
                android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
            launcherRecovered = true
            android.util.Log.w("TrackoraOfflineTest", "Recovering exact external launcher ANR: $evidence")
            ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("am force-stop --user current com.google.android.apps.nexuslauncher")
            ).bufferedReader().use { it.readText() }
            return true
        }
        fun awaitAppWindowFocus() {
            recoverKnownLauncherAnr()
            try {
                ui.waitUntil(8000) { appWindowFocused() }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                if (!recoverKnownLauncherAnr()) throw failure
                ui.waitUntil(8000) { appWindowFocused() }
            }
        }
        // Prove the app is genuinely focused before selecting text or sampling its screenshot.
        try {
            awaitAppWindowFocus()
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Serial editor never gained Android window focus: ${windowFocusEvidence()}", failure)
        }
        // Press inside the serial, above the supporting text. Do not synthesize selection.
        serial.performTouchInput {
            longClick(androidx.compose.ui.geometry.Offset(34f * pixelsPerDp, 32f * pixelsPerDp))
        }
        ui.waitUntil(8000) {
            val range = serial.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            range.min == 0 && range.max == 6
        }
        ui.waitForIdle()
        // Check the composited window, not just the underlying Compose semantics.
        // Exclude the navigation bar, keyboard and status bar. Never persist the image.
        val capture = requireNotNull(automation.takeScreenshot())
        val screen = try {
            requireNotNull(capture.copy(Bitmap.Config.ARGB_8888, false))
        } finally {
            capture.recycle()
        }
        try {
            var visible = 0
            var samples = 0
            for (y in screen.height / 8 until screen.height / 2 step 8) {
                for (x in screen.width / 10 until screen.width * 9 / 10 step 8) {
                    val pixel = screen.getPixel(x, y)
                    if (maxOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel),
                            android.graphics.Color.blue(pixel)) > 15) visible++
                    samples++
                }
            }
            assertTrue("Black screen during serial selection", visible * 2 > samples)
        } finally {
            screen.recycle()
        }
        // On a real Android device the clipboard write is asynchronous and can be dropped while the
        // emulator is busy. Repeat the user's copy action a few times; never seed the clipboard.
        val clipboard = ui.activity.getSystemService(android.content.ClipboardManager::class.java)
        var copied = false
        for (attempt in 1..3) {
            if (attempt > 1) {
                // A dropped clipboard write also collapses the selection: select the serial again.
                serial.performTouchInput {
                    longClick(androidx.compose.ui.geometry.Offset(34f * pixelsPerDp, 32f * pixelsPerDp))
                }
                ui.waitUntil(8000) {
                    val range = serial.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
                    range.min == 0 && range.max == 6
                }
            }
            serial.performSemanticsAction(SemanticsActions.CopyText) {
                assertTrue("Copy action was rejected", it())
            }
            copied = try {
                ui.waitUntil(8000) { readClipboard(clipboard) == "000719" }
                true
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) { false }
            if (copied) break
        }
        assertTrue("Serial never reached the clipboard", copied)
        val location = node("input_location")
        // Do not send a screen touch while another system window owns input. Wait for the
        // actual app window to regain focus, then route a touch to the visible editor.
        fun tapLocation(): String {
            // Bounds from semantics are clipped by the Compose viewport; a displayed node
            // may expose only its supporting text or a small strip during IME/scroll layout.
            // Keep the original field-interior target when usable, but calculate it from the
            // unclipped editor and sample the actual visible intersection in window coordinates.
            data class TouchGeometry(
                val bounds: androidx.compose.ui.geometry.Rect,
                val raw: androidx.compose.ui.geometry.Rect,
                val origin: IntArray,
                val frame: android.graphics.Rect
            ) {
                // The tagged single-line OutlinedTextField includes its supporting text.
                // Limit the target to the first 56dp of the raw field, above that text,
                // and keep an interior margin from the floating label and bottom border.
                val editor = androidx.compose.ui.geometry.Rect(
                    raw.left, raw.top + 8f * pixelsPerDp,
                    raw.right, minOf(raw.bottom, raw.top + 56f * pixelsPerDp)
                )
                val safe = androidx.compose.ui.geometry.Rect(
                    maxOf(bounds.left, editor.left, (frame.left - origin[0]).toFloat()),
                    maxOf(bounds.top, editor.top, (frame.top - origin[1]).toFloat()),
                    minOf(bounds.right, editor.right, (frame.right - origin[0]).toFloat()),
                    minOf(bounds.bottom, editor.bottom, (frame.bottom - origin[1]).toFloat())
                )
                // Require a usable interior, not a one-pixel intersection. The original
                // 34dp × 32dp offset required at least this much visible space.
                val usable = safe.width > 34f * pixelsPerDp && safe.height > 32f * pixelsPerDp
                val point = if (usable) androidx.compose.ui.geometry.Offset(
                    (raw.left + 34f * pixelsPerDp).coerceIn(safe.left + 4f * pixelsPerDp, safe.right - 4f * pixelsPerDp),
                    (raw.top + 32f * pixelsPerDp).coerceIn(safe.top + 4f * pixelsPerDp, safe.bottom - 4f * pixelsPerDp)
                ) else null
                fun describe() = "bounds=$bounds raw=$raw editor=$editor safe=$safe point=$point " +
                    "origin=${origin.contentToString()} visibleFrame=$frame density=$pixelsPerDp"
            }
            fun measure(): TouchGeometry {
                val field = location.fetchSemanticsNode()
                return ui.runOnIdle {
                    val decor = ui.activity.window.decorView
                    val onScreen = IntArray(2)
                    val inWindow = IntArray(2)
                    decor.getLocationOnScreen(onScreen)
                    decor.getLocationInWindow(inWindow)
                    val visible = android.graphics.Rect()
                    decor.getWindowVisibleDisplayFrame(visible)
                    val position = field.positionInWindow
                    val raw = androidx.compose.ui.geometry.Rect(
                        position.x, position.y,
                        position.x + field.size.width, position.y + field.size.height
                    )
                    TouchGeometry(field.boundsInWindow, raw,
                        intArrayOf(onScreen[0] - inWindow[0], onScreen[1] - inWindow[1]), visible)
                }
            }
            var lastMeasurement: TouchGeometry? = null
            val measured = try {
                location.performScrollTo()
                ui.waitUntil(8000) {
                    measure().also { lastMeasurement = it }.usable
                }
                location.assertIsDisplayed()
                measure().also { lastMeasurement = it }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                // Do not enter the existing post-injection keyboard Next fallback
                // if a real touch has not even been possible.
                throw AssertionError(
                    "No usable visible destination editor: ${lastMeasurement?.describe() ?: "not measured"}", failure
                )
            }
            val point = measured.point ?: throw AssertionError(
                "Destination geometry changed before touch: ${measured.describe()}"
            )
            val x = point.x + measured.origin[0]
            val y = point.y + measured.origin[1]
            val geometry = "${measured.describe()} touch=($x,$y)"
            assertTrue("Destination touch must be inside the visible editor: $geometry",
                measured.bounds.contains(point) && measured.editor.contains(point) && measured.safe.contains(point))
            assertTrue("Destination lies outside visible window: $geometry",
                measured.frame.contains(x.toInt(), y.toInt()))
            if (!appWindowFocused()) {
                throw AssertionError("App lost Android focus before destination touch: ${windowFocusEvidence()}")
            }
            val downTime = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(
                    downTime, android.os.SystemClock.uptimeMillis(), action, x, y, 0
                )
                try {
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    assertTrue("Android rejected destination touch: $geometry", automation.injectInputEvent(event, true))
                } finally {
                    event.recycle()
                }
            }
            ui.waitForIdle()
            return geometry
        }
        val focusBeforeDestinationTap = windowFocusEvidence()
        var touchGeometry = "not injected"
        var firstFocusFailure: String? = null
        try {
            awaitAppWindowFocus()
            touchGeometry = tapLocation()
            // Android input injection returns before every resulting focus change is observable.
            ui.waitUntil(8000) { appWindowFocused() && fieldFocused(location) }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            firstFocusFailure = "initial destination focus timed out: appFocused=${appWindowFocused()} " +
                "serialFocused=${fieldFocused(serial)} locationFocused=${fieldFocused(location)} " +
                "geometry=[$touchGeometry] before=[$focusBeforeDestinationTap] now=[${windowFocusEvidence()}]"
            // If the app and source genuinely still have focus, use the real serial field's
            // existing keyboard Next action (moveFocus Down), not a synthetic focus assignment.
            if (!appWindowFocused() || !fieldFocused(serial)) {
                throw AssertionError(firstFocusFailure, failure)
            }
            serial.performImeAction()
            try {
                ui.waitUntil(8000) { appWindowFocused() && fieldFocused(location) }
            } catch (nextFailure: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("$firstFocusFailure; keyboard Next failed: ${windowFocusEvidence()}", nextFailure)
            }
        } catch (failure: AssertionError) {
            throw AssertionError(
                "Destination touch failed: geometry=[$touchGeometry] before=[$focusBeforeDestinationTap] " +
                    "now=[${windowFocusEvidence()}]", failure
            )
        }
        location.assertIsFocused()
        location.performTextClearance()
        ui.waitUntil(8000) {
            val state = location.fetchSemanticsNode().config
            state[SemanticsProperties.EditableText].text.isEmpty() &&
                state[SemanticsProperties.Focused] &&
                state.contains(SemanticsActions.PasteText)
        }
        assertEquals("Copied serial was lost before paste", "000719",
            readClipboard(clipboard))
        // Android's clipboard access is focus-gated. The shell-assisted read above proves copy,
        // but not that the app can read its clip. Wait for the actual destination and an ordinary
        // (non-shell) clipboard read before invoking Paste; never swallow a focus timeout.
        fun clipboardReadyInApp(): Boolean = ui.runOnIdle {
            ui.activity.hasWindowFocus() && try {
                clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "000719"
            } catch (_: SecurityException) {
                false
            }
        }
        fun destinationReady(): Boolean {
            val state = location.fetchSemanticsNode().config
            return state.contains(SemanticsProperties.Focused) &&
                state[SemanticsProperties.Focused] && state.contains(SemanticsActions.PasteText)
        }
        var pasted = false
        for (attempt in 1..3) {
            // If the ordinary clipboard read is not ready after clearing, explicitly touch the
            // destination again rather than using a semantic focus change or clipboard privilege.
            try {
                if (attempt > 1 || !clipboardReadyInApp()) {
                    awaitAppWindowFocus()
                    touchGeometry = tapLocation()
                }
                ui.waitUntil(8000) { destinationReady() && clipboardReadyInApp() }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                val windowFocused = ui.runOnIdle { ui.activity.hasWindowFocus() }
                val diagnostic = "Paste not ready: attempt=$attempt windowFocused=$windowFocused " +
                    "destinationReady=${destinationReady()} appClipboardReady=${clipboardReadyInApp()} " +
                    "initialFocusFailure=[$firstFocusFailure] geometry=[$touchGeometry] " +
                    "beforeDestinationTap=[$focusBeforeDestinationTap] now=[${windowFocusEvidence()}]"
                if (attempt == 3) throw AssertionError(diagnostic, failure)
                android.util.Log.w("TrackoraOfflineTest", diagnostic)
                continue
            } catch (failure: AssertionError) {
                throw AssertionError("Paste destination touch failed: initialFocusFailure=[$firstFocusFailure] " +
                    "geometry=[$touchGeometry] now=[${windowFocusEvidence()}]", failure)
            }
            location.performSemanticsAction(SemanticsActions.PasteText) {
                assertTrue("Paste action was rejected", it())
            }
            pasted = try {
                ui.waitUntil(8000) {
                    location.fetchSemanticsNode().config[SemanticsProperties.EditableText].text == "000719"
                }
                true
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) { false }
            if (pasted) break
        }
        if (!pasted) {
            android.util.Log.w(
                "TrackoraOfflineTest",
                "Paste action accepted but expected text absent: destinationReady=${destinationReady()} " +
                    "appClipboardReady=${clipboardReadyInApp()}"
            )
        }
        assertTrue("Paste never inserted the copied serial", pasted)
        assertEquals("000719", serial.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test fun savedViewLoadsAndRestoresOnRealAndroid() {
        isolated()
        waitForTag("home_overview_card")
        node("nav_assets").performClick()
        waitForTag("asset_item_EMU-701")
        val search = node("search_asset_input")
        search.performTextReplacement("EMU-701")
        waitForTag("asset_item_EMU-701")
        val name = "Emulator-" + java.util.UUID.randomUUID().toString().take(8)
        fun openViews() {
            node("saved_views_button").performScrollTo().performClick()
            waitForTag("saved_views_dialog")
            ui.onNodeWithTag("saved_views_dialog").assertIsDisplayed()
        }
        openViews()
        try {
            ui.waitUntil(20000) { ui.onAllNodes(hasTestTag("saved_view_name") and isEnabled()).fetchSemanticsNodes().size == 1 }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val dialogCount = ui.onAllNodesWithTag("saved_views_dialog", useUnmergedTree = true).fetchSemanticsNodes().size
            val inputCount = ui.onAllNodesWithTag("saved_view_name", useUnmergedTree = true).fetchSemanticsNodes().size
            val enabledCount = ui.onAllNodes(hasTestTag("saved_view_name") and isEnabled(), useUnmergedTree = true).fetchSemanticsNodes().size
            val loadingText = ui.activity.getString(R.string.saved_views_loading)
            val loadingCount = ui.onAllNodesWithText(loadingText, useUnmergedTree = true).fetchSemanticsNodes().size
            val storageErrorCount = ui.onAllNodesWithTag("saved_view_error", useUnmergedTree = true).fetchSemanticsNodes().size
            throw AssertionError("Saved Views initial load timed out: dialog=$dialogCount input=$inputCount enabled=$enabledCount loading=$loadingCount error=$storageErrorCount", failure)
        }
        val nameField = node("saved_view_name")
        nameField.performScrollTo().assertIsDisplayed().performTextReplacement(name)
        // Wait for the actual text and enabled Save action, not just the dialog's initial load.
        ui.waitUntil(20000) {
            nameField.fetchSemanticsNode().config[SemanticsProperties.EditableText].text == name &&
                ui.onAllNodes(hasTestTag("saved_view_save") and isEnabled()).fetchSemanticsNodes().size == 1
        }
        val save = node("saved_view_save")
        save.performScrollTo().assertIsDisplayed().assertIsEnabled()
        assertEquals(name, nameField.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        save.performSemanticsAction(SemanticsActions.OnClick) { action ->
            assertTrue("Saved Views Save action must be handled", action())
        }
        try {
            ui.waitUntil(20000) {
                if (ui.onAllNodesWithTag("saved_view_error").fetchSemanticsNodes().isNotEmpty()) {
                    throw AssertionError("Saved Views returned an error after the enabled Save action")
                }
                ui.onAllNodes(hasTestTag("saved_view_apply_$name") and isEnabled()).fetchSemanticsNodes().size == 1
            }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val inputEnabled = ui.onAllNodes(hasTestTag("saved_view_name") and isEnabled()).fetchSemanticsNodes().size
            val saveEnabled = ui.onAllNodes(hasTestTag("saved_view_save") and isEnabled()).fetchSemanticsNodes().size
            val savedPresent = ui.onAllNodesWithTag("saved_view_apply_$name").fetchSemanticsNodes().size
            throw AssertionError("Saved Views Save timed out: inputEnabled=$inputEnabled saveEnabled=$saveEnabled savedPresent=$savedPresent", failure)
        }
        ui.onNodeWithText(ui.activity.getString(R.string.saved_views_close)).performClick()
        search.performTextReplacement("not-present-fixture")
        ui.waitUntil(20000) { ui.onAllNodesWithTag("asset_item_EMU-701").fetchSemanticsNodes().isEmpty() }
        openViews()
        try {
            ui.waitUntil(20000) { ui.onAllNodes(hasTestTag("saved_view_apply_$name") and isEnabled()).fetchSemanticsNodes().size == 1 }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val present = ui.onAllNodesWithTag("saved_view_apply_$name", useUnmergedTree = true).fetchSemanticsNodes().size
            val loading = ui.onAllNodesWithText(ui.activity.getString(R.string.saved_views_loading), useUnmergedTree = true).fetchSemanticsNodes().size
            val empty = ui.onAllNodesWithText(ui.activity.getString(R.string.saved_views_empty), useUnmergedTree = true).fetchSemanticsNodes().size
            val errors = ui.onAllNodesWithTag("saved_view_error", useUnmergedTree = true).fetchSemanticsNodes().size
            val dialogs = ui.onAllNodesWithTag("saved_views_dialog", useUnmergedTree = true).fetchSemanticsNodes().size
            throw AssertionError("Saved Views reopen timed out: dialogs=$dialogs present=$present loading=$loading empty=$empty error=$errors", failure)
        }
        node("saved_view_apply_$name").performScrollTo().performClick()
        waitForTag("asset_item_EMU-701")
        assertEquals("EMU-701", search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        // Remove only this synthetic view from the disposable 2.0 workspace.
        openViews()
        ui.waitUntil(20000) { ui.onAllNodes(hasTestTag("saved_view_remove_$name") and isEnabled()).fetchSemanticsNodes().size == 1 }
        node("saved_view_remove_$name").performScrollTo().performClick()
        ui.waitUntil(20000) { ui.onAllNodesWithTag("saved_view_apply_$name").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithText(ui.activity.getString(R.string.saved_views_close)).performClick()
    }

    @Test fun signedCustodyDocumentProducesReadablePdf() {
        isolated()
        val signature = "0.1,0.2;0.3,0.4;0.8,0.7"
        val brandBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
        val brandBytes = ByteArrayOutputStream().also { brandBitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        brandBitmap.recycle()
        val brand = android.util.Base64.encodeToString(brandBytes, android.util.Base64.NO_WRAP)
        val event = CustodyEvent("account_fixture", "event-1", CustodyEvent.ASSIGN,
            "asset-1", "LT-0007", "00007", "person-1", "Fixture Employee", "E-01",
            "Good", "Charger included", signature, "IT Supervisor", signature, 1_800_000_000_000,
            brandingName = "Fixture Business", brandingLogoPngBase64 = brand)
        val output = ByteArrayOutputStream()
        CustodyDocument.write(event, output)
        val bytes = output.toByteArray()
        assertTrue(bytes.size > 1_000)
        assertEquals("%PDF", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        val file = java.io.File.createTempFile("custody", ".pdf", ui.activity.cacheDir)
        try {
            file.writeBytes(bytes)
            val pdf = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
            try { assertEquals(1, pdf.pageCount) } finally { pdf.close() }
        } finally { file.delete() }

        val first = event.copy(batchId = "test-batch")
        val second = first.copy(id = "event-2", assetId = "asset-2", assetTag = "LT-0008", serialNumber = "00008")
        val batch = com.example.ui.screens.BatchCustodyDocument.prepare(first.workspaceId, "test-batch", listOf(second, first))
        val batchFile = java.io.File.createTempFile("custody-batch", ".pdf", ui.activity.cacheDir)
        try {
            batchFile.outputStream().use { com.example.ui.screens.BatchCustodyDocument.write(batch, it) }
            val pdf = PdfRenderer(ParcelFileDescriptor.open(batchFile, ParcelFileDescriptor.MODE_READ_ONLY))
            try {
                assertEquals(2, pdf.pageCount)
                for (i in 0 until pdf.pageCount) {
                    pdf.openPage(i).use { page ->
                        val bitmap = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            var visibleInk = 0
                            for (y in 30 until bitmap.height - 20 step 3) for (x in 35 until bitmap.width - 35 step 3) {
                                val pixel = bitmap.getPixel(x, y)
                                if (android.graphics.Color.red(pixel) < 150 && android.graphics.Color.green(pixel) < 150) visibleInk++
                            }
                            assertTrue("Blank batch PDF page", visibleInk > 50)
                        } finally { bitmap.recycle() }
                    }
                }
            } finally { pdf.close() }
        } finally { batchFile.delete() }
    }

    @Test fun languagePickerUpdatesNavigationAndSurvivesRecreation() {
        isolated()
        val context = ui.activity.applicationContext
        val originalTag = com.example.ui.AppLanguage.current(context)
        val systemHome = ui.activity.getString(R.string.nav_home)
        val systemDirection = ui.activity.resources.configuration.layoutDirection
        fun select(tag: String) {
            waitForTag("nav_settings")
            node("nav_settings").performClick()
            val option = "language_" + tag.ifEmpty { "system" }
            waitForTag(option)
            node(option).performScrollTo().performClick()
        }
        fun assertLanguage(tag: String, label: String, direction: Int) {
            ui.waitUntil(20000) {
                ui.onAllNodes(hasTestTag("nav_home") and hasText(label)).fetchSemanticsNodes().size == 1
            }
            node("nav_home").assertTextEquals(label)
            assertEquals(label, ui.activity.getString(R.string.nav_home))
            assertEquals(direction, ui.activity.resources.configuration.layoutDirection)
            assertEquals(tag, com.example.ui.AppLanguage.current(ui.activity))
        }
        try {
            val translations = listOf("ar" to "الرئيسية", "fa" to "خانه", "es" to "Inicio",
                "fr" to "Accueil", "ja" to "ホーム", "en" to "Home")
            for ((tag, label) in translations) {
                select(tag)
                val direction = if (tag == "ar" || tag == "fa") android.view.View.LAYOUT_DIRECTION_RTL
                    else android.view.View.LAYOUT_DIRECTION_LTR
                assertLanguage(tag, label, direction)
                if (tag == "ar") {
                    // The selected app locale is retained through an additional host recreation.
                    ui.activityRule.scenario.recreate()
                    assertLanguage(tag, label, direction)
                }
            }
            select("")
            assertLanguage("", systemHome, systemDirection)
        } finally {
            // Only isolated debug test state is touched, including on assertion failure.
            ui.runOnIdle { com.example.ui.AppLanguage.set(context, originalTag) }
        }
    }

}
