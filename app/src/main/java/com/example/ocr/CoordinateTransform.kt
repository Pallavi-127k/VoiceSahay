package com.example.ocr

import com.example.model.NormalizedBox
import kotlin.math.max
import kotlin.math.min

data class FittedImageRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val isValid: Boolean get() = width > 0f && height > 0f
}

data class DisplayRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/**
 * Pure, deterministic coordinate transformation helpers.
 * All form field coordinates remain normalized (0.0..1.0) in source image space and are
 * converted to display coordinates only at render time using the exact fitted image bounds.
 */
object CoordinateTransform {

    fun computeFittedImageRect(
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Int,
        imageHeight: Int
    ): FittedImageRect {
        if (containerWidth <= 0f || containerHeight <= 0f) {
            return FittedImageRect(0f, 0f, 0f, 0f)
        }
        if (imageWidth <= 0 || imageHeight <= 0) {
            return FittedImageRect(0f, 0f, containerWidth, containerHeight)
        }
        val scale = min(
            containerWidth / imageWidth.toFloat(),
            containerHeight / imageHeight.toFloat()
        )
        val fittedWidth = imageWidth * scale
        val fittedHeight = imageHeight * scale
        val left = (containerWidth - fittedWidth) / 2f
        val top = (containerHeight - fittedHeight) / 2f
        return FittedImageRect(
            left = left,
            top = top,
            width = fittedWidth,
            height = fittedHeight
        )
    }

    fun normalizedToDisplayRect(
        box: NormalizedBox,
        fittedRect: FittedImageRect
    ): DisplayRect {
        val left = fittedRect.left + box.x.coerceIn(0f, 1f) * fittedRect.width
        val top = fittedRect.top + box.y.coerceIn(0f, 1f) * fittedRect.height
        val width = box.width.coerceIn(0f, 1f - box.x.coerceIn(0f, 1f)) * fittedRect.width
        val height = box.height.coerceIn(0f, 1f - box.y.coerceIn(0f, 1f)) * fittedRect.height
        return DisplayRect(
            left = left,
            top = top,
            width = max(0f, width),
            height = max(0f, height)
        )
    }

    /**
     * Converts a screen/container tap position back to normalized image coordinates (0..1),
     * accounting for ContentScale.Fit letterboxing as well as centered graphicsLayer zoom & pan.
     */
    fun displayTapToNormalizedPoint(
        tapX: Float,
        tapY: Float,
        containerWidth: Float,
        containerHeight: Float,
        fittedRect: FittedImageRect,
        zoomScale: Float = 1f,
        panOffsetX: Float = 0f,
        panOffsetY: Float = 0f
    ): Pair<Float, Float>? {
        if (!fittedRect.isValid || zoomScale <= 0f) return null
        val pivotX = containerWidth / 2f
        val pivotY = containerHeight / 2f
        val unscaledX = ((tapX - panOffsetX) - pivotX) / zoomScale + pivotX
        val unscaledY = ((tapY - panOffsetY) - pivotY) / zoomScale + pivotY

        if (unscaledX < fittedRect.left || unscaledX > fittedRect.right ||
            unscaledY < fittedRect.top || unscaledY > fittedRect.bottom
        ) {
            return null
        }

        val normX = ((unscaledX - fittedRect.left) / fittedRect.width).coerceIn(0f, 1f)
        val normY = ((unscaledY - fittedRect.top) / fittedRect.height).coerceIn(0f, 1f)
        return normX to normY
    }

    fun rotateBoxClockwise(box: NormalizedBox, clockwiseDegrees: Int): NormalizedBox {
        val normalizedDeg = ((clockwiseDegrees % 360) + 360) % 360
        return when (normalizedDeg) {
            90 -> NormalizedBox(
                x = (1f - box.bottom).coerceIn(0f, 1f),
                y = box.x.coerceIn(0f, 1f),
                width = box.height.coerceIn(0f, 1f),
                height = box.width.coerceIn(0f, 1f)
            )
            180 -> NormalizedBox(
                x = (1f - box.right).coerceIn(0f, 1f),
                y = (1f - box.bottom).coerceIn(0f, 1f),
                width = box.width.coerceIn(0f, 1f),
                height = box.height.coerceIn(0f, 1f)
            )
            270 -> NormalizedBox(
                x = box.y.coerceIn(0f, 1f),
                y = (1f - box.right).coerceIn(0f, 1f),
                width = box.height.coerceIn(0f, 1f),
                height = box.width.coerceIn(0f, 1f)
            )
            else -> box
        }
    }

    /**
     * Remaps a normalized bounding box from original image coordinates into a cropped image
     * specified by [cropRect] (also normalized in 0..1 of original image). Returns null if the
     * box lies completely outside the crop region.
     */
    fun cropNormalizedBox(box: NormalizedBox, cropRect: NormalizedBox): NormalizedBox? {
        if (cropRect.isEmpty || box.isEmpty) return null
        val interLeft = max(box.x, cropRect.x)
        val interTop = max(box.y, cropRect.y)
        val interRight = min(box.right, cropRect.right)
        val interBottom = min(box.bottom, cropRect.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return null

        return NormalizedBox(
            x = ((interLeft - cropRect.x) / cropRect.width).coerceIn(0f, 1f),
            y = ((interTop - cropRect.y) / cropRect.height).coerceIn(0f, 1f),
            width = ((interRight - interLeft) / cropRect.width).coerceIn(0f, 1f),
            height = ((interBottom - interTop) / cropRect.height).coerceIn(0f, 1f)
        )
    }
}
