// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.main

import android.content.Context
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.metallic.chiaki.common.ConsoleMetaStore
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.pylux.stream.R

/**
 * Per-console stream settings. Off by default: until the switch is turned on for a console it
 * streams with the general settings, and each value left on "Same as general" keeps following them.
 */
object ConsoleStreamSettingsDialog
{
	fun show(context: Context, consoleId: String, consoleName: String, onChanged: () -> Unit = {})
	{
		val store = ConsoleMetaStore(context)
		val dp = context.resources.displayMetrics.density
		fun px(v: Int) = (v * dp).toInt()

		val column = LinearLayout(context).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(px(24), px(8), px(24), 0)
		}

		val switch = SwitchCompat(context).apply {
			text = context.getString(R.string.console_settings_use_custom)
			isChecked = store.isCustomEnabled(consoleId)
		}
		column.addView(switch)
		column.addView(TextView(context).apply {
			text = context.getString(R.string.console_settings_hint)
			textSize = 12f
			alpha = 0.7f
			setPadding(0, px(4), 0, px(8))
		})

		val same = context.getString(R.string.console_settings_same_as_general)
		fun <T> spinner(label: Int, items: List<T>, title: (T) -> String, current: T?): Spinner
		{
			column.addView(TextView(context).apply {
				text = context.getString(label)
				setPadding(0, px(8), 0, 0)
			})
			val s = Spinner(context)
			s.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
				listOf(same) + items.map(title))
			s.setSelection(if(current == null) 0 else items.indexOf(current) + 1)
			column.addView(s, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
			return s
		}

		val resolutions = Preferences.Resolution.values().toList()
		val fpsList = Preferences.FPS.values().toList()
		val codecs = Preferences.Codec.values().toList()
		val resSpinner = spinner(R.string.console_settings_resolution, resolutions, { context.getString(it.title) }, store.resolutionOverride(consoleId))
		val fpsSpinner = spinner(R.string.console_settings_fps, fpsList, { context.getString(it.title) }, store.fpsOverride(consoleId))
		val codecSpinner = spinner(R.string.console_settings_codec, codecs, { context.getString(it.title) }, store.codecOverride(consoleId))

		column.addView(TextView(context).apply {
			text = context.getString(R.string.console_settings_bitrate)
			setPadding(0, px(8), 0, 0)
		})
		val bitrateEdit = EditText(context).apply {
			inputType = InputType.TYPE_CLASS_NUMBER
			hint = same
			store.bitrateOverride(consoleId)?.let { setText(it.toString()) }
		}
		column.addView(bitrateEdit)

		fun updateEnabled()
		{
			val on = switch.isChecked
			listOf<android.view.View>(resSpinner, fpsSpinner, codecSpinner, bitrateEdit).forEach {
				it.isEnabled = on
				it.alpha = if(on) 1f else 0.4f
			}
		}
		switch.setOnCheckedChangeListener { _, _ -> updateEnabled() }
		updateEnabled()

		val scroll = ScrollView(context).apply { addView(column) }
		context.alertDialogBuilder()
			.setTitle(context.getString(R.string.console_settings_title, consoleName))
			.setView(scroll)
			.setPositiveButton(R.string.action_save) { _, _ ->
				store.setOverrides(
					consoleId,
					resolutions.getOrNull(resSpinner.selectedItemPosition - 1),
					fpsList.getOrNull(fpsSpinner.selectedItemPosition - 1),
					codecs.getOrNull(codecSpinner.selectedItemPosition - 1),
					bitrateEdit.text.toString().trim().toIntOrNull()?.takeIf { it > 0 }
				)
				store.setCustomEnabled(consoleId, switch.isChecked)
				onChanged()
			}
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}
}
