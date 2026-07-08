package com.offpolice.eporner

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

class AspectFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var aspectRatio: Float = 1.77778f // Default 16:9

    init {
        context.theme.obtainStyledAttributes(
            attrs,
            R.styleable.AspectFrameLayout,
            0, 0
        ).apply {
            try {
                aspectRatio = getFloat(R.styleable.AspectFrameLayout_aspectRatio, 1.77778f)
            } finally {
                recycle()
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)

        if (widthMode == MeasureSpec.EXACTLY || widthMode == MeasureSpec.AT_MOST) {
            val calculatedHeight = (widthSize / aspectRatio).toInt()
            val newHeightSpec = MeasureSpec.makeMeasureSpec(calculatedHeight, MeasureSpec.EXACTLY)
            super.onMeasure(widthMeasureSpec, newHeightSpec)
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}
