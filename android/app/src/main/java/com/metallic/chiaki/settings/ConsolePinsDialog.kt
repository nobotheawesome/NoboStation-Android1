// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.settings

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.metallic.chiaki.common.ConsolePinStore
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.pylux.stream.R

/** Settings > Saved console PINs: see which consoles have a remembered PIN, change or forget it. */
object ConsolePinsDialog
{
	fun show(activity: Activity)
	{
		val store = ConsolePinStore(activity)
		val entries = store.entries()
		if(entries.isEmpty())
		{
			activity.alertDialogBuilder()
				.setTitle(R.string.console_pins_title)
				.setMessage(R.string.console_pins_empty)
				.setPositiveButton(android.R.string.ok, null)
				.show()
			return
		}
		activity.alertDialogBuilder()
			.setTitle(R.string.console_pins_title)
			.setItems(entries.map { it.name }.toTypedArray()) { _, which -> showOne(activity, store, entries[which]) }
			.setNeutralButton(R.string.console_pins_forget_all) { _, _ ->
				store.forgetAll()
				Toast.makeText(activity, R.string.console_pins_forgotten, Toast.LENGTH_SHORT).show()
			}
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}

	private fun showOne(activity: Activity, store: ConsolePinStore, entry: ConsolePinStore.Entry)
	{
		val input = EditText(activity).apply {
			inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
			setHint(R.string.console_pins_new_pin_hint)
		}
		val padding = (20 * activity.resources.displayMetrics.density).toInt()
		val container = FrameLayout(activity).apply {
			setPadding(padding, padding / 2, padding, 0)
			addView(input)
		}
		activity.alertDialogBuilder()
			.setTitle(entry.name)
			.setMessage(R.string.console_pins_change_message)
			.setView(container)
			.setPositiveButton(R.string.console_pins_save) { _, _ ->
				val pin = input.text.toString().trim()
				if(pin.isNotEmpty() && store.savePin(entry.consoleId, entry.name, pin))
					Toast.makeText(activity, R.string.console_pins_saved, Toast.LENGTH_SHORT).show()
			}
			.setNeutralButton(R.string.console_pins_forget) { _, _ ->
				store.forget(entry.consoleId)
				Toast.makeText(activity, R.string.console_pins_forgotten, Toast.LENGTH_SHORT).show()
			}
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}
}
