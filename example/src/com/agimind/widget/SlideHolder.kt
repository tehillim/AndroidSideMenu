package com.agimind.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Region.Op
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.Animation
import android.view.animation.DecelerateInterpolator
import android.view.animation.Transformation
import android.widget.FrameLayout
import kotlin.collections.ArrayDeque
import kotlin.math.abs

class SlideHolder @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        const val DIRECTION_LEFT = 1
        const val DIRECTION_RIGHT = -1

        private const val MODE_READY = 0
        private const val MODE_SLIDE = 1
        private const val MODE_FINISHED = 2

        private const val FRAME_REDRAW_INTERVAL = 5
        private const val SLIDE_TRIGGER_DISTANCE = 50
        private const val SLIDE_SPEED = 0.6f
    }

    private var cachedBitmap: Bitmap? = null
    private var cachedCanvas: Canvas? = null
    private val cachedPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    private var mode = MODE_READY
    private var direction = DIRECTION_LEFT

    private var offset = 0
    private var startOffset = 0
    private var endOffset = 0

    private var slideEnabled = true
    private var interceptTouch = true
    private var alwaysOpened = false
    private var dispatchWhenOpened = false

    private val whenReady = ArrayDeque<() -> Unit>()

    private var listener: OnSlideListener? = null

    private var frame = 0
    private var historicalX = 0f
    private var closeOnRelease = false

    override fun setEnabled(enabled: Boolean) {
        slideEnabled = enabled
    }

    override fun isEnabled(): Boolean = slideEnabled

    /**
     * Sets the direction in which the holder opens.
     */
    fun setDirection(direction: Int) {
        closeImmediately()
        this.direction = direction
    }

    /**
     * Controls whether touch events are intercepted to handle swiping.
     */
    fun setAllowInterceptTouch(allow: Boolean) {
        interceptTouch = allow
    }

    fun isAllowedInterceptTouch(): Boolean = interceptTouch

    /**
     * Controls whether touch events are dispatched to the main layout when opened.
     */
    fun setDispatchTouchWhenOpened(dispatch: Boolean) {
        dispatchWhenOpened = dispatch
    }

    fun isDispatchTouchWhenOpened(): Boolean = dispatchWhenOpened

    /**
     * Forces the menu to remain opened and disables swiping.
     */
    fun setAlwaysOpened(opened: Boolean) {
        alwaysOpened = opened
        requestLayout()
    }

    fun setOnSlideListener(listener: OnSlideListener?) {
        this.listener = listener
    }

    fun isOpened(): Boolean = alwaysOpened || mode == MODE_FINISHED

    fun toggle(immediately: Boolean) {
        if (immediately) {
            toggleImmediately()
        } else {
            toggle()
        }
    }

    fun toggle() {
        if (isOpened()) {
            close()
        } else {
            open()
        }
    }

    fun toggleImmediately() {
        if (isOpened()) {
            closeImmediately()
        } else {
            openImmediately()
        }
    }

    fun open(): Boolean {
        if (isOpened() || alwaysOpened || mode == MODE_SLIDE) {
            return false
        }

        if (!isReadyForSlide()) {
            whenReady.addLast { open() }
            return true
        }

        initSlideMode()
        startAnimation(SlideAnimation(offset.toFloat(), endOffset.toFloat()).apply {
            setAnimationListener(openListener)
        })
        invalidate()
        return true
    }

    fun openImmediately(): Boolean {
        if (isOpened() || alwaysOpened || mode == MODE_SLIDE) {
            return false
        }

        if (!isReadyForSlide()) {
            whenReady.addLast { openImmediately() }
            return true
        }

        menuView()?.visibility = View.VISIBLE
        mode = MODE_FINISHED
        requestLayout()
        listener?.onSlideCompleted(true)
        return true
    }

    fun close(): Boolean {
        if (!isOpened() || alwaysOpened || mode == MODE_SLIDE) {
            return false
        }

        if (!isReadyForSlide()) {
            whenReady.addLast { close() }
            return true
        }

        initSlideMode()
        startAnimation(SlideAnimation(offset.toFloat(), endOffset.toFloat()).apply {
            setAnimationListener(closeListener)
        })
        invalidate()
        return true
    }

    fun closeImmediately(): Boolean {
        if (!isOpened() || alwaysOpened || mode == MODE_SLIDE) {
            return false
        }

        if (!isReadyForSlide()) {
            whenReady.addLast { closeImmediately() }
            return true
        }

        menuView()?.visibility = View.GONE
        mode = MODE_READY
        requestLayout()
        listener?.onSlideCompleted(false)
        return true
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val parentLeft = 0
        val parentTop = 0
        val parentRight = r - l
        val parentBottom = b - t

        val menu = menuView() ?: return
        val main = mainView() ?: return

        val menuWidth = menu.measuredWidth
        if (direction == DIRECTION_LEFT) {
            menu.layout(parentLeft, parentTop, parentLeft + menuWidth, parentBottom)
        } else {
            menu.layout(parentRight - menuWidth, parentTop, parentRight, parentBottom)
        }

        offset = when {
            alwaysOpened -> if (direction == DIRECTION_LEFT) menuWidth else 0
            mode == MODE_FINISHED -> direction * menuWidth
            mode == MODE_READY -> 0
            else -> offset
        }

        main.layout(parentLeft + offset, parentTop, parentLeft + offset + main.measuredWidth, parentBottom)
        invalidate()

        while (true) {
            val action = whenReady.removeFirstOrNull() ?: break
            action.invoke()
        }
    }

    private fun isReadyForSlide(): Boolean = width > 0 && height > 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val menu = menuView()
        val main = mainView()

        if (alwaysOpened && menu != null && main != null) {
            measureChild(menu, widthMeasureSpec, heightMeasureSpec)
            val layoutParams = (main.layoutParams as? LayoutParams) ?: LayoutParams(main.layoutParams)
            if (direction == DIRECTION_LEFT) {
                layoutParams.leftMargin = menu.measuredWidth
                layoutParams.rightMargin = 0
            } else {
                layoutParams.rightMargin = menu.measuredWidth
                layoutParams.leftMargin = 0
            }
            main.layoutParams = layoutParams
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun dispatchDraw(canvas: Canvas) {
        try {
            if (mode == MODE_SLIDE) {
                mainView()?.let { main ->
                    if (++frame % FRAME_REDRAW_INTERVAL == 0) {
                        cachedCanvas?.let { main.draw(it) }
                    }
                }

                menuView()?.let { menu ->
                    val cached = cachedBitmap
                    canvas.save()
                    try {
                        if (direction == DIRECTION_LEFT) {
                            canvas.clipRect(0, 0, offset, menu.height, Op.REPLACE)
                        } else {
                            val menuWidth = menu.width
                            val menuLeft = menu.left
                            canvas.clipRect(menuLeft + menuWidth + offset, 0, menuLeft + menuWidth, menu.height, Op.REPLACE)
                        }
                        canvas.translate(menu.left.toFloat(), menu.top.toFloat())
                        canvas.translate(-menu.scrollX.toFloat(), -menu.scrollY.toFloat())
                        menu.draw(canvas)
                    } finally {
                        canvas.restore()
                    }
                    if (cached != null && !cached.isRecycled) {
                        canvas.drawBitmap(cached, offset.toFloat(), 0f, cachedPaint)
                    }
                }
            } else {
                if (!alwaysOpened && mode == MODE_READY) {
                    menuView()?.visibility = View.GONE
                }
                super.dispatchDraw(canvas)
            }
        } catch (_: IndexOutOfBoundsException) {
            // Guard against crashes on specific devices when the child view is empty.
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (((!slideEnabled || !interceptTouch) && mode == MODE_READY) || alwaysOpened) {
            return super.dispatchTouchEvent(ev)
        }

        if (mode != MODE_FINISHED) {
            onTouchEvent(ev)
            if (mode != MODE_SLIDE) {
                super.dispatchTouchEvent(ev)
            } else {
                val cancelEvent = MotionEvent.obtain(ev)
                cancelEvent.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancelEvent)
                cancelEvent.recycle()
            }
            return true
        } else {
            val menu = menuView() ?: return super.dispatchTouchEvent(ev)
            val action = ev.actionMasked
            val rect = Rect()
            menu.getHitRect(rect)
            if (!rect.contains(ev.x.toInt(), ev.y.toInt())) {
                if (action == MotionEvent.ACTION_UP && closeOnRelease && !dispatchWhenOpened) {
                    close()
                    closeOnRelease = false
                } else {
                    if (action == MotionEvent.ACTION_DOWN && !dispatchWhenOpened) {
                        closeOnRelease = true
                    }
                    onTouchEvent(ev)
                }
                if (dispatchWhenOpened) {
                    super.dispatchTouchEvent(ev)
                }
                return true
            } else {
                onTouchEvent(ev)
                ev.offsetLocation(-menu.left.toFloat(), -menu.top.toFloat())
                menu.dispatchTouchEvent(ev)
                return true
            }
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val handled = handleTouchEvent(ev)
        invalidate()
        return handled
    }

    private fun handleTouchEvent(ev: MotionEvent): Boolean {
        if (!slideEnabled) {
            return false
        }

        val x = ev.x
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                historicalX = x
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val diff = x - historicalX
                if ((direction * diff > SLIDE_TRIGGER_DISTANCE && mode == MODE_READY) ||
                    (direction * diff < -SLIDE_TRIGGER_DISTANCE && mode == MODE_FINISHED)
                ) {
                    historicalX = x
                    initSlideMode()
                } else if (mode == MODE_SLIDE) {
                    offset += diff.toInt()
                    historicalX = x
                    if (!isSlideAllowed()) {
                        finishSlide()
                    }
                } else {
                    return false
                }
            }
            MotionEvent.ACTION_UP -> {
                if (mode == MODE_SLIDE) {
                    finishSlide()
                }
                closeOnRelease = false
                return false
            }
        }
        return mode == MODE_SLIDE
    }

    private fun initSlideMode() {
        closeOnRelease = false

        val main = mainView() ?: return
        val menu = menuView() ?: return

        if (mode == MODE_READY) {
            startOffset = 0
            endOffset = direction * menu.width
        } else {
            startOffset = direction * menu.width
            endOffset = 0
        }

        offset = startOffset

        val needsBitmap = cachedBitmap?.let { bitmap ->
            bitmap.isRecycled || bitmap.width != main.width || bitmap.height != main.height
        } ?: true

        if (needsBitmap && main.width > 0 && main.height > 0) {
            cachedBitmap?.recycle()
            cachedBitmap = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
            cachedCanvas = cachedBitmap?.let { Canvas(it) }
        }

        cachedCanvas?.let { canvas ->
            canvas.save()
            canvas.translate(-main.scrollX.toFloat(), -main.scrollY.toFloat())
            main.draw(canvas)
            canvas.restore()
        }

        mode = MODE_SLIDE
        menu.visibility = View.VISIBLE
    }

    private fun isSlideAllowed(): Boolean {
        val offsetProduct = direction * offset
        val startProduct = direction * startOffset
        val endProduct = direction * endOffset

        return (endProduct > 0 && offsetProduct < endProduct && offsetProduct >= startProduct) ||
            (endOffset == 0 && offsetProduct > endProduct && offsetProduct <= startProduct)
    }

    private fun completeOpening() {
        val menu = menuView() ?: return
        offset = direction * menu.width
        requestLayout()
        post {
            mode = MODE_FINISHED
            menu.visibility = View.VISIBLE
        }
        listener?.onSlideCompleted(true)
    }

    private fun completeClosing() {
        val menu = menuView() ?: return
        offset = 0
        requestLayout()
        post {
            mode = MODE_READY
            menu.visibility = View.GONE
        }
        listener?.onSlideCompleted(false)
    }

    private val openListener = object : Animation.AnimationListener {
        override fun onAnimationStart(animation: Animation) = Unit
        override fun onAnimationRepeat(animation: Animation) = Unit
        override fun onAnimationEnd(animation: Animation) {
            completeOpening()
        }
    }

    private val closeListener = object : Animation.AnimationListener {
        override fun onAnimationStart(animation: Animation) = Unit
        override fun onAnimationRepeat(animation: Animation) = Unit
        override fun onAnimationEnd(animation: Animation) {
            completeClosing()
        }
    }

    private fun finishSlide() {
        val endProduct = direction * endOffset
        val offsetProduct = direction * offset
        val startProduct = direction * startOffset

        if (endProduct > 0) {
            if (offsetProduct > endProduct / 2) {
                if (offsetProduct > endProduct) offset = endOffset
                startAnimation(SlideAnimation(offset.toFloat(), endOffset.toFloat()).apply {
                    setAnimationListener(openListener)
                })
            } else {
                if (offsetProduct < startProduct) offset = startOffset
                startAnimation(SlideAnimation(offset.toFloat(), startOffset.toFloat()).apply {
                    setAnimationListener(closeListener)
                })
            }
        } else {
            if (offsetProduct < startProduct / 2) {
                if (offsetProduct < endProduct) offset = endOffset
                startAnimation(SlideAnimation(offset.toFloat(), endOffset.toFloat()).apply {
                    setAnimationListener(closeListener)
                })
            } else {
                if (offsetProduct > startProduct) offset = startOffset
                startAnimation(SlideAnimation(offset.toFloat(), startOffset.toFloat()).apply {
                    setAnimationListener(openListener)
                })
            }
        }
    }

    private inner class SlideAnimation(fromX: Float, toX: Float) : Animation() {
        private val start = fromX
        private val end = toX

        init {
            interpolator = DecelerateInterpolator()
            duration = (abs(end - start) / SLIDE_SPEED).toLong()
        }

        override fun applyTransformation(interpolatedTime: Float, t: Transformation) {
            super.applyTransformation(interpolatedTime, t)
            val animatedOffset = (end - start) * interpolatedTime + start
            offset = animatedOffset.toInt()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN) {
                postInvalidateOnAnimation()
            } else {
                @Suppress("DEPRECATION")
                postInvalidate()
            }
        }
    }

    fun interface OnSlideListener {
        fun onSlideCompleted(opened: Boolean)
    }

    private fun menuView(): View? = if (childCount > 0) getChildAt(0) else null
    private fun mainView(): View? = if (childCount > 1) getChildAt(1) else null
}
