// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.metallic.chiaki.common.Preferences
import com.pylux.stream.R
import com.pylux.stream.databinding.DialogTouchControlsCustomiseBinding

/**
 * Edits the on-screen button layout (size, transparency, position, "always visible") from the
 * Settings screen, with no console or stream needed. It shows the same controls fragment the
 * stream uses and the same customise panel, and saves through the same Preferences, so what you
 * set here is exactly what appears in a stream.
 */
class TouchControlsEditorActivity : AppCompatActivity()
{
	private lateinit var preferences: Preferences
	private lateinit var root: FrameLayout
	private var panel: View? = null

	private val controlsFragment: DefaultTouchControlsFragment?
		get() = supportFragmentManager.findFragmentById(R.id.editorControlsFragment) as? DefaultTouchControlsFragment

	override fun onCreate(savedInstanceState: Bundle?)
	{
		preferences = Preferences(this)
		setTheme(preferences.getStreamThemeStyleRes())
		super.onCreate(savedInstanceState)
		setContentView(R.layout.activity_touch_controls_editor)
		root = findViewById(R.id.mainStreamLayout)

		WindowCompat.setDecorFitsSystemWindows(window, false)
		WindowInsetsControllerCompat(window, window.decorView).apply {
			hide(WindowInsetsCompat.Type.systemBars())
			systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
		}

		// Wait until the controls fragment's views exist before showing the panel over them.
		root.post { showPanel(null) }
	}

	private fun hidePanel()
	{
		panel?.let { root.removeView(it) }
		panel = null
		controlsFragment?.setCustomizationPanelVisible(false)
	}

	private fun showPanel(initialControl: TouchControl?)
	{
		hidePanel()
		val binding = DialogTouchControlsCustomiseBinding.inflate(layoutInflater)
		val controls = TouchControl.values()
		binding.touchControlSpinner.adapter = ArrayAdapter(
			this,
			R.layout.item_touch_control_spinner,
			controls.map { getString(it.labelRes) }
		).apply { setDropDownViewResource(R.layout.item_touch_control_spinner) }
		initialControl?.let { binding.touchControlSpinner.setSelection(controls.indexOf(it), false) }

		binding.touchControlSizeSeekBar.max = TouchControlStyle.MAX_SIZE_PERCENT - TouchControlStyle.MIN_SIZE_PERCENT
		binding.touchControlOpacitySeekBar.max = TouchControlStyle.MAX_OPACITY_PERCENT - TouchControlStyle.MIN_OPACITY_PERCENT

		var loading = false
		fun selectedControl() = controls[binding.touchControlSpinner.selectedItemPosition]
		fun selectedStyle(): TouchControlStyle
		{
			val existing = preferences.touchControlStyle(selectedControl())
			return TouchControlStyle(
				binding.touchControlSizeSeekBar.progress + TouchControlStyle.MIN_SIZE_PERCENT,
				binding.touchControlOpacitySeekBar.progress + TouchControlStyle.MIN_OPACITY_PERCENT,
				existing.offsetXPermille,
				existing.offsetYPermille,
				binding.touchControlAlwaysShowCheckBox.isChecked
			)
		}
		fun applySelectedStyle()
		{
			if(loading) return
			preferences.setTouchControlStyle(selectedControl(), selectedStyle())
			controlsFragment?.applyCustomization()
		}
		fun updateLabels()
		{
			val style = selectedStyle()
			binding.touchControlSizeLabel.text = getString(R.string.touch_controls_size, style.sizePercent)
			binding.touchControlOpacityLabel.text = getString(R.string.touch_controls_opacity, style.opacityPercent)
		}
		fun updateSliderVisibility()
		{
			val hidden = selectedControl().alwaysShowGatesStyle && !binding.touchControlAlwaysShowCheckBox.isChecked
			val visibility = if(hidden) View.GONE else View.VISIBLE
			listOf(
				binding.touchControlSizeLabel,
				binding.touchControlSizeSeekBar,
				binding.touchControlOpacityLabel,
				binding.touchControlOpacitySeekBar,
				binding.touchControlMoveButton
			).forEach { it.visibility = visibility }
		}
		fun loadControl()
		{
			loading = true
			val control = selectedControl()
			val style = preferences.touchControlStyle(control)
			binding.touchControlSizeSeekBar.progress = style.sizePercent - TouchControlStyle.MIN_SIZE_PERCENT
			binding.touchControlOpacitySeekBar.progress = style.opacityPercent - TouchControlStyle.MIN_OPACITY_PERCENT
			binding.touchControlAlwaysShowCheckBox.visibility = if(control.hasAlwaysShowOption) View.VISIBLE else View.GONE
			binding.touchControlAlwaysShowCheckBox.setText(control.alwaysShowLabelRes)
			binding.touchControlAlwaysShowCheckBox.isChecked = style.alwaysShow
			updateSliderVisibility()
			updateLabels()
			loading = false
		}

		binding.touchControlSpinner.onItemSelectedListener = object: AdapterView.OnItemSelectedListener
		{
			override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = loadControl()
			override fun onNothingSelected(parent: AdapterView<*>?) = Unit
		}
		val sliderListener = object: SeekBar.OnSeekBarChangeListener
		{
			override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean)
			{
				updateLabels()
				applySelectedStyle()
			}
			override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
			override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
		}
		binding.touchControlSizeSeekBar.setOnSeekBarChangeListener(sliderListener)
		binding.touchControlOpacitySeekBar.setOnSeekBarChangeListener(sliderListener)
		binding.touchControlAlwaysShowCheckBox.setOnCheckedChangeListener { _, _ ->
			updateSliderVisibility()
			applySelectedStyle()
		}
		binding.touchControlMoveButton.setOnClickListener {
			val control = selectedControl()
			hidePanel()
			controlsFragment?.startMoveMode(control) { showPanel(control) }
		}
		TouchLayoutPresetsUi.bind(this, binding, preferences) {
			controlsFragment?.applyCustomization()
			loadControl()
		}
		binding.touchControlFinishButton.setOnClickListener { finish() }
		binding.touchControlRestoreButton.setOnClickListener {
			preferences.restoreTouchControlStyles()
			controlsFragment?.applyCustomization()
			loadControl()
		}

		val width = (360f * resources.displayMetrics.density).toInt()
			.coerceAtMost(resources.displayMetrics.widthPixels - 32)
		// Scrolls on short landscape screens instead of running off the bottom.
		val scroll = ScrollView(this).apply { addView(binding.root) }
		root.addView(scroll, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
		panel = scroll
		controlsFragment?.setCustomizationPanelVisible(true)
		loadControl()
	}
}
