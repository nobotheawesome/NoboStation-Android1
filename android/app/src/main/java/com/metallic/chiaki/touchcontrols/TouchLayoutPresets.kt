// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.content.Context
import com.metallic.chiaki.common.Preferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Named on-screen button layouts you can switch between.
 *
 * The layout that is actually used (by streams and the editor) always stays in the normal
 * [Preferences] touch-control keys, so nothing else in the app had to change. A preset is a saved
 * snapshot of those values. The active preset is written back from the live layout whenever
 * presets are listed, switched or exported ([syncActive]), so editing a layout edits the preset
 * you are on.
 *
 * Nothing is reset on first use: the very first time presets are touched, "Preset 1" is created
 * from whatever layout is currently in use.
 */
class TouchLayoutPresets(context: Context, private val preferences: Preferences)
{
	class Preset(val name: String, val styles: Map<TouchControl, TouchControlStyle>)

	companion object
	{
		private const val FILE = "touch_layout_presets"
		private const val KEY = "data"
		const val MAX_PRESETS = 12
		const val MAX_NAME_LENGTH = 24
		const val DEFAULT_NAME_PREFIX = "Preset "
	}

	private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
	private var presets: MutableList<Preset> = mutableListOf()
	var activeIndex = 0
		private set

	init { load() }

	private fun snapshotLive(): Map<TouchControl, TouchControlStyle> =
		TouchControl.values().associateWith { preferences.touchControlStyle(it) }

	private fun applyLive(styles: Map<TouchControl, TouchControlStyle>)
	{
		// Controls the preset has no entry for fall back to defaults rather than keeping old values.
		preferences.restoreTouchControlStyles()
		styles.forEach { (control, style) -> preferences.setTouchControlStyle(control, style) }
	}

	private fun load()
	{
		val raw = sp.getString(KEY, null)
		if(raw != null)
		{
			try
			{
				val root = JSONObject(raw)
				val array = root.getJSONArray("presets")
				val loaded = mutableListOf<Preset>()
				for(i in 0 until array.length())
				{
					val item = array.getJSONObject(i)
					val controls = item.optJSONObject("controls") ?: JSONObject()
					val styles = mutableMapOf<TouchControl, TouchControlStyle>()
					for(control in TouchControl.values())
					{
						val values = controls.optJSONArray(control.name) ?: continue
						if(values.length() < 5) continue
						styles[control] = TouchControlStyle(
							values.getInt(0).coerceIn(TouchControlStyle.MIN_SIZE_PERCENT, TouchControlStyle.MAX_SIZE_PERCENT),
							values.getInt(1).coerceIn(TouchControlStyle.MIN_OPACITY_PERCENT, TouchControlStyle.MAX_OPACITY_PERCENT),
							values.getInt(2).coerceIn(-1000, 1000),
							values.getInt(3).coerceIn(-1000, 1000),
							values.getBoolean(4)
						)
					}
					loaded.add(Preset(item.optString("name", "").ifBlank { DEFAULT_NAME_PREFIX + (i + 1) }, styles))
				}
				if(loaded.isNotEmpty())
				{
					presets = loaded
					activeIndex = root.optInt("active", 0).coerceIn(0, loaded.size - 1)
					return
				}
			}
			catch(e: Exception)
			{
				// Unreadable: fall through and start over from the live layout below.
			}
		}
		presets = mutableListOf(Preset(DEFAULT_NAME_PREFIX + "1", snapshotLive()))
		activeIndex = 0
		save()
	}

	private fun save()
	{
		val array = JSONArray()
		presets.forEach { preset ->
			val controls = JSONObject()
			preset.styles.forEach { (control, s) ->
				controls.put(control.name, JSONArray(listOf(s.sizePercent, s.opacityPercent, s.offsetXPermille, s.offsetYPermille, s.alwaysShow)))
			}
			array.put(JSONObject().put("name", preset.name).put("controls", controls))
		}
		sp.edit().putString(KEY, JSONObject().put("active", activeIndex).put("presets", array).toString()).apply()
	}

	/** Writes the layout currently in use into the active preset. */
	fun syncActive()
	{
		presets[activeIndex] = Preset(presets[activeIndex].name, snapshotLive())
		save()
	}

	val names: List<String> get() = presets.map { it.name }

	fun select(index: Int)
	{
		if(index !in presets.indices || index == activeIndex) return
		syncActive()
		activeIndex = index
		applyLive(presets[index].styles)
		save()
	}

	/** Adds a preset that starts as a copy of the current layout, and switches to it. */
	fun create(name: String)
	{
		if(presets.size >= MAX_PRESETS) return
		syncActive()
		presets.add(Preset(cleanName(name), snapshotLive()))
		activeIndex = presets.size - 1
		save()
	}

	fun rename(index: Int, name: String)
	{
		if(index !in presets.indices) return
		presets[index] = Preset(cleanName(name), presets[index].styles)
		save()
	}

	/** Deletes a preset (never the last one). Deleting the active one switches to its neighbour. */
	fun delete(index: Int)
	{
		if(presets.size <= 1 || index !in presets.indices) return
		syncActive()
		presets.removeAt(index)
		if(index == activeIndex)
		{
			activeIndex = index.coerceAtMost(presets.size - 1)
			applyLive(presets[activeIndex].styles)
		}
		else if(index < activeIndex)
			activeIndex -= 1
		save()
	}

	fun defaultNameForNew() = DEFAULT_NAME_PREFIX + (presets.size + 1)

	private fun cleanName(name: String) =
		name.trim().take(MAX_NAME_LENGTH).ifBlank { defaultNameForNew() }

	/** All presets (with the active one up to date) for the settings export. */
	fun exportAll(): Pair<List<Preset>, Int>
	{
		syncActive()
		return presets.toList() to activeIndex
	}

	/** Replaces every preset with imported ones and applies the active one. */
	fun importAll(imported: List<Preset>, active: Int)
	{
		if(imported.isEmpty()) return
		presets = imported.take(MAX_PRESETS).toMutableList()
		activeIndex = active.coerceIn(0, presets.size - 1)
		applyLive(presets[activeIndex].styles)
		save()
	}
}
