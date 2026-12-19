// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import androidx.room.*
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.pylux.stream.R
import com.metallic.chiaki.lib.Target
import com.metallic.chiaki.touchcontrols.TouchControl
import com.metallic.chiaki.touchcontrols.TouchControlStyle
import com.metallic.chiaki.touchcontrols.TouchLayoutPresets
import com.squareup.moshi.*
import io.reactivex.Completable
import io.reactivex.Flowable
import io.reactivex.Single
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.disposables.Disposable
import io.reactivex.rxkotlin.Singles
import io.reactivex.rxkotlin.addTo
import io.reactivex.schedulers.Schedulers
import okio.Buffer
import okio.Okio
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException

@JsonClass(generateAdapter = true)
class SerializedRegisteredHost(
	@Json(name = "target") val target: Target,
	@Json(name = "ap_ssid") val apSsid: String?,
	@Json(name = "ap_bssid") val apBssid: String?,
	@Json(name = "ap_key") val apKey: String?,
	@Json(name = "ap_name") val apName: String?,
	@Json(name = "server_mac") val serverMac: MacAddress,
	@Json(name = "server_nickname") val serverNickname: String?,
	@Json(name = "rp_regist_key") val rpRegistKey: ByteArray,
	@Json(name = "rp_key_type") val rpKeyType: Int,
	@Json(name = "rp_key") val rpKey: ByteArray
){
	constructor(registeredHost: RegisteredHost) : this(
		registeredHost.target,
		registeredHost.apSsid,
		registeredHost.apBssid,
		registeredHost.apKey,
		registeredHost.apName,
		registeredHost.serverMac,
		registeredHost.serverNickname,
		registeredHost.rpRegistKey,
		registeredHost.rpKeyType,
		registeredHost.rpKey
	)
}

@JsonClass(generateAdapter = true)
class SerializedManualHost(
	@Json(name = "host") val host: String,
	@Json(name = "server_mac") val serverMac: MacAddress?
)

/** One on-screen button's saved layout (size, transparency, position, "always visible"). */
@JsonClass(generateAdapter = true)
class SerializedTouchControl(
	@Json(name = "name") val name: String,
	@Json(name = "size_percent") val sizePercent: Int,
	@Json(name = "opacity_percent") val opacityPercent: Int,
	@Json(name = "offset_x_permille") val offsetXPermille: Int,
	@Json(name = "offset_y_permille") val offsetYPermille: Int,
	@Json(name = "always_show") val alwaysShow: Boolean
)

/** One named on-screen layout preset. */
@JsonClass(generateAdapter = true)
class SerializedTouchPreset(
	@Json(name = "name") val name: String,
	@Json(name = "controls") val controls: List<SerializedTouchControl>
)

/** Every layout preset plus which one was active. */
@JsonClass(generateAdapter = true)
class SerializedTouchPresets(
	@Json(name = "active") val active: Int,
	@Json(name = "presets") val presets: List<SerializedTouchPreset>
)

@JsonClass(generateAdapter = true)
data class SerializedSettings(
	@Json(name = "registered_hosts") val registeredHosts: List<SerializedRegisteredHost>,
	@Json(name = "manual_hosts") val manualHosts: List<SerializedManualHost>,
	// Absent in exports made before layouts were included; null then means "leave the layout alone".
	@Json(name = "touch_controls") val touchControls: List<SerializedTouchControl>? = null,
	// Absent in exports made before layout presets existed.
	@Json(name = "touch_presets") val touchPresets: SerializedTouchPresets? = null
)
{
	companion object
	{
		fun fromDatabase(db: AppDatabase, touchControls: List<SerializedTouchControl>? = null, touchPresets: SerializedTouchPresets? = null) = Singles.zip(
			db.registeredHostDao().getAll().firstOrError(),
			db.manualHostDao().getAll().firstOrError()
		) { registeredHosts, manualHosts ->
			SerializedSettings(
				registeredHosts.map { SerializedRegisteredHost(it) },
				manualHosts.map {  manualHost ->
					SerializedManualHost(
						manualHost.host,
						manualHost.registeredHost?.let { registeredHostId ->
							registeredHosts.firstOrNull { it.id == registeredHostId }
						}?.serverMac
					)
				},
				touchControls,
				touchPresets)
		}
	}
}

private class ByteArrayJsonAdapter
{
	@ToJson fun toJson(byteArray: ByteArray) = Base64.encodeToString(byteArray, Base64.NO_WRAP)
	@FromJson fun fromJson(string: String) = Base64.decode(string, Base64.DEFAULT)
}

private fun moshi() =
	Moshi.Builder()
	.add(MacAddressJsonAdapter())
	.add(ByteArrayJsonAdapter())
	.build()

private fun Moshi.serializedSettingsAdapter() =
	adapter(SerializedSettings::class.java)
	.serializeNulls()

private const val KEY_FORMAT = "format"
private const val FORMAT = "chiaki-settings"
private const val KEY_VERSION = "version"
private const val VERSION = 2
private const val KEY_SETTINGS = "settings"

fun exportAllSettings(db: AppDatabase, touchControls: List<SerializedTouchControl>? = null, touchPresets: SerializedTouchPresets? = null) = SerializedSettings.fromDatabase(db, touchControls, touchPresets)
	.subscribeOn(Schedulers.io())
	.map {
		val buffer = Buffer()
		val writer = JsonWriter.of(buffer)
		val adapter = moshi().serializedSettingsAdapter()
		writer.indent = "  "
		writer.
			beginObject()
			.name(KEY_FORMAT).value(FORMAT)
			.name(KEY_VERSION).value(VERSION)
		writer.name(KEY_SETTINGS)
		adapter.toJson(writer, it)
		writer.endObject()
		buffer.readUtf8()
	}

fun exportAndShareAllSettings(activity: Activity): Disposable
{
	val db = getDatabase(activity)
	val dir = File(activity.cacheDir, "export_settings")
	dir.mkdirs()
	val file = File(dir, "chiaki-settings.json")
	return exportAllSettings(db, currentTouchControls(activity), currentTouchPresets(activity))
		.map {
			file.writeText(it, Charsets.UTF_8)
			file
		}
		.observeOn(AndroidSchedulers.mainThread())
		.subscribe { _ ->
			val uri = FileProvider.getUriForFile(activity, fileProviderAuthority, file)
			Intent(Intent.ACTION_SEND).also {
				it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
				it.type = "application/json"
				it.putExtra(Intent.EXTRA_STREAM, uri)
				it.clipData = ClipData.newRawUri("", uri)
				activity.startActivity(Intent.createChooser(it, activity.getString(R.string.action_share_log)))
			}
		}
}

/** The saved size/transparency/position of every on-screen button, for the settings export. */
private fun currentTouchControls(activity: Activity): List<SerializedTouchControl>
{
	val preferences = Preferences(activity)
	return TouchControl.values().map { control ->
		val style = preferences.touchControlStyle(control)
		SerializedTouchControl(
			control.name,
			style.sizePercent,
			style.opacityPercent,
			style.offsetXPermille,
			style.offsetYPermille,
			style.alwaysShow
		)
	}
}

private fun List<SerializedTouchControl>.toStyles(): Map<TouchControl, TouchControlStyle>
{
	val result = mutableMapOf<TouchControl, TouchControlStyle>()
	for (item in this)
	{
		val control = TouchControl.values().firstOrNull { it.name == item.name } ?: continue
		result[control] = TouchControlStyle(
			item.sizePercent.coerceIn(TouchControlStyle.MIN_SIZE_PERCENT, TouchControlStyle.MAX_SIZE_PERCENT),
			item.opacityPercent.coerceIn(TouchControlStyle.MIN_OPACITY_PERCENT, TouchControlStyle.MAX_OPACITY_PERCENT),
			item.offsetXPermille.coerceIn(-1000, 1000),
			item.offsetYPermille.coerceIn(-1000, 1000),
			item.alwaysShow
		)
	}
	return result
}

/** All on-screen layout presets (names and layouts) for the settings export. */
private fun currentTouchPresets(activity: Activity): SerializedTouchPresets
{
	val (presets, active) = TouchLayoutPresets(activity, Preferences(activity)).exportAll()
	return SerializedTouchPresets(active, presets.map { preset ->
		SerializedTouchPreset(preset.name, preset.styles.map { (control, style) ->
			SerializedTouchControl(control.name, style.sizePercent, style.opacityPercent, style.offsetXPermille, style.offsetYPermille, style.alwaysShow)
		})
	})
}

private fun applyTouchPresets(activity: Activity, saved: SerializedTouchPresets)
{
	val imported = saved.presets.map { TouchLayoutPresets.Preset(it.name.trim().take(TouchLayoutPresets.MAX_NAME_LENGTH).ifBlank { "Preset" }, it.controls.toStyles()) }
	TouchLayoutPresets(activity, Preferences(activity)).importAll(imported, saved.active)
}

/** Restores an exported on-screen button layout; buttons this version doesn't know are skipped. */
private fun applyTouchControls(activity: Activity, saved: List<SerializedTouchControl>)
{
	val preferences = Preferences(activity)
	for (item in saved)
	{
		val control = TouchControl.values().firstOrNull { it.name == item.name } ?: continue
		preferences.setTouchControlStyle(
			control,
			TouchControlStyle(item.sizePercent, item.opacityPercent, item.offsetXPermille.coerceIn(-1000, 1000), item.offsetYPermille.coerceIn(-1000, 1000), item.alwaysShow)
		)
	}
}

fun importSettingsFromUri(activity: Activity, uri: Uri, disposable: CompositeDisposable)
{
	fun loadFail(msg: String)
	{
		activity.alertDialogBuilder()
			.setMessage(activity.getString(R.string.alert_message_import_failed, msg))
			.setPositiveButton(R.string.action_import_failed_ack) { _, _ -> }
			.create()
			.show()
	}

	try
	{
		val inputStream = activity.contentResolver.openInputStream(uri) ?: throw IOException()
		val source = inputStream.source()
		val buffer = source.buffer()
		val reader = JsonReader.of(buffer)
		val adapter = moshi().serializedSettingsAdapter()

		var format: String? = null
		var version: Int? = null
		var settingsValue: Any? = null

		reader.beginObject()
		while(reader.hasNext())
		{
			when(reader.nextName())
			{
				KEY_FORMAT -> format = reader.nextString()
				KEY_VERSION -> version = reader.nextInt()
				KEY_SETTINGS -> settingsValue = reader.readJsonValue()
			}
		}
		reader.endObject()

		if(format == null || version == null || settingsValue == null)
			throw IOException("Missing format, version or settings from JSON")
		if(format != FORMAT)
			throw IOException("Value of format is invalid")
		if(version != VERSION) // Add migrations here when necessary
			throw IOException("Value of version is invalid")

		val settings = adapter.fromJsonValue(settingsValue) ?: throw JsonDataException("Failed to parse Settings JSON")
		Log.i("SerializedSettings", "would import: $settings")

		activity.alertDialogBuilder()
			.setMessage(activity.getString(R.string.alert_message_import,
				settings.registeredHosts.let {
					if(it.isEmpty())
						"-"
					else
						it.joinToString(separator = "") { host -> "\n - ${host.serverNickname ?: "?"} / ${host.serverMac}" }
				},
				settings.manualHosts.let {
					if(it.isEmpty())
						"-"
					else
						it.joinToString(separator = "") { host -> "\n - ${host.host} / ${host.serverMac ?: "unregistered"}" }
				}
			))
			.setTitle(R.string.alert_title_import)
			.setNegativeButton(R.string.action_import_cancel) { _, _ ->  }
			.setPositiveButton(R.string.action_import_import) { _, _ ->
				settings.touchControls?.let { applyTouchControls(activity, it) }
				settings.touchPresets?.let { applyTouchPresets(activity, it) }
				getDatabase(activity).importDao()
					.importCompletable(settings)
					.subscribeOn(Schedulers.io())
					.observeOn(AndroidSchedulers.mainThread())
					.subscribe()
					.addTo(disposable)
			}
			.create()
			.show()
	}
	catch(e: IOException)
	{
		e.printStackTrace()
		loadFail(e.message ?: "")
	}
	catch(e: JsonDataException)
	{
		e.printStackTrace()
		loadFail(e.message ?: "")
	}
}

@Dao
abstract class ImportDao
{
	@Insert
	abstract fun insertRegisteredHosts(hosts: List<RegisteredHost>)

	@Insert
	abstract fun insertManualHosts(hosts: List<ManualHost>)

	class IdWithMac(val id: Long, val mac: MacAddress)

	@Query("SELECT id, server_mac AS mac FROM registered_host WHERE server_mac IN (:macs)")
	abstract fun registeredHostsByMac(macs: List<MacAddress>): List<IdWithMac>

	@Transaction
	fun import(settings: SerializedSettings)
	{
		insertRegisteredHosts(
			settings.registeredHosts.map {
				RegisteredHost(
					target = it.target,
					apSsid = it.apSsid,
					apBssid = it.apBssid,
					apKey = it.apKey,
					apName = it.apName,
					serverMac = it.serverMac,
					serverNickname = it.serverNickname,
					rpRegistKey = it.rpRegistKey,
					rpKeyType = it.rpKeyType,
					rpKey = it.rpKey
				)
		})

		val macs = settings.manualHosts.mapNotNull { it.serverMac }
		val idMacs =
			if(macs.isNotEmpty())
				registeredHostsByMac(macs)
			else
				listOf()

		insertManualHosts(
			settings.manualHosts.map {
				ManualHost(
					host = it.host,
					registeredHost = idMacs.firstOrNull { regHost -> regHost.mac == it.serverMac }?.id
				)
		})
	}
}

private fun ImportDao.importCompletable(settings: SerializedSettings) = Completable.fromCallable { import(settings) }
