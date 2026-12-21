package com.example.foscamcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View

class FaceOverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val boxPaint = Paint().apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    private val textPaint = Paint().apply {
        color = Color.GREEN
        textSize = 42f
        isFakeBoldText = true
    }

    private var faceRects: List<Rect> = emptyList()
    private var imageWidth: Int = 640
    private var imageHeight: Int = 480

    fun setFaces(rects: List<Rect>, srcWidth: Int = 640, srcHeight: Int = 480) {
        updateFaces(rects, srcWidth, srcHeight)
    }

    fun updateFaces(rects: List<Rect>, srcWidth: Int, srcHeight: Int) {
        faceRects = rects
        imageWidth = srcWidth
        imageHeight = srcHeight
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (faceRects.isEmpty() || imageWidth == 0 || imageHeight == 0) return

        val scaleX = width.toFloat() / imageWidth
        val scaleY = height.toFloat() / imageHeight

        for (rect in faceRects) {
            val left = rect.left * scaleX
            val top = rect.top * scaleY
            val right = rect.right * scaleX
            val bottom = rect.bottom * scaleY

            canvas.drawRect(left, top, right, bottom, boxPaint)
            canvas.drawText("Обличчя", left, (top - 10f).coerceAtLeast(40f), textPaint)
        }
    }
}
