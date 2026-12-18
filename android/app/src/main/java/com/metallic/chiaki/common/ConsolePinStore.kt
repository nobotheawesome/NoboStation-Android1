// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Remembers the login PIN a console asks for, per console, so the app can type it in whenever
 * that console asks. PINs are encrypted with a key that lives in the Android Keystore (never
 * leaves the device and isn't in backups or settings exports); only the ciphertext is stored.
 */
class ConsolePinStore(context: Context)
{
	data class Entry(val consoleId: String, val name: String)

	private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

	/** The saved PIN for [consoleId], or null if none (or it can't be read any more). */
	fun getPin(consoleId: String): String?
	{
		val stored = prefs.getString(PIN_PREFIX + consoleId, null) ?: return null
		val pin = decrypt(stored)
		if(pin == null)
			forget(consoleId) // unreadable (e.g. restored on another device): drop it
		return pin
	}

	fun savePin(consoleId: String, name: String, pin: String): Boolean
	{
		val encrypted = encrypt(pin) ?: return false
		prefs.edit()
			.putString(PIN_PREFIX + consoleId, encrypted)
			.putString(NAME_PREFIX + consoleId, name)
			.apply()
		return true
	}

	fun forget(consoleId: String)
	{
		prefs.edit().remove(PIN_PREFIX + consoleId).remove(NAME_PREFIX + consoleId).apply()
	}

	fun forgetAll()
	{
		prefs.edit().clear().apply()
	}

	/** Every console that currently has a saved PIN. */
	fun entries(): List<Entry> =
		prefs.all.keys
			.filter { it.startsWith(PIN_PREFIX) }
			.map { it.removePrefix(PIN_PREFIX) }
			.map { Entry(it, prefs.getString(NAME_PREFIX + it, null) ?: it) }
			.sortedBy { it.name.lowercase() }

	private fun key(): SecretKey
	{
		val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
		(keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
		val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
		generator.init(
			KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
				.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
				.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
				.setKeySize(256)
				.build()
		)
		return generator.generateKey()
	}

	private fun encrypt(plain: String): String?
	{
		return try
		{
			val cipher = Cipher.getInstance(TRANSFORMATION)
			cipher.init(Cipher.ENCRYPT_MODE, key())
			val data = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
			Base64.encodeToString(data, Base64.NO_WRAP)
		}
		catch(e: Exception)
		{
			Log.w(TAG, "Couldn't encrypt PIN", e)
			null
		}
	}

	private fun decrypt(stored: String): String?
	{
		return try
		{
			val data = Base64.decode(stored, Base64.NO_WRAP)
			if(data.size <= IV_SIZE) return null
			val cipher = Cipher.getInstance(TRANSFORMATION)
			cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_SIZE))
			String(cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE), Charsets.UTF_8)
		}
		catch(e: Exception)
		{
			Log.w(TAG, "Couldn't decrypt PIN", e)
			null
		}
	}

	companion object
	{
		private const val TAG = "ConsolePinStore"
		private const val PREFS_NAME = "console_pins"
		private const val PIN_PREFIX = "pin."
		private const val NAME_PREFIX = "name."
		private const val KEYSTORE = "AndroidKeyStore"
		private const val KEY_ALIAS = "nobostation_console_pin_key"
		private const val TRANSFORMATION = "AES/GCM/NoPadding"
		private const val IV_SIZE = 12
	}
}
