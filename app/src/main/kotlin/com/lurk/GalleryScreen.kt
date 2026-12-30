@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.lurk

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.*

data class GalleryOrigin(val rect: Rect, val item: Media, val radius: Float, val crop: Boolean, val scope: Any, val index: Int, val image: () -> Drawable?) {
    internal var layout: LayoutCoordinates? = null
    internal var header: GalleryHeader? = null
    internal var backdrop: BackdropSource? = null

    // A reply sheet may be in a different window. The overlay uses screen coordinates.
    internal fun anchor(overlay: Rect): GalleryAnchor? {
        val source = layout
        val visible = if (source == null) rect else source.visibleOnScreen() ?: return null
        val bar = header?.coordinates?.takeIf {
            source != null && it.isAttached && it.findRootCoordinates() === source.findRootCoordinates()
        }?.visibleOnScreen()
        val offset = -overlay.topLeft
        return galleryAnchor(rect.translate(offset), visible.intersect(overlay).translate(offset), bar?.translate(offset))
    }
}

internal class GalleryHeader { var coordinates: LayoutCoordinates? = null }
internal val LocalGalleryHeader = staticCompositionLocalOf<GalleryHeader?> { null }

private fun LayoutCoordinates.visibleOnScreen(): Rect? {
    if (!isAttached) return null
    val screen = positionOnScreen().takeIf { it.isSpecified } ?: return null
    return boundsInWindow().translate(screen - positionInWindow())
}

class GalleryOrigins {
    val sources = mutableMapOf<String, GalleryOrigin>()
    var selected: String? = null
    var hidden by mutableStateOf<String?>(null)
        private set
    private var hidingOwner: Any? = null
    internal var retainedHeight by mutableFloatStateOf(0f)
        private set
    private var hidePredicate by mutableStateOf<(() -> Boolean)?>(null)
    private var chromeAlphaSource by mutableStateOf<(() -> Float)?>(null)
    internal val chromeAlpha: Float
        get() = chromeAlphaSource?.invoke()?.coerceIn(0f, 1f) ?: 1f
    internal fun isHidden(key: String): Boolean =
        hidden == key && (hidePredicate?.invoke() ?: true)
    fun hide(owner: Any, key: String) = hide(owner, key, 0f)
    internal fun hide(owner: Any, key: String, strip: Float, active: () -> Boolean = { true }) {
        hidingOwner = owner
        retainedHeight = strip
        hidden = key
        if (hidePredicate !== active) hidePredicate = active
    }
    internal fun updateChromeAlpha(owner: Any, alpha: () -> Float) {
        if (hidingOwner === owner && chromeAlphaSource !== alpha) chromeAlphaSource = alpha
    }
    internal fun unhideSource(owner: Any) {
        if (hidingOwner === owner) { hidden = null; retainedHeight = 0f; hidePredicate = null }
    }
    fun reveal(owner: Any) {
        if (hidingOwner === owner) { hidingOwner = null; hidden = null; retainedHeight = 0f; hidePredicate = null; chromeAlphaSource = null }
    }
    fun returnTarget(scope: Any, index: Int, original: String, viewport: Rect) =
        sources.entries.firstOrNull { (_, source) ->
            source.scope === scope && source.index == index && source.item.original == original &&
                source.anchor(viewport) != null && source.image() != null
        }
}
val LocalGalleryOrigins = staticCompositionLocalOf { GalleryOrigins() }
@Composable
internal fun GalleryThumbnail(
    galleryScope: Any, media: List<Media>, index: Int, radius: Int, url: String, modifier: Modifier,
    crop: Boolean = true, overlay: @Composable BoxScope.() -> Unit,
) {
    val registry = LocalGalleryOrigins.current; val open = LocalMedia.current
    val galleryHeader = LocalGalleryHeader.current
    val galleryBackdrop = LocalGalleryBackdrop.current
    val key = remember(galleryScope, index, url) { java.util.UUID.randomUUID().toString() }; val density = LocalDensity.current
    var drawable by remember(key) { mutableStateOf<Drawable?>(null) }
    DisposableEffect(key) { onDispose { registry.sources.remove(key) } }
    Box(modifier.onGloballyPositioned {
        registry.sources[key] = GalleryOrigin(Rect(it.positionOnScreen(), it.size.toSize()), media[index],
            with(density) { radius.dp.toPx() }, crop, galleryScope, index) { drawable }.apply {
            layout = it
            header = galleryHeader
            backdrop = galleryBackdrop
        }
    }.drawWithContent {
        if (!registry.isHidden(key)) drawContent()
    }.feedbackClickable {
        registry.selected = key
        open(media, index)
    }) {
        OriginalPicture(url, "图片 ${index + 1}", if (crop) Modifier.fillMaxSize() else Modifier,
            if (crop) ContentScale.Crop else ContentScale.Fit) { drawable = it }
        overlay()
    }
}

@Composable
fun GalleryScreen(media: List<Media>, initial: Int, onBackReady: ((() -> Unit) -> Unit)? = null, close: () -> Unit) {
    val model = LocalState.current
    GalleryContent(media, initial, model.store.bool("key_use_liquid_glass_effect"), rememberMediaSaver(), onBackReady, model.store.bool("translucentNavigationGlass", false), close)
}

@Composable
internal fun GalleryContent(media: List<Media>, initial: Int, glass: Boolean, save: (Media) -> Unit, onBackReady: ((() -> Unit) -> Unit)? = null, translucent: Boolean = false, close: () -> Unit) {
    if (media.isEmpty()) return
    val context = LocalContext.current; val registry = LocalGalleryOrigins.current
    val hidingOwner = remember { Any() }
    val haptics = LocalHapticFeedback.current
    val originKey = remember { registry.selected }
    val origin = remember { registry.sources[originKey] }
    val preview = remember { origin?.takeUnless { it.item.isVideo }?.image?.invoke()?.let(::snapshotGalleryDrawable) }
    val frames = remember { mutableMapOf<Int, () -> Pair<Drawable, ImageGeometry>?>() }
    var openingFlight by remember { mutableStateOf<ImageFlight?>(null) }
    var returnFlight by remember { mutableStateOf<ImageFlight?>(null) }
    var sourceKey by remember { mutableStateOf(originKey) }
    var playerMounted by remember { mutableStateOf(false) }
    var overlayBounds by remember { mutableStateOf<Rect?>(null) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberBackdrop()
    val pager = rememberPagerState(initial.coerceIn(media.indices)) { media.size }
    val thumbnails = rememberPagerState(initial.coerceIn(media.indices)) { media.size }
    val mainDragging by pager.interactionSource.collectIsDraggedAsState(); val thumbDragging by thumbnails.interactionSource.collectIsDraggedAsState()
    var zoomed by remember { mutableStateOf(false) }; var controls by remember { mutableStateOf(true) }; var fullscreen by remember { mutableStateOf(false) }
    val exitFullscreen = remember { arrayOfNulls<() -> Unit>(1) }
    var currentVideo by remember { mutableStateOf(media[initial].video) }
    val motion = remember(scope) { GalleryOpeningMotion(scope) }
    val returning = motion.returning
    val openingFinished by remember { derivedStateOf { motion.position == 1f } }
    val pageDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val currentControls by rememberUpdatedState(controls)
    var scrollOwner by remember { mutableIntStateOf(0) }
    var pendingFlightPage by remember { mutableStateOf<Int?>(null) }
    fun sourceHitTarget(): Rect? {
        if (!motion.returning && motion.position == 1f) return null
        val path = (if (playerMounted) returnFlight else openingFlight) ?: return null
        val bounds = overlayBounds ?: return null
        val source = registry.sources[sourceKey] ?: return null
        val frozen = if (playerMounted) path.to.viewport else path.from.viewport
        val live = source.anchor(bounds)?.visible ?: return null
        if (source.scope !== origin?.scope || !live.overlaps(frozen)) return null
        return live
    }
    var hostAttached by remember { mutableStateOf(true) }
    var galleryVisible by remember { mutableStateOf(false) }
    val chromeAlphaProvider = remember(hidingOwner) { { galleryChromeAlpha(motion.position) } }
    val hideActiveProvider = remember(hidingOwner) { { motion.position > 0f } }
    fun dismiss() {
        if (motion.returning) return
        pendingFlightPage = null
        var targetHasHost = false
        if (playerMounted && motion.position == 1f && returnFlight == null) {
            val current = pager.currentPage
            val item = media[current]
            val bounds = overlayBounds
            val destination = if (origin != null && bounds != null) registry.returnTarget(origin.scope, current, item.original, bounds) else null
            val anchor = if (bounds != null) destination?.value?.anchor(bounds) else null
            val frame = frames[current]?.invoke()
            val bitmap = if (destination != null && !item.isVideo) frame?.first?.let(::snapshotGalleryDrawable) else null
            sourceKey = destination?.key
            if (destination != null && bitmap != null && frame != null && bounds != null && anchor != null) {
                val target = destination.value
                val viewport = anchor.bounds
                val thumbnail = target.image()
                val targetPixels = thumbnail?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 }
                    ?.let { Size(it.intrinsicWidth.toFloat(), it.intrinsicHeight.toFloat()) }
                    ?: Size(bitmap.width.toFloat(), bitmap.height.toFloat())
                val screen = Rect(Offset.Zero, bounds.size)
                val pageOffset = pager.currentPageOffsetFraction
                val start = visibleGalleryGeometry(frame.second, screen, -pageDirection * pageOffset * screen.width)
                returnFlight = ImageFlight(bitmap, start,
                    ImageGeometry(viewport, fittedImagePlane(viewport, targetPixels, target.crop), target.radius),
                    (thumbnail as? android.graphics.drawable.BitmapDrawable)?.bitmap, anchor, returning = true)
                scrollOwner = 0
                if (pager.isScrollInProgress) pager.requestScrollToPage(current, pageOffset)
                registry.hide(hidingOwner, destination.key, anchor.retainedHeight, hideActiveProvider)
                registry.updateChromeAlpha(hidingOwner, chromeAlphaProvider)
                targetHasHost = destination.value.backdrop?.coordinates?.isAttached == true
            }
        }
        val needsPrewarm = galleryVisible && targetHasHost
        if (targetHasHost) hostAttached = true
        val startReturn: () -> Unit = {
            motion.returnToSource {
                scope.launch {
                    registry.reveal(hidingOwner)
                    withFrameNanos {}
                    hostAttached = false
                    close()
                }
            }
        }
        if (needsPrewarm) {
            scope.launch {
                withFrameNanos {}
                withFrameNanos {}
                galleryVisible = false
                startReturn()
            }
        } else {
            galleryVisible = false
            startReturn()
        }
    }
    SideEffect { onBackReady?.invoke { if (fullscreen) exitFullscreen[0]?.invoke() else dismiss() } }
    val placed = overlayBounds != null
    val opening = !openingFinished && !returning
    val landed by remember { derivedStateOf { motion.returning && motion.position == 0f } }
    val pagingBlocked by rememberUpdatedState(opening || returning || !playerMounted)
    LaunchedEffect(placed) { if (placed && !returning) motion.open() }
    DisposableEffect(Unit) { onDispose { registry.reveal(hidingOwner) } }
    LaunchedEffect(placed, openingFinished, returning, pendingFlightPage) {
        if (placed && (openingFinished && !returning || openingFlight == null)) playerMounted = true
        if (openingFinished && !returning) {
            galleryVisible = true
            returnFlight = null
            val target = pendingFlightPage
            try {
                if (target != null) pager.animateScrollToPage(target)
                else if (pager.currentPageOffsetFraction != 0f) pager.animateScrollToPage(pager.currentPage)
            } finally {
                if (target != null && pendingFlightPage == target) pendingFlightPage = null
            }
            withFrameNanos {}
            withFrameNanos {}
            if (!motion.returning) hostAttached = false
        }
    }
    val settlement = rememberGallerySettlement(pager, mainDragging || thumbDragging || thumbnails.isScrollInProgress)
    val layoutItem = media[settlement.committedPage.coerceIn(media.indices)]
    LaunchedEffect(settlement.committedPage) {
        zoomed = false
        currentVideo = layoutItem.video
    }
    LaunchedEffect(pager.settledPage, opening, returning) {
        if (opening || returning) return@LaunchedEffect
        delay(100)
        val requests = listOf(pager.settledPage - 1, pager.settledPage + 1).filter { it in media.indices }.mapNotNull { index -> media[index].takeIf { !it.isVideo && it.original.isNotEmpty() }?.let { context.imageLoader.enqueue(mediaRequest(context, it.original, 2400)) } }
        try { awaitCancellation() } finally { requests.forEach { it.dispose() } }
    }
    var videoBottomHeight by remember { mutableIntStateOf(0) }
    val densityForControls = LocalDensity.current
    val thumbBottom = if (layoutItem.isVideo && videoBottomHeight > 0) with(densityForControls) { videoBottomHeight.toDp() } + 8.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 32.dp
    LaunchedEffect(mainDragging, thumbDragging) {
        if (thumbDragging) {
            zoomed = false
            scrollOwner = 2
            pager.stopScroll()
        } else if (mainDragging) {
            scrollOwner = 1
            thumbnails.stopScroll()
        }
    }
    LaunchedEffect(scrollOwner, opening, returning) {
        if (scrollOwner != 0 && !opening && !returning) {
            val owner = scrollOwner; val source = if (owner == 1) pager else thumbnails; val target = if (owner == 1) thumbnails else pager
            var previous = source.currentPage
            var lastTick = -12L
            snapshotFlow { Triple(source.currentPage, source.currentPageOffsetFraction, source.isScrollInProgress || (owner == 2 && thumbDragging)) }.collectLatest { (page, offset, moving) ->
                val settleStrip = owner == 2 && !moving
                if (settleStrip) {
                    withFrameNanos {}
                    if (scrollOwner != 2 || mainDragging || thumbDragging || thumbnails.isScrollInProgress)
                        return@collectLatest
                }
                val now = android.os.SystemClock.uptimeMillis()
                if (owner == 2 && page != previous && now - lastTick >= 12L) {
                    haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                    lastTick = now
                }
                previous = page
                val position = (page + offset).coerceIn(0f, target.pageCount - 1f)
                val nearest = position.roundToInt()
                val fraction = if (settleStrip) 0f else position - nearest
                val offsetChanged = if (settleStrip) target.currentPageOffsetFraction != 0f
                    else abs(target.currentPageOffsetFraction - fraction) > .001f
                if (target.currentPage != nearest || offsetChanged) {
                    target.requestScrollToPage(nearest, fraction)
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned {
        val bounds = Rect(it.positionOnScreen(), it.size.toSize())
        if (bounds.isEmpty) return@onGloballyPositioned
        val anchor = if (overlayBounds == null && !returning) origin?.anchor(bounds) else null
        if (anchor != null && origin != null && preview != null && !origin.item.isVideo) {
            val from = anchor.bounds
            val viewport = Rect(Offset.Zero, bounds.size)
            val pixels = Size(preview.width.toFloat(), preview.height.toFloat())
            openingFlight = ImageFlight(preview, ImageGeometry(from, fittedImagePlane(from, pixels, origin.crop), origin.radius),
                ImageGeometry(viewport, fittedImagePlane(viewport, pixels, false)), anchor = anchor)
        }
        overlayBounds = bounds
    }.galleryOverlayInput(
        flightTarget = ::sourceHitTarget,
        canSwipeFlight = { pagingBlocked && media.size > 1 && !fullscreen && !zoomed && !media[pager.currentPage].isVideo },
        onHoldFlight = { motion.holdingGesture = it },
        onTapSource = {
            if (motion.returning) { haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap); motion.open() } else dismiss()
        },
        onSwipeFlight = { dx ->
            val current = pendingFlightPage ?: pager.currentPage
            val target = current + if (dx * pageDirection < 0f) 1 else -1
            if (target in media.indices) {
                pendingFlightPage = target
                scrollOwner = 1
                motion.open(durationMillis = 120f)
            }
        },
    )) {
        BackHandler(!fullscreen) { dismiss() }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = constraints.maxWidth.toFloat(); val height = constraints.maxHeight.toFloat(); val density = LocalDensity.current
            val viewport = Rect(0f, 0f, width, height)
            val exitPath = returnFlight
            val imageFlight = if (playerMounted) exitPath else openingFlight
            val showHero = (opening || returning) && !landed && imageFlight != null
            val anchorKey = sourceKey
            val strip = imageFlight?.anchor?.retainedHeight ?: 0f
            val sourceOriginObj = anchorKey?.let { registry.sources[it] }
            val hostPage = sourceOriginObj?.backdrop?.takeIf {
                it.coordinates?.isAttached == true && it.screenOrigin.isSpecified
            }
            val hostBounds = hostPage?.boundsOnScreen()
            val hostedFlight = hostAttached && hostPage != null && hostBounds != null
            val curOverlay = overlayBounds
            val splitOverflow = hostedFlight && curOverlay != null && (
                hostBounds.left > curOverlay.left + 1f || hostBounds.right < curOverlay.right - 1f ||
                hostBounds.top > curOverlay.top + 1f || hostBounds.bottom < curOverlay.bottom - 1f
            )
            val painter = remember { GalleryFlightPainter() }
            val latestImageFlight by rememberUpdatedState(imageFlight)
            val latestExitPath by rememberUpdatedState(exitPath)
            val latestOverlay by rememberUpdatedState(curOverlay)
            SideEffect {
                if (anchorKey != null && (showHero || hostAttached)) {
                    registry.hide(hidingOwner, anchorKey, strip, hideActiveProvider)
                    registry.updateChromeAlpha(hidingOwner, chromeAlphaProvider)
                } else if (galleryVisible) {
                    registry.unhideSource(hidingOwner)
                    registry.updateChromeAlpha(hidingOwner, chromeAlphaProvider)
                } else {
                    registry.reveal(hidingOwner)
                }
            }
            DisposableEffect(hostPage, hostedFlight) {
                val draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
                    val pageOrigin = hostPage?.screenOrigin ?: Offset.Zero
                    val shift = (latestOverlay?.topLeft ?: Offset.Zero) - pageOrigin
                    val scrim = galleryBackdropAlpha(motion.position)
                    if (scrim > 0f) drawRect(Color.Black.copy(alpha = scrim))
                    val activeFlight = latestImageFlight
                    if (activeFlight != null) {
                        val p = galleryHeroProgress(if (latestExitPath != null) 1f - motion.position else motion.position)
                        drawIntoCanvas {
                            val c = it.nativeCanvas
                            c.save()
                            c.translate(shift.x, shift.y)
                            painter.draw(c, activeFlight, p, hosted = true)
                            c.restore()
                        }
                    }
                }
                if (hostedFlight && hostPage != null) hostPage.galleryFlight = draw
                onDispose {
                    if (hostPage != null && hostPage.galleryFlight === draw) hostPage.galleryFlight = null
                }
            }
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = when {
                    galleryVisible -> 1f
                    hostedFlight -> 0f
                    else -> galleryBackdropAlpha(motion.position)
                }
            }.background(Color.Black))
            if (hostedFlight && !galleryVisible && splitOverflow && curOverlay != null) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val scrim = galleryBackdropAlpha(motion.position)
                    alpha = scrim
                }.drawWithContent {
                    val exclude = hostBounds.translate(-curOverlay.topLeft)
                    clipPath(Path().apply { addRect(exclude) }, ClipOp.Difference) { drawRect(Color.Black) }
                })
            }
            if ((playerMounted || openingFinished) && !(returning && media[pager.currentPage].isVideo)) HorizontalPager(
                state = pager,
                userScrollEnabled = !zoomed && !fullscreen && !returning && !opening && !thumbDragging,
                beyondViewportPageCount = 0,
                overscrollEffect = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (galleryVisible || !showHero) (if (galleryVisible) 1f else motion.position) else 0f }.backdropSource(backdrop),
            ) { index ->
                val item = media[index]
                if (item.isVideo && settlement.readyPage == index && !opening && !returning) CompositionLocalProvider(LocalBackdrop provides null) {
                    VideoPlayer(item, item.fromThreadPreview && media.count { it.isVideo } == 1,
                        { controls = it }, { fullscreen = it }, { currentVideo = it }, { videoBottomHeight = it }, { exitFullscreen[0] = it })
                }
                else if (item.isVideo) {
                    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                        AsyncImage(mediaRequest(context, item.thumbnail.ifEmpty { item.original }, 1600),
                            "视频封面", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        Icon(Icons.Rounded.PlayCircleFilled, null, Modifier.size(56.dp), tint = Color.White)
                    }
                } else {
                    var scale by remember { mutableFloatStateOf(1f) }; var offset by remember { mutableStateOf(Offset.Zero) }; var zoomJob by remember { mutableStateOf<Job?>(null) }
                    var imageFailed by remember { mutableStateOf(false) }; var imageReady by remember { mutableStateOf(false) }
                    var displayedDrawable by remember { mutableStateOf<android.graphics.drawable.Drawable?>((if (index == initial) preview else context.imageLoader.memoryCache?.get(MemoryCache.Key(item.original))?.bitmap)?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }) }
                    var retry by remember { mutableIntStateOf(0) }
                    DisposableEffect(index) { onDispose { zoomJob?.cancel(); frames.remove(index) } }
                    val fitted = displayedDrawable?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 }?.let {
                        fittedImagePlane(viewport, Size(it.intrinsicWidth.toFloat(), it.intrinsicHeight.toFloat()), false)
                    }
                    val currentPlane by rememberUpdatedState(fitted)
                    SideEffect {
                        frames[index] = {
                            val drawable = displayedDrawable
                            val plane = currentPlane
                            if (drawable == null || plane == null) null else drawable to
                                ImageGeometry(viewport, transformedImagePlane(plane, viewport, scale, offset))
                        }
                    }
                    LaunchedEffect(pager.currentPage) { if (pager.currentPage != index) { zoomJob?.cancel(); scale = 1f; offset = Offset.Zero } }
                    LaunchedEffect(returning) { if (returning) zoomJob?.cancel() }
                    Box(Modifier.fillMaxSize().pointerInput(index, opening, returning) {
                        if (opening || returning) return@pointerInput
                        detectTapGestures(onTap = { controls = !currentControls }, onDoubleTap = { point ->
                            haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                            zoomJob?.cancel(); val before = scale; val target = when { before <= 1.05f -> 2.5f; before <= 3.6f -> 6f; else -> 1f }; val startOffset = offset
                            zoomJob = scope.launch { animate(before, target, animationSpec = tween(260, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))) { value, _ ->
                                if (pager.currentPage == index) {
                                    scale = value
                                    val focus = point - viewport.center
                                    offset = boundedImagePan((startOffset - focus) * (value / before) + focus, currentPlane ?: viewport, viewport, value)
                                    zoomed = value > 1f
                                }
                            } }
                        })
                    }.pointerInput(index, opening, returning) {
                        if (opening || returning) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            zoomJob?.cancel()
                            val start = down.position
                            val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, start) }
                            var panned = false
                            var pinched = false
                            var released = false
                            do {
                                val event = awaitPointerEvent(); val multi = event.changes.count { it.pressed } > 1; val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                tracker.addPosition(change.uptimeMillis, change.position)
                                released = event.changes.none { it.pressed }
                                if (released) break
                                if (multi || scale > 1f) {
                                    zoomJob?.cancel(); val zoom = event.calculateZoom(); val pan = event.calculatePan(); val old = scale
                                    pinched = pinched || multi
                                    panned = panned || (change.position - start).getDistance() > viewConfiguration.touchSlop
                                    scale = (scale * zoom).coerceIn(1f, 8f)
                                    val center = event.calculateCentroid(useCurrent = true) - Offset(size.width / 2f, size.height / 2f)
                                    offset = boundedImagePan((offset - center) * (scale / old) + center + pan, currentPlane ?: viewport, viewport, scale)
                                    if (pager.currentPage == index) zoomed = scale > 1f
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                            if (released && panned && !pinched && scale > 1f) {
                                val velocity = tracker.calculateVelocity()
                                val direction = Offset(velocity.x, velocity.y)
                                val speed = direction.getDistance()
                                if (speed.isFinite() && speed >= 400f * density.density) {
                                    val initialPan = offset
                                    val travel = direction * (120f * density.density / speed)
                                    zoomJob = scope.launch {
                                        val startFrame = withFrameNanos { it }
                                        do {
                                            val t = withFrameNanos { (it - startFrame) / 1_000_000_000f }
                                            val progress = galleryPanProgress(t)
                                            offset = boundedImagePan(initialPan + travel * progress, currentPlane ?: viewport, viewport, scale)
                                        } while (progress < 1f)
                                    }
                                }
                            }
                        }
                    }, contentAlignment = Alignment.Center) {
                        val transform = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
                        if (!imageReady) {
                            val retained = (displayedDrawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                            if (retained != null) Image(retained.asImageBitmap(), null, transform, contentScale = ContentScale.Fit)
                            else AsyncImage(mediaRequest(context, item.thumbnail.ifEmpty { item.original }), null, transform,
                                onSuccess = { result -> if (!imageReady) displayedDrawable = result.result.drawable })
                        }
                        if (openingFlight != null || !opening && !returning || imageReady) key(retry) { AsyncImage(mediaRequest(context, item.original.ifEmpty { item.thumbnail }, 2400), "图片 ${index + 1}", transform, onSuccess = { result -> displayedDrawable = result.result.drawable; imageReady = true; imageFailed = false }, onError = { imageFailed = true }) }
                        if (imageFailed) Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Rounded.BrokenImage, null, tint = Color.White.copy(alpha = .54f)); Text("图片加载失败", color = Color.White.copy(alpha = .7f)); OutlinedButton(onClick = tapFeedback { imageFailed = false; retry++ }) { Icon(Icons.Rounded.Refresh, null, tint = Color.White); Text("点击重试", color = Color.White) } }
                        else if (!imageReady && displayedDrawable == null && !showHero) CircularProgressIndicator(Modifier.size(32.dp), color = Color.White.copy(alpha = .7f), strokeWidth = 2.5.dp)
                    }
                }
            }
            if (showHero) {
                if (!hostedFlight) {
                    GalleryImageFlight(imageFlight) {
                        galleryHeroProgress(if (exitPath != null) 1f - motion.position else motion.position)
                    }
                } else if (splitOverflow && curOverlay != null) {
                    GalleryImageFlight(imageFlight, hosted = true, excludeRect = hostBounds.translate(-curOverlay.topLeft)) {
                        galleryHeroProgress(if (exitPath != null) 1f - motion.position else motion.position)
                    }
                }
            }
            val thumbnailAlpha by animateFloatAsState(if (controls && !opening && !returning) 1f else 0f, tween(160, easing = CubicBezierEasing(0f, 0f, .58f, 1f)), label = "thumbnail visibility")
            if (playerMounted && !fullscreen && !(glass && (opening || returning))) {
                if (media.size > 1) {
                    GalleryFilmstrip(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = thumbBottom)
                            .graphicsLayer { alpha = thumbnailAlpha * motion.position },
                        currentFilmstripSize(viewport),
                    ) { thumbWidth, _, padding, stripScale ->
                        HorizontalPager(thumbnails, flingBehavior = rememberGalleryThumbnailFling(thumbnails), overscrollEffect = null, userScrollEnabled = controls && !opening && !returning, pageSize = PageSize.Fixed(thumbWidth), contentPadding = padding, modifier = Modifier.fillMaxSize()) { index ->
                            val item = media[index]; val selected = pager.currentPage == index
                            Box(Modifier.fillMaxSize().padding(horizontal = 3.dp * stripScale, vertical = 2.dp * stripScale).clip(RoundedCornerShape(8.dp * stripScale)).border(2.dp * stripScale, if (selected) Color.White else Color.Transparent, RoundedCornerShape(8.dp * stripScale)).feedbackClickable(enabled = controls && !opening && !returning, type = HapticFeedbackType.KeyboardTap) { scrollOwner = 0; zoomed = false; pager.requestScrollToPage(index); thumbnails.requestScrollToPage(index) }) { AsyncImage(mediaRequest(context, item.thumbnail.ifEmpty { item.original }, maxOf(160, with(density) { thumbWidth.roundToPx() })), "第 ${index + 1} 项", Modifier.fillMaxSize().padding(2.dp * stripScale).clip(RoundedCornerShape(6.dp * stripScale)), contentScale = ContentScale.Crop); if (item.isVideo) Icon(Icons.Rounded.PlayCircleFilled, null, Modifier.align(Alignment.Center).size(20.dp * stripScale), tint = Color.White); if (!selected) Box(Modifier.matchParentSize().padding(2.dp * stripScale).clip(RoundedCornerShape(6.dp * stripScale)).background(Color.White.copy(alpha = .5f))) }
                        }
                    }
                }
                if (controls && !opening && !returning) Row(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(96.dp)) { GalleryIcon(Icons.Rounded.ArrowBack, "关闭", glass, translucent, ::dismiss) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text("${pager.currentPage + 1} / ${media.size}", Modifier.background(Color.Black.copy(alpha = .45f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 6.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    Row(Modifier.width(96.dp), horizontalArrangement = Arrangement.End) {
                        val item = if (layoutItem.isVideo) layoutItem.copy(video = currentVideo) else layoutItem
                        GalleryIcon(Icons.Rounded.Download, if (!item.isVideo) "保存图片" else "保存视频", glass, translucent) {
                            if (settlement.readyPage == pager.currentPage) save(item)
                        }
                    }
                }
            }
        }
        }
    }
}
