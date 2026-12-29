package com.lurk

import android.graphics.Bitmap
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.*

internal fun galleryChromeAlpha(scrim: Float): Float {
    val t = (scrim / 0.6f).coerceIn(0f, 1f)
    return 1f - t * t * (3f - 2f * t)
}

internal data class ImageGeometry(val viewport: Rect, val plane: Rect, val radius: Float = 0f)
internal data class ImageFlight(
    val bitmap: Bitmap, val from: ImageGeometry, val to: ImageGeometry, val landingBitmap: Bitmap? = null,
    val anchor: GalleryAnchor? = null, val returning: Boolean = false,
)

internal data class GalleryAnchor(
    val bounds: Rect,
    val visible: Rect,
    val obscured: Float = 0f,
    val inWindow: Rect = visible,
) {
    val retainedHeight: Float get() = if (obscured > 0f) visible.top - bounds.top else 0f

    fun hostedClipTo(destination: Rect, fraction: Float): Rect = lerp(inWindow, destination, fraction)

    // Travel on the full image plane. Reveal the portion above the bar only on the fullscreen
    // half of the flight. Reversing at any progress must produce exactly the same clip.
    fun clipTo(destination: Rect, fraction: Float): Rect {
        val clip = lerp(visible, destination, fraction)
        if (obscured == 0f) return clip
        val imageTop = clip.top - obscured * (1f - fraction)
        val t = (fraction * 2f - 1f).coerceIn(0f, 1f)
        val edge = visible.top + minOf(0f, destination.top - visible.top) * t * t * (3f - 2f * t)
        val top = maxOf(imageTop, edge).coerceAtMost(clip.bottom)
        return Rect(clip.left, top, clip.right, clip.bottom)
    }
}

internal fun galleryAnchor(bounds: Rect, visible: Rect, header: Rect?): GalleryAnchor? {
    if (bounds.isEmpty || visible.isEmpty) return null
    // Only the page's top overlay can mask the upper edge. Ancestor clipping still applies.
    if (header == null || header.isEmpty || header.top > visible.top || header.bottom <= visible.top ||
        header.left >= visible.right || header.right <= visible.left
    ) return GalleryAnchor(bounds, visible, inWindow = visible)
    if (header.bottom >= visible.bottom) return null
    return GalleryAnchor(
        bounds,
        Rect(visible.left, header.bottom, visible.right, visible.bottom),
        header.bottom - visible.top,
        inWindow = visible,
    )
}

private val galleryBarrierEasing = CubicBezierEasing(.25f, .1f, .25f, 1f)

internal fun galleryBackdropAlpha(routeAlpha: Float): Float {
    val barrierAlpha = galleryBarrierEasing.transform(routeAlpha)
    return routeAlpha + barrierAlpha * (1f - routeAlpha)
}

internal fun galleryHeroProgress(progress: Float): Float =
    FastOutSlowInEasing.transform(progress.coerceIn(0f, 1f))

internal fun visibleGalleryGeometry(geometry: ImageGeometry, screen: Rect, horizontalOffset: Float): ImageGeometry {
    val offset = Offset(horizontalOffset, 0f)
    return geometry.copy(viewport = geometry.viewport.translate(offset).intersect(screen), plane = geometry.plane.translate(offset))
}

// ExtendedImage's critically damped fling, also used by RedNote's image player.
internal fun galleryPanProgress(seconds: Float): Float {
    val t = seconds.coerceAtLeast(0f).toDouble()
    val rate = sqrt(500.0)
    return (1.01 + (-1.01 + (.4 - rate * 1.01) * t) * exp(-rate * t)).toFloat().coerceIn(0f, 1f)
}

internal fun boundedImagePan(offset: Offset, plane: Rect, viewport: Rect, scale: Float): Offset {
    val x = ((plane.width * scale - viewport.width) / 2f).coerceAtLeast(0f)
    val y = ((plane.height * scale - viewport.height) / 2f).coerceAtLeast(0f)
    return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
}

internal fun snapshotGalleryDrawable(drawable: android.graphics.drawable.Drawable): Bitmap? {
    if (drawable is android.graphics.drawable.BitmapDrawable) return drawable.bitmap.takeUnless { it.isRecycled }
    val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
    val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
    val ratio = min(1f, 2400f / max(width, height))
    val bitmap = Bitmap.createBitmap(max(1, (width * ratio).roundToInt()), max(1, (height * ratio).roundToInt()), Bitmap.Config.ARGB_8888)
    val bounds = android.graphics.Rect(drawable.bounds)
    return try {
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(android.graphics.Canvas(bitmap))
        bitmap
    } catch (_: RuntimeException) { bitmap.recycle(); null }
    finally { drawable.bounds = bounds }
}

internal fun fittedImagePlane(viewport: Rect, pixels: Size, crop: Boolean): Rect {
    require(pixels.width > 0f && pixels.height > 0f && !viewport.isEmpty)
    val sx = viewport.width / pixels.width; val sy = viewport.height / pixels.height
    val scale = if (crop) max(sx, sy) else min(sx, sy)
    val half = Offset(pixels.width * scale / 2f, pixels.height * scale / 2f)
    return Rect(viewport.center - half, viewport.center + half)
}

internal fun imageGeometryAt(flight: ImageFlight, progress: Float): ImageGeometry {
    val t = progress.coerceIn(0f, 1f)
    return ImageGeometry(lerp(flight.from.viewport, flight.to.viewport, t), lerp(flight.from.plane, flight.to.plane, t),
        flight.from.radius + (flight.to.radius - flight.from.radius) * t)
}

internal fun transformedImagePlane(plane: Rect, viewport: Rect, scale: Float, pan: Offset): Rect =
    Rect(viewport.center + (plane.topLeft - viewport.center) * scale + pan,
        viewport.center + (plane.bottomRight - viewport.center) * scale + pan)

@Composable
internal fun GalleryImageFlight(
    flight: ImageFlight,
    hosted: Boolean = false,
    excludeRect: Rect? = null,
    progress: () -> Float,
) {
    val painter = remember { GalleryFlightPainter() }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        drawIntoCanvas {
            if (excludeRect != null) {
                val c = it.nativeCanvas
                c.save()
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    c.clipOutRect(excludeRect.left, excludeRect.top, excludeRect.right, excludeRect.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    c.clipRect(excludeRect.left, excludeRect.top, excludeRect.right, excludeRect.bottom, android.graphics.Region.Op.DIFFERENCE)
                }
                painter.draw(c, flight, progress(), hosted = hosted)
                c.restore()
            } else {
                painter.draw(it.nativeCanvas, flight, progress(), hosted = hosted)
            }
        }
    }
}

internal fun drawGalleryFlight(canvas: android.graphics.Canvas, flight: ImageFlight, progress: Float, hosted: Boolean = false) =
    GalleryFlightPainter().draw(canvas, flight, progress, hosted = hosted)

internal class GalleryFlightPainter {
    private val viewport = android.graphics.RectF()
    private val plane = android.graphics.RectF()
    private val path = android.graphics.Path()
    private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val blend = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)

    fun draw(canvas: android.graphics.Canvas, flight: ImageFlight, progress: Float, hosted: Boolean = false) {
        val geometry = imageGeometryAt(flight, progress)
        viewport.set(geometry.viewport.left, geometry.viewport.top, geometry.viewport.right, geometry.viewport.bottom)
        plane.set(geometry.plane.left, geometry.plane.top, geometry.plane.right, geometry.plane.bottom)
        val landing = flight.landingBitmap?.takeUnless { it === flight.bitmap || it.isRecycled }
        val landingAlpha = ((progress - .8f) * 5f * 255f).roundToInt().coerceIn(0, 255)
        val clip = if (hosted) {
            if (flight.returning) flight.anchor?.hostedClipTo(flight.from.viewport, 1f - progress)
            else flight.anchor?.hostedClipTo(flight.to.viewport, progress)
        } else {
            if (flight.returning) flight.anchor?.clipTo(flight.from.viewport, 1f - progress)
            else flight.anchor?.clipTo(flight.to.viewport, progress)
        }
        if (clip?.isEmpty == true) return
        canvas.save()
        if (clip != null) canvas.clipRect(clip.left, clip.top, clip.right, clip.bottom)
        if (geometry.radius > 0f) {
            path.rewind()
            path.addRoundRect(viewport, geometry.radius, geometry.radius, android.graphics.Path.Direction.CW)
            canvas.clipPath(path)
        } else canvas.clipRect(viewport)
        if (landing == null || landingAlpha == 0) {
            canvas.drawBitmap(flight.bitmap, null, plane, paint)
        } else if (landingAlpha == 255) {
            canvas.drawBitmap(landing, null, plane, paint)
        } else {
            // Blend premultiplied pixels in a bounded layer so transparent images stay transparent.
            val layer = canvas.saveLayer(viewport, null)
            paint.alpha = 255 - landingAlpha
            canvas.drawBitmap(flight.bitmap, null, plane, paint)
            paint.alpha = landingAlpha
            paint.xfermode = blend
            canvas.drawBitmap(landing, null, plane, paint)
            paint.alpha = 255
            paint.xfermode = null
            canvas.restoreToCount(layer)
        }
        canvas.restore()
    }
}
