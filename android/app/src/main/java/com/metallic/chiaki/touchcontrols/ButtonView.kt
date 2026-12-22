// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import com.pylux.stream.R

class ButtonView @JvmOverloads constructor(
	context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr)
{
	private val haptics = ButtonHaptics(context)

	var buttonPressed = false
		private set(value)
		{
			val diff = field != value
			field = value
			if(diff)
			{
				if(value)
					haptics.trigger()
				invalidate()
				buttonPressedCallback?.let { it(field) }
			}
		}

	var buttonPressedCallback: ((Boolean) -> Unit)? = null

	private val drawableIdle: Drawable?
	private val drawablePressed: Drawable?

	init
	{
		context.theme.obtainStyledAttributes(attrs, R.styleable.ButtonView, 0, 0).apply {
			drawableIdle = getDrawable(R.styleable.ButtonView_drawableIdle)
			drawablePressed = getDrawable(R.styleable.ButtonView_drawablePressed)
			recycle()
		}

		isClickable = true
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		val drawable = if(buttonPressed) drawablePressed else drawableIdle
		drawable?.setBounds(paddingLeft, paddingTop, width - paddingRight, height - paddingBottom)
		drawable?.draw(canvas)
	}

	/**
	 * If this button overlaps with others in the same layout,
	 * let the one whose center is closest to the touch handle it.
	 *
	 * Done in the parent's coordinate space through each button's real transform (scale and
	 * offset from the layout customisation), so resized or moved buttons are hit exactly where
	 * they are drawn.
	 */
	private fun bestFittingTouchView(x: Float, y: Float): View
	{
		val parentView = parent as? ViewGroup ?: return this
		val point = floatArrayOf(x, y)
		matrix.mapPoints(point)
		val touchX: Float = point[0] + left.toFloat()
		val touchY: Float = point[1] + top.toFloat()
		val inverse = Matrix()
		var best: View? = null
		var bestDistance = Float.MAX_VALUE
		for(child in parentView.children)
		{
			if(child !is ButtonView || !child.matrix.invert(inverse))
				continue
			val local = floatArrayOf(touchX - child.left, touchY - child.top)
			inverse.mapPoints(local)
			if(!isInsideDrawableBounds(local[0], local[1], child.paddingLeft, child.paddingTop, child.width - child.paddingRight, child.height - child.paddingBottom))
				continue
			val center = floatArrayOf(child.width / 2f, child.height / 2f)
			child.matrix.mapPoints(center)
			val dx = touchX - (center[0] + child.left)
			val dy = touchY - (center[1] + child.top)
			val distance = dx * dx + dy * dy
			if(distance < bestDistance)
			{
				bestDistance = distance
				best = child
			}
		}
		return best ?: this
	}

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
				val x = event.getX(event.actionIndex)
				val y = event.getY(event.actionIndex)
				if(!isInsideDrawableBounds(x, y, paddingLeft, paddingTop, width - paddingRight, height - paddingBottom))
					return false
				if(bestFittingTouchView(x, y) != this)
					return false
				buttonPressed = true
			}
			MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
				buttonPressed = false
			}
		}
		return true
	}
}
