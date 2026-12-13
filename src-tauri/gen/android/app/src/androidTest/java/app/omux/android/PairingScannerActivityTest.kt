package app.omux.android

import android.Manifest
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.runners.Enclosed
import org.junit.runner.RunWith

private const val PERMISSION_DIALOG_TIMEOUT_MS = 5_000L
private const val FINISH_TIMEOUT_MS = 5_000L
private const val PERMISSION_DENY_BUTTON_ID =
    "com.android.permissioncontroller:id/permission_deny_button"
private const val PERMISSION_DENY_AND_DONT_ASK_AGAIN_BUTTON_ID =
    "com.android.permissioncontroller:id/permission_deny_and_dont_ask_again_button"

@RunWith(Enclosed::class)
class PairingScannerActivityTest {
    @RunWith(AndroidJUnit4::class)
    class GrantedPermissionTest {
        @get:Rule
        val grantCameraPermission: GrantPermissionRule =
            GrantPermissionRule.grant(Manifest.permission.CAMERA)

        @Test
        fun showsCloseAndPhotosAndCloseFinishesScanner() {
            ActivityScenario.launch(PairingScannerActivity::class.java).use { scenario ->
                onView(withText("Close")).check(matches(isDisplayed()))
                onView(withText("Photos")).check(matches(isDisplayed()))
                onView(withText("Close")).perform(click())
                assertFinished(scenario)
            }
        }
    }

    @RunWith(AndroidJUnit4::class)
    class DeniedPermissionTest {
        @Test
        fun deniedCameraPermissionOffersTryAgainAndPhotos() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val device = UiDevice.getInstance(instrumentation)
            val targetPackage = instrumentation.targetContext.packageName

            ActivityScenario.launch(PairingScannerActivity::class.java).use {
                denyCameraPermissionDialog(device, targetPackage)

                onView(withText("Camera access is off. Try again, or choose a QR code from Photos."))
                    .check(matches(isDisplayed()))
                onView(withText("Try again")).check(matches(isDisplayed()))
                onView(withText("Photos")).check(matches(isDisplayed()))
            }
        }

        @Test
        fun permanentlyDeniedCameraPermissionOffersOpenSettingsAndCloseReturns() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val device = UiDevice.getInstance(instrumentation)
            val targetPackage = instrumentation.targetContext.packageName

            ActivityScenario.launch(PairingScannerActivity::class.java).use { scenario ->
                denyCameraPermissionDialog(device, targetPackage)

                onView(withText("Try again")).check(matches(isDisplayed()))
                onView(withText("Try again")).perform(click())
                denyCameraPermissionDialog(device, targetPackage)

                onView(
                    withText(
                        "Camera access is off and can't be asked for again here. " +
                            "Open Settings to allow the camera, or choose a QR code from Photos.",
                    ),
                ).check(matches(isDisplayed()))
                onView(withText("Open settings")).check(matches(isDisplayed()))
                onView(withText("Photos")).check(matches(isDisplayed()))

                onView(withText("Close")).perform(click())
                assertFinished(scenario)
            }
        }
    }
}

private fun denyCameraPermissionDialog(device: UiDevice, targetPackage: String) {
    val denyButton = waitForAny(
        device,
        PERMISSION_DIALOG_TIMEOUT_MS,
        By.res(PERMISSION_DENY_BUTTON_ID),
        By.res(PERMISSION_DENY_AND_DONT_ASK_AGAIN_BUTTON_ID),
        By.text("Don't allow"),
        By.text("Don\u2019t allow"),
    )
    assertNotNull("Expected camera permission deny button", denyButton)
    denyButton!!.click()
    device.wait(Until.hasObject(By.pkg(targetPackage)), PERMISSION_DIALOG_TIMEOUT_MS)
    device.waitForIdle()
}

private fun waitForAny(
    device: UiDevice,
    timeoutMs: Long,
    vararg selectors: BySelector,
): UiObject2? {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    while (true) {
        for (selector in selectors) {
            val found = device.findObject(selector)
            if (found != null) return found
        }
        val remaining = deadline - SystemClock.uptimeMillis()
        if (remaining <= 0L) return null
        val waited = device.wait(Until.findObject(selectors[0]), minOf(remaining, 250L))
        if (waited != null) return waited
    }
}

private fun assertFinished(scenario: ActivityScenario<PairingScannerActivity>) {
    val deadline = SystemClock.uptimeMillis() + FINISH_TIMEOUT_MS
    while (scenario.state != Lifecycle.State.DESTROYED && SystemClock.uptimeMillis() < deadline) {
        SystemClock.sleep(50L)
    }
    assertEquals(Lifecycle.State.DESTROYED, scenario.state)
}
