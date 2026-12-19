// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.content.Context
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.pylux.stream.R
import com.pylux.stream.databinding.DialogTouchControlsCustomiseBinding

/** The preset picker (spinner + New / Rename / Delete) at the top of the customise panel, shared by
 *  the offline editor and the in-stream panel. [onLayoutChanged] runs after the layout in use was
 *  switched, so the caller can redraw the controls and reload its sliders. */
object TouchLayoutPresetsUi
{
	fun bind(context: Context, binding: DialogTouchControlsCustomiseBinding, preferences: Preferences, onLayoutChanged: () -> Unit)
	{
		val presets = TouchLayoutPresets(context, preferences)
		var refreshing = false

		fun refresh()
		{
			refreshing = true
			binding.touchPresetSpinner.adapter = ArrayAdapter(context, R.layout.item_touch_control_spinner, presets.names)
				.apply { setDropDownViewResource(R.layout.item_touch_control_spinner) }
			binding.touchPresetSpinner.setSelection(presets.activeIndex, false)
			binding.touchPresetDeleteButton.isEnabled = presets.names.size > 1
			binding.touchPresetDeleteButton.alpha = if(presets.names.size > 1) 1f else 0.4f
			binding.touchPresetNewButton.isEnabled = presets.names.size < TouchLayoutPresets.MAX_PRESETS
			refreshing = false
		}

		fun askName(title: Int, initial: String, onOk: (String) -> Unit)
		{
			val edit = EditText(context).apply {
				setText(initial)
				setSelection(text.length)
				setSingleLine()
			}
			val pad = (24 * context.resources.displayMetrics.density).toInt()
			context.alertDialogBuilder()
				.setTitle(title)
				.setView(edit)
				.setPositiveButton(R.string.action_save) { _, _ -> onOk(edit.text.toString()) }
				.setNegativeButton(R.string.action_cancel, null)
				.show()
			(edit.parent as? View)?.setPadding(pad, pad / 2, pad, 0)
		}

		binding.touchPresetSpinner.onItemSelectedListener = object: AdapterView.OnItemSelectedListener
		{
			override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long)
			{
				if(refreshing || position == presets.activeIndex) return
				presets.select(position)
				onLayoutChanged()
			}
			override fun onNothingSelected(parent: AdapterView<*>?) = Unit
		}
		binding.touchPresetNewButton.setOnClickListener {
			askName(R.string.touch_preset_new_title, presets.defaultNameForNew()) { name ->
				presets.create(name)
				refresh()
				onLayoutChanged()
			}
		}
		binding.touchPresetRenameButton.setOnClickListener {
			askName(R.string.touch_preset_rename_title, presets.names[presets.activeIndex]) { name ->
				presets.rename(presets.activeIndex, name)
				refresh()
			}
		}
		binding.touchPresetDeleteButton.setOnClickListener {
			if(presets.names.size <= 1)
			{
				Toast.makeText(context, R.string.touch_preset_cannot_delete_last, Toast.LENGTH_SHORT).show()
				return@setOnClickListener
			}
			context.alertDialogBuilder()
				.setMessage(context.getString(R.string.touch_preset_delete_confirm, presets.names[presets.activeIndex]))
				.setPositiveButton(R.string.action_delete) { _, _ ->
					presets.delete(presets.activeIndex)
					refresh()
					onLayoutChanged()
				}
				.setNegativeButton(R.string.action_cancel, null)
				.show()
		}
		refresh()
	}
}
