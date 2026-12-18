package com.omniplayer

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.media.AudioManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvPlayerActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IptvPlayerGestureUiTest {
    @Test fun fullscreenVerticalSwipeChangesAppVolumeWithoutChangingSystemVolume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val initialSystemVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val intent = Intent(context, IptvPlayerActivity::class.java)
            .putExtra("channel-name", "Gesture fixture")
            .putExtra("channel-url", "https://media.example/live-gesture-fixture.m3u8")
            .putExtra("channel-id", "live-gesture-fixture")
        val scenario = ActivityScenario.launch<IptvPlayerActivity>(intent)
        try {
            clickNode(ui, "\u5168\u5c4f")
            val rotationDeadline = SystemClock.elapsedRealtime() + 8_000L
            var isLandscape = false
            while (!isLandscape && SystemClock.elapsedRealtime() < rotationDeadline) {
                scenario.onActivity { activity ->
                    isLandscape = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                }
                if (!isLandscape) SystemClock.sleep(100)
            }
            assertTrue("Fullscreen live player rotates before gesture validation", isLandscape)
            val bounds = IntArray(4)
            scenario.onActivity { activity ->
                val playerView = findPlayerView(activity.window.decorView)
                assertNotNull("Live playback surface is mounted", playerView)
                val location = IntArray(2)
                playerView!!.getLocationOnScreen(location)
                bounds[0] = location[0]
                bounds[1] = location[1]
                bounds[2] = playerView.width
                bounds[3] = playerView.height
            }
            assertTrue("Live playback surface covers a fullscreen area", bounds[2] > 0 && bounds[3] > 0)
            val x = bounds[0] + bounds[2] / 8
            val fromY = bounds[1] + bounds[3] / 4
            val toY = bounds[1] + bounds[3] * 3 / 4
            val downTime = SystemClock.uptimeMillis()
            fun sendTouch(action: Int, y: Float, offsetMs: Long) {
                val event = MotionEvent.obtain(downTime, downTime + offsetMs, action, x.toFloat(), y, 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            sendTouch(MotionEvent.ACTION_DOWN, fromY.toFloat(), 0)
            for (step in 1..10) {
                val y = fromY + (toY - fromY) * step / 10f
                sendTouch(MotionEvent.ACTION_MOVE, y, step * 50L)
            }
            sendTouch(MotionEvent.ACTION_UP, toY.toFloat(), 600)
            assertTrue("Fullscreen live swipe shows app volume", awaitVolumeNode(ui) != null)
            assertTrue("Fullscreen live swipe leaves system media volume unchanged", audio.getStreamVolume(AudioManager.STREAM_MUSIC) == initialSystemVolume)
        } finally {
            scenario.close()
        }
    }

    private fun awaitVolumeNode(ui: android.app.UiAutomation): AccessibilityNodeInfo? {
        val deadline = SystemClock.elapsedRealtime() + 2_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            ui.rootInActiveWindow?.let { root ->
                findVolumeNode(root)?.let { return it }
            }
            SystemClock.sleep(50)
        }
        return null
    }

    private fun findVolumeNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.contentDescription?.toString()?.startsWith("音量 ") == true) return node
        for (index in 0 until node.childCount) findVolumeNode(node.getChild(index))?.let { return it }
        return null
    }

    private fun clickNode(ui: android.app.UiAutomation, label: String) {
        val node = awaitNode(ui, label) ?: throw AssertionError(
            "Missing accessible UI element: $label; tree=${ui.rootInActiveWindow?.let(::accessibilitySummary)}"
        )
        var candidate: AccessibilityNodeInfo? = node
        while (candidate != null && !candidate.isClickable) candidate = candidate.parent
        if (candidate?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            ui.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
        }
        ui.waitForIdle(500, 5_000)
    }

    private fun accessibilitySummary(node: AccessibilityNodeInfo): String = buildString {
        append(node.className).append(" text=").append(node.text)
            .append(" desc=").append(node.contentDescription)
            .append(" clickable=").append(node.isClickable)
        for (index in 0 until node.childCount) {
            append(" [").append(accessibilitySummary(node.getChild(index))).append(']')
        }
    }

    private fun awaitNode(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = ui.rootInActiveWindow
            if (root == null) {
                SystemClock.sleep(200)
                continue
            }
            findNode(root, label)?.let { return it }
            SystemClock.sleep(200)
        }
        return null
    }

    private fun findNode(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
        for (index in 0 until node.childCount) {
            findNode(node.getChild(index), label)?.let { return it }
        }
        return null
    }

    private fun findPlayerView(view: View): androidx.media3.ui.PlayerView? {
        if (view is androidx.media3.ui.PlayerView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findPlayerView(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}
