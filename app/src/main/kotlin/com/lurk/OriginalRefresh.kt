package com.lurk

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ClassicPhase { Pull, Armed, Loading, Success, Failed, NoMore }

@Composable
fun OriginalRefreshIndicator(phase: ClassicPhase, updated: Long, footer: Boolean = false) {
    val color = MaterialTheme.colorScheme.onSurface
    val rotation by animateFloatAsState(if (phase == ClassicPhase.Armed) -180f else 0f, tween(200), label = "refresh arrow")
    val time = remember(updated) { if (updated > 0L) SimpleDateFormat("H:mm", Locale.ROOT).format(Date(updated)) else null }
    val label = when (phase) {
        ClassicPhase.Pull -> if (footer) "上拉加载" else "下拉刷新"
        ClassicPhase.Armed -> if (footer) "释放加载更多" else "释放立即刷新"
        ClassicPhase.Loading -> if (footer) "正在加载..." else "正在刷新..."
        ClassicPhase.Success -> if (footer) "加载完成" else "刷新成功"
        ClassicPhase.Failed -> if (footer) "加载失败" else "刷新失败"
        ClassicPhase.NoMore -> if (footer) "没有更多内容了" else "没有更多了"
    }
    Row(Modifier.fillMaxWidth().height(70.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
            AnimatedContent(if (phase == ClassicPhase.Armed) ClassicPhase.Pull else phase,
                transitionSpec = { (fadeIn(tween(300)) + scaleIn(tween(300))) togetherWith (fadeOut(tween(200)) + scaleOut(tween(200))) }, label = "refresh status") { iconPhase ->
                if (iconPhase == ClassicPhase.Loading) CircularProgressIndicator(Modifier.size(20.dp), color = color, strokeWidth = 2.dp)
                else Icon(when (iconPhase) { ClassicPhase.Success -> Icons.Filled.Done; ClassicPhase.Failed -> Icons.Outlined.ErrorOutline; ClassicPhase.NoMore -> Icons.Outlined.Inbox; else -> if (footer) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward }, null,
                    Modifier.size(24.dp).graphicsLayer { rotationZ = if (iconPhase == ClassicPhase.Pull) rotation else 0f }, tint = color)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (time != null && (footer || LocalDensity.current.fontScale <= 1.25f)) {
                Spacer(Modifier.height(4.dp))
                Text("最后更新于 $time", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private class ClassicRefreshSession {
    var phase by mutableStateOf<ClassicPhase?>(null)
    var updated by mutableLongStateOf(0L)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OriginalRefreshBox(
    isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier,
    failed: Boolean = false, enabled: Boolean = true, resetKey: Any? = Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val active = LocalPageActive.current
    val state = key(resetKey, active) { rememberPullToRefreshState() }
    val session = remember(resetKey, active) { ClassicRefreshSession() }
    val busy by rememberUpdatedState(isRefreshing)
    val failure by rememberUpdatedState(failed)
    val showing = session.phase != null
    LaunchedEffect(session, showing) {
        if (!showing) return@LaunchedEffect
        // Followed forums start in a LaunchedEffect. Cached results may complete in one frame.
        withFrameNanos { }
        yield()
        withFrameNanos { }
        snapshotFlow { busy }.first { !it }
        if (failure) session.phase = ClassicPhase.Failed
        else {
            session.updated = System.currentTimeMillis()
            session.phase = ClassicPhase.Success
        }
        delay(1000)
        session.phase = null
    }
    val canPull = active && enabled && !isRefreshing
    val request = tapFeedback { session.phase = ClassicPhase.Loading; onRefresh() }
    val height = with(LocalDensity.current) { 70.dp.toPx() }
    val pulling by remember(state) { derivedStateOf { state.distanceFraction > 0f } }
    val armed by remember(state) { derivedStateOf { state.distanceFraction >= 1f } }
    Box(modifier.clipToBounds().pullToRefresh(
        isRefreshing = showing, state = state, enabled = canPull || showing, threshold = 70.dp,
        onRefresh = { if (canPull && session.phase == null) request() },
    )) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = state.distanceFraction * height }, content = content)
        if (pulling || showing) key(session) {
            Box(Modifier.matchParentSize().padding(top = LocalContentTop.current).clipToBounds()) {
                Box(Modifier.fillMaxWidth().height(70.dp).graphicsLayer {
                    val distance = state.distanceFraction
                    translationY = ((distance - 1f) * height).coerceAtMost(0f) / 2f
                    alpha = distance.coerceIn(0f, 1f)
                }) {
                    OriginalRefreshIndicator(session.phase ?: if (armed) ClassicPhase.Armed else ClassicPhase.Pull, session.updated)
                }
            }
        }
    }
}
