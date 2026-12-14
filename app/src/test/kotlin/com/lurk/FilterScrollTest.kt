package com.lurk

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FilterScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    fun pagePullKeepsThePaginationFooterIdleAndResetsOnFilterChange() {
        var filter by mutableIntStateOf(0)
        val session = PageSession()
        val result = CompletableDeferred<Pair<List<String>, Boolean>>()
        var calls = 0
        compose.setContent {
            CompositionLocalProvider(LocalPage provides session, LocalContentTop provides 56.dp) {
                MaterialTheme {
                    Box(Modifier.size(320.dp, 400.dp)) {
                        PagedContent(identity = "comments", reloadKey = filter, load = {
                            if (filter != 0) listOf("Other") to false
                            else if (++calls == 1) listOf("First") to false
                            else result.await()
                        }) { Text(it) }
                    }
                }
            }
        }
        compose.onNodeWithText("First").assertExists()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNode(hasScrollAction()).performTouchInput {
                down(androidx.compose.ui.geometry.Offset(center.x, 84f))
                repeat(6) { moveBy(androidx.compose.ui.geometry.Offset(0f, 50f), delayMillis = 24) }
                up()
            }
            compose.mainClock.advanceTimeBy(600)
            assertEquals(2, calls)
            compose.onNodeWithText("正在刷新...").assertIsDisplayed()
            compose.onNodeWithText("正在加载...").assertDoesNotExist()
            compose.runOnIdle { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { filter = 1 } }
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithText("Other").assertExists()
            compose.onNodeWithText("正在刷新...").assertDoesNotExist()
            compose.onNodeWithText("刷新成功").assertDoesNotExist()
        } finally {
            result.complete(emptyList<String>() to false)
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    fun immediateRefreshResultClearsWithoutRemountingTheList() {
        val pageKey = mutableStateOf("one")
        var composed = ""
        var mounts = 0
        var requests = 0
        compose.setContent {
            MaterialTheme {
                val page = pageKey.value
                SideEffect { composed = page }
                OriginalRefreshBox(false, { requests++ }, Modifier.fillMaxSize(), resetKey = page) {
                    DisposableEffect(Unit) { mounts++; onDispose {} }
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().testTag("feed")) {
                        item { Text("First", Modifier.height(120.dp)) }
                    }
                }
            }
        }
        fun top() = compose.onNodeWithText("First").getUnclippedBoundsInRoot().top.value
        val start = top()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("feed").performTouchInput {
                down(androidx.compose.ui.geometry.Offset(center.x, 112f))
                repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, 37f), delayMillis = 24L) }
                up()
            }
            compose.mainClock.advanceTimeBy(480)
            assertEquals(1, requests)
            assertEquals(start + 70f, top(), 2f)
            compose.onNodeWithText("刷新成功").assertIsDisplayed()
            compose.runOnIdle { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { pageKey.value = "two" } }
            compose.mainClock.advanceTimeBy(240)
            assertEquals("two", composed)
            compose.onNodeWithText("刷新成功").assertDoesNotExist()
            assertEquals(start, top(), 1f)
            assertEquals(1, mounts)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun changingCommentFilterDoesNotRepeatInitialTargetNavigation() {
        var selected by mutableIntStateOf(0)
        val session = PageSession()
        compose.setContent {
            CompositionLocalProvider(LocalPage provides session) {
                MaterialTheme {
                    Box(Modifier.size(320.dp, 400.dp)) {
                        PagedContent(identity = "comments", reloadKey = selected, targetId = "target", load = {
                            List(20) { org.json.JSONObject().put("id", if (selected == 1 && it == 10) "target" else "$it") } to false
                        }, header = {
                            Column {
                                Spacer(Modifier.height(600.dp))
                                TextButton(onClick = { selected = 1 }) { Text("只看楼主") }
                            }
                        }) { Text(it.s("id"), Modifier.height(50.dp)) }
                    }
                }
            }
        }
        compose.onNodeWithText("只看楼主").performScrollTo()
        val before = compose.onNodeWithText("只看楼主").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("只看楼主").performClick()
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("只看楼主").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun filterRetainsBothScrollAxesWhileLoadingAndAfterReplacement() {
        var selected by mutableIntStateOf(0)
        val next = CompletableDeferred<Pair<List<String>, Boolean>>()
        val session = PageSession()
        lateinit var tabs: androidx.compose.foundation.ScrollState
        compose.setContent {
            CompositionLocalProvider(LocalPage provides session) {
                MaterialTheme {
                    Box(Modifier.size(320.dp, 400.dp)) {
                        PagedContent(identity = "test", reloadKey = selected, load = {
                            if (selected == 0) List(20) { "old$it" } to false else next.await()
                        }, header = {
                            Column {
                                Spacer(Modifier.height(600.dp))
                                tabs = rememberScrollState()
                                Row(Modifier.horizontalScroll(tabs)) {
                                    repeat(10) { index ->
                                        TextButton(onClick = { selected = index }, modifier = Modifier.width(80.dp)) { Text("分类$index") }
                                    }
                                }
                            }
                        }) { Text(it, Modifier.height(50.dp)) }
                    }
                }
            }
        }
        compose.onNodeWithText("分类8").performScrollTo()
        val before = compose.onNodeWithText("分类8").fetchSemanticsNode().boundsInRoot
        val horizontal = tabs.value
        compose.onNodeWithText("分类8").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("正在刷新...").assertDoesNotExist()
        assertEquals(before, compose.onNodeWithText("分类8").fetchSemanticsNode().boundsInRoot)
        assertEquals(horizontal, tabs.value)
        compose.runOnIdle { next.complete(emptyList<String>() to false) }
        compose.waitForIdle()
        compose.onNodeWithText("刷新成功").assertDoesNotExist()
        assertEquals(before, compose.onNodeWithText("分类8").fetchSemanticsNode().boundsInRoot)
        assertEquals(horizontal, tabs.value)
    }

    @Test fun rapidFilterChangesDiscardCancelledResponsesAndRetainRowsOnFailure() {
        var selected by mutableIntStateOf(0)
        val stale = CompletableDeferred<Pair<List<String>, Boolean>>()
        val latest = CompletableDeferred<Pair<List<String>, Boolean>>()
        var fail = true
        val calls = mutableListOf<Pair<Int, Int>>()
        val session = PageSession()
        compose.setContent {
            CompositionLocalProvider(LocalPage provides session) {
                MaterialTheme {
                    PagedContent(identity = "test", reloadKey = selected, load = { page ->
                        calls.add(selected to page)
                        when (selected) {
                            0 -> listOf("initial") to false
                            1 -> withContext(NonCancellable) { stale.await() }
                            2 -> latest.await()
                            else -> if (fail) throw java.io.IOException() else listOf("retried") to false
                        }
                    }) { Text(it, Modifier.testTag("result")) }
                }
            }
        }
        compose.onNodeWithText("initial").assertExists()
        compose.runOnIdle { selected = 1 }
        compose.waitForIdle()
        compose.runOnIdle { selected = 2 }
        compose.waitForIdle()
        compose.runOnIdle { latest.complete(listOf("latest") to false) }
        compose.onNodeWithText("latest").assertExists()
        compose.runOnIdle { stale.complete(listOf("stale") to false) }
        compose.waitForIdle()
        compose.onNodeWithText("latest").assertExists()
        compose.onNodeWithText("stale").assertDoesNotExist()
        compose.runOnIdle { selected = 3 }
        compose.waitForIdle()
        compose.onNodeWithText("latest").assertExists()
        compose.onNodeWithText("加载失败，请重试").assertExists()
        compose.runOnIdle { fail = false }
        compose.onNodeWithText("重试").performScrollTo().performClick()
        compose.onNodeWithText("retried").assertExists()
        compose.onNodeWithText("latest").assertDoesNotExist()
        assertEquals(3 to 1, calls.last())
        val count = calls.size
        compose.runOnIdle { session.commands.tryEmit(true) }
        compose.waitForIdle()
        assertEquals(count + 1, calls.size)
        assertEquals(3 to 1, calls.last())
    }
}
