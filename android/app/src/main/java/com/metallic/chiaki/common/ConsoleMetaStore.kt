// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import com.metallic.chiaki.lib.ConnectVideoProfile

/** Key under which per-console data is stored: the registered console's MAC address. */
val DisplayHost.metaId: String? get() = registeredHost?.serverMac?.toString()

/**
 * Small per-console notebook kept in its own SharedPreferences file (so no database migration):
 * favorite flag, when the console was last connected to, the last status the background checker
 * saw, and optional per-console stream settings.
 *
 * Per-console stream settings are strictly opt-in: [isCustomEnabled] is false until the user turns
 * it on for that console, and even then every value that was never changed follows the general
 * stream settings.
 */
class ConsoleMetaStore(context: Context)
{
	companion object
	{
		private const val FILE = "console_meta"
		const val STATE_ON = "on"
		const val STATE_REST = "rest"
		const val STATE_OFF = "off"
	}

	private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

	// ---- favorite / last used ----

	fun isFavorite(id: String) = sp.getBoolean("fav_$id", false)

	fun setFavorite(id: String, favorite: Boolean)
	{
		sp.edit().putBoolean("fav_$id", favorite).apply()
	}

	fun favoriteIds(): List<String> =
		sp.all.entries
			.filter { it.key.startsWith("fav_") && it.value == true }
			.map { it.key.removePrefix("fav_") }

	/** Epoch millis of the last connection started from this app, or 0 if never. */
	fun lastUsed(id: String) = sp.getLong("last_$id", 0L)

	fun markUsed(id: String)
	{
		sp.edit().putLong("last_$id", System.currentTimeMillis()).apply()
	}

	/** The favorite connected to most recently (or any favorite if none was ever used). */
	fun preferredFavoriteId(): String? = favoriteIds().maxByOrNull { lastUsed(it) }

	// ---- last status seen (for change-only notifications) ----

	/** [STATE_ON], [STATE_OFF], or null if never observed. */
	fun lastState(id: String): String? = sp.getString("state_$id", null)

	fun setLastState(id: String, state: String)
	{
		sp.edit().putString("state_$id", state).apply()
	}

	/** Console name remembered for notifications (the background checker has no tile to read it from). */
	fun name(id: String): String? = sp.getString("name_$id", null)

	fun setName(id: String, name: String)
	{
		sp.edit().putString("name_$id", name).apply()
	}

	/** The home network (e.g. "192.168.1.0/24") on which a favorite was last seen, so being on some
	 *  other Wi-Fi is never mistaken for the console being off. */
	var homeSubnet: String?
		get() = sp.getString("home_subnet", null)
		set(value) { sp.edit().putString("home_subnet", value).apply() }

	/** Consecutive background checks (on the home network) that did not see this console at all. */
	fun absentCount(id: String) = sp.getInt("absent_$id", 0)

	fun setAbsentCount(id: String, count: Int)
	{
		sp.edit().putInt("absent_$id", count).apply()
	}

	// ---- several PSN accounts paired with the same console ----

	/** Row id of the pairing used for the console with this MAC, or null to use the oldest one. */
	fun activeAccount(mac: String): Long? =
		sp.getLong("acct_active_$mac", -1L).let { if(it < 0) null else it }

	fun setActiveAccount(mac: String, registeredHostId: Long)
	{
		sp.edit().putLong("acct_active_$mac", registeredHostId).apply()
	}

	/** The name given to a pairing (e.g. whose account it is), or null if never named. */
	fun accountLabel(registeredHostId: Long): String? = sp.getString("acct_label_$registeredHostId", null)

	fun setAccountLabel(registeredHostId: Long, label: String)
	{
		sp.edit().putString("acct_label_$registeredHostId", label).apply()
	}

	// ---- per-console stream settings ----

	fun isCustomEnabled(id: String) = sp.getBoolean("custom_$id", false)

	fun setCustomEnabled(id: String, enabled: Boolean)
	{
		sp.edit().putBoolean("custom_$id", enabled).apply()
	}

	fun resolutionOverride(id: String): Preferences.Resolution? =
		sp.getString("res_$id", null)?.let { v -> Preferences.Resolution.values().firstOrNull { it.value == v } }

	fun fpsOverride(id: String): Preferences.FPS? =
		sp.getString("fps_$id", null)?.let { v -> Preferences.FPS.values().firstOrNull { it.value == v } }

	fun codecOverride(id: String): Preferences.Codec? =
		sp.getString("codec_$id", null)?.let { v -> Preferences.Codec.values().firstOrNull { it.value == v } }

	/** Bitrate in kbps, or null to follow the general setting. */
	fun bitrateOverride(id: String): Int? =
		sp.getInt("bitrate_$id", 0).let { if(it == 0) null else it }

	fun setOverrides(id: String, res: Preferences.Resolution?, fps: Preferences.FPS?, codec: Preferences.Codec?, bitrate: Int?)
	{
		sp.edit()
			.also { e ->
				if(res != null) e.putString("res_$id", res.value) else e.remove("res_$id")
				if(fps != null) e.putString("fps_$id", fps.value) else e.remove("fps_$id")
				if(codec != null) e.putString("codec_$id", codec.value) else e.remove("codec_$id")
				if(bitrate != null) e.putInt("bitrate_$id", bitrate.coerceIn(2000, 50000)) else e.remove("bitrate_$id")
			}
			.apply()
	}

	/** The video profile to connect [id] with: its own settings if the user enabled them for this
	 *  console, otherwise exactly the general stream settings. */
	fun videoProfile(id: String?, prefs: Preferences): ConnectVideoProfile
	{
		if(id == null || !isCustomEnabled(id))
			return prefs.videoProfile
		val res = resolutionOverride(id) ?: prefs.resolution
		val fps = fpsOverride(id) ?: prefs.fps
		val codec = codecOverride(id) ?: prefs.codec
		val base = ConnectVideoProfile.preset(res.preset, fps.preset, codec.codec)
		val bitrate = bitrateOverride(id)?.let { prefs.validateBitrate(it) } ?: prefs.bitrate
		return if(bitrate == null) base else base.copy(bitrate = bitrate)
	}
}
