package com.example.foscamcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class FaceOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var faces: List<Rect> = emptyList()
    private var imageWidth: Int = 1
    private var imageHeight: Int = 1

    private val paint = Paint().apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 5f
        isAntiAlias = true
    }

    fun setFaces(boxes: List<Rect>, imgWidth: Int, imgHeight: Int) {
        this.faces = boxes
        this.imageWidth = imgWidth.coerceAtLeast(1)
        this.imageHeight = imgHeight.coerceAtLeast(1)
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (faces.isEmpty() || width == 0 || height == 0) return

        // Учитываем fitCenter у ImageView, чтобы рамки точно ложились на лицо
        val scale = minOf(
            width.toFloat() / imageWidth.toFloat(),
            height.toFloat() / imageHeight.toFloat()
        )
        val offsetX = (width - imageWidth * scale) / 2f
        val offsetY = (height - imageHeight * scale) / 2f

        for (rect in faces) {
            val mappedRect = RectF(
                rect.left * scale + offsetX,
                rect.top * scale + offsetY,
                rect.right * scale + offsetX,
                rect.bottom * scale + offsetY
            )
            canvas.drawRect(mappedRect, paint)
        }
    }
}
