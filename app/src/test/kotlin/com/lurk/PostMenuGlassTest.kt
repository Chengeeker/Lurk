package com.lurk

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostMenuGlassTest {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java)
    @get:Rule val compose = AndroidComposeTestRule(TestRule { test, _ -> test }) { activity.get() }
    @After fun cleanup() { activity.pause().stop().destroy() }

    private fun checkWindow(label: String, sheet: Boolean) {
        val row = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        val bounds = row.boundsInRoot
        val window = (row.root as ViewRootForTest).view
        assertNotSame(compose.activity.window.decorView, window.rootView)
        val node = android.graphics.RenderNode("post-menu").apply { setPosition(0, 0, window.width, window.height) }
        compose.runOnUiThread { window.draw(node.beginRecording()); node.endRecording() }
        val hardware = android.graphics.HardwareRenderer::class.java.getDeclaredMethod(
            "createHardwareBitmap", android.graphics.RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).invoke(null, node, window.width, window.height) as Bitmap
        val image = hardware.copy(Bitmap.Config.ARGB_8888, false)
        hardware.recycle()
        node.discardDisplayList()
        try {
            if (sheet) {
                assertTrue("Menu must be at bottom: $bounds", bounds.center.y > image.height / 2)
                val scrim = image.getPixel(image.width / 2, image.height / 4)
                assertTrue("Glass leaked above the sheet", Color.alpha(scrim) < 180)
            }
            var count = 0
            for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
                for (x in bounds.left.toInt() until bounds.right.toInt()) {
                    val pixel = image.getPixel(x, y)
                    if (Color.alpha(pixel) > 200 && Color.green(pixel) > 145) count++
                }
            }
            assertTrue("Menu text clipped in its own window: $count", count > 25)
        } finally { image.recycle() }
    }

    @Test fun sheetPaintsRowsAndReceiveTouchesAcrossStyleChanges() {
        activity.setup()
        var visible by mutableStateOf(false)
        var clear by mutableStateOf(true)
        var enabled by mutableStateOf(true)
        var taps = 0
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val layer = rememberGraphicsLayer()
                var host by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().onGloballyPositioned { host = it }.drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    }.background(androidx.compose.ui.graphics.Color(0xFF18365C)))
                    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                    val glass = postMenuGlass(shape, layer.takeIf { enabled }, clear) { host }
                    fun close() { visible = false }
                    fun choose() { taps++; close() }
                    if (visible) PostMenuSheet(::close, glass, shape) {
                        Text("Copy text", Modifier.fillMaxWidth().clickable { choose() }.padding(16.dp))
                        Text("Copy link", Modifier.fillMaxWidth().padding(16.dp))
                    }
                }
            }
        }
        for (style in listOf(1, 2, 0)) {
            compose.runOnIdle { enabled = style != 0; clear = style == 1; visible = true }
            checkWindow("Copy text", true)
            if (style == 1) {
                compose.onNode(isDialog()).performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height / 4f)) }
                compose.onNode(isDialog()).assertDoesNotExist()
                compose.runOnIdle { visible = true }
                checkWindow("Copy link", true)
            }
            compose.onNodeWithText("Copy text").performTouchInput { click() }
            compose.onNodeWithText("Copy text").assertDoesNotExist()
        }
        assertEquals(3, taps)
    }

    @Test fun forumPopupKeepsRowsVisibleAcrossStyleChangesAndReopen() {
        activity.setup()
        val store = AppStore(compose.activity)
        var visible by mutableStateOf(false)
        var taps = 0
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val source = rememberBackdrop()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().backdropSource(source).background(androidx.compose.ui.graphics.Color(0xFF18365C)))
                    CompositionLocalProvider(LocalBackdrop provides source) {
                        Box(Modifier.align(androidx.compose.ui.Alignment.TopEnd).size(48.dp)) {
                            PostDropdownMenu(visible, { visible = false }, store) {
                                DropdownMenuItem(text = { Text("Post") }, onClick = { visible = false })
                                DropdownMenuItem(text = { Text("Share") }, onClick = { taps++; visible = false })
                                DropdownMenuItem(text = { Text("Unfollow") }, onClick = { visible = false })
                            }
                        }
                    }
                }
            }
        }
        for (style in listOf(1, 2, 0)) {
            compose.runOnIdle {
                store.putAll(mapOf("key_use_liquid_glass_effect" to (style != 0), "translucentNavigationGlass" to (style == 1)))
                visible = true
            }
            checkWindow("Share", false)
            compose.onNodeWithText("Unfollow").assertIsDisplayed()
            compose.onNodeWithText("Share").performTouchInput { click() }
            compose.onNodeWithText("Share").assertDoesNotExist()
        }
        assertEquals(3, taps)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun replyActionsUseTheOpenReplyWindowAndLeaveItIntactOnDismiss() {
        activity.setup()
        val store = AppStore(compose.activity)
        var visible by mutableStateOf(false)
        var captures = 0
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val source = if (visible && store.bool("key_use_liquid_glass_effect")) rememberBackdrop() else null
                ModalBottomSheet(onDismissRequest = {}, dragHandle = null,
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                    val capture = if (source != null) Modifier.backdropSource(source).drawWithContent {
                        captures++
                        drawContent()
                    } else Modifier
                    Column(Modifier.fillMaxWidth().fillMaxHeight(.82f).then(capture)) {
                        Text("Replies", Modifier.fillMaxWidth().padding(16.dp))
                    }
                }
                if (visible) CompactMenuSheet({ visible = false }, store, source) {
                    Text("Reply", Modifier.fillMaxWidth().clickable { visible = false }.padding(16.dp))
                    Text("Copy text", Modifier.fillMaxWidth().padding(16.dp))
                }
            }
        }
        compose.onNodeWithText("Replies").assertIsDisplayed()
        for (style in listOf(1, 2, 0)) {
            compose.runOnIdle {
                captures = 0
                store.putAll(mapOf("key_use_liquid_glass_effect" to (style != 0), "translucentNavigationGlass" to (style == 1)))
                visible = true
            }
            // Record the independent reply window before drawing the menu on top of it.
            checkWindow("Replies", false)
            checkWindow("Reply", true)
            compose.runOnIdle { assertEquals(style != 0, captures > 0) }
            compose.onNodeWithText("Reply").performTouchInput { click() }
            compose.onNodeWithText("Reply").assertDoesNotExist()
            compose.onNodeWithText("Replies").assertIsDisplayed()
        }
    }
}
