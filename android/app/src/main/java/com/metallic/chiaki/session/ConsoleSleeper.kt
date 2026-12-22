// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.Observer
import com.metallic.chiaki.common.ConsolePinStore
import com.metallic.chiaki.common.DisplayHost
import com.metallic.chiaki.common.LogManager
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.lib.Codec
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.ConnectVideoProfile

/**
 * Puts a console into rest mode without showing a stream: opens a normal Remote Play connection at
 * the lowest quality, points the video at a throw-away surface, sends the "go to rest mode"
 * request and disconnects. Sony's protocol has no real power-off, so rest mode is all there is.
 *
 * Must be used from the main thread. Needs the console's login PIN to be saved when it asks for one.
 */
object ConsoleSleeper
{
	enum class Result { DONE, FAILED, NEEDS_PIN }

	private const val TIMEOUT_MS = 30_000L
	private const val SETTLE_MS = 1_500L // let the connection finish starting before asking
	private const val SEND_MS = 2_000L // give the console time to receive the request

	private val busy = mutableSetOf<String>()
	private val handler = Handler(Looper.getMainLooper())

	fun isBusy(consoleId: String) = consoleId in busy

	fun sleep(context: Context, consoleId: String, host: DisplayHost, onResult: (Result) -> Unit)
	{
		val registered = host.registeredHost
		if(registered == null || consoleId in busy)
		{
			onResult(Result.FAILED)
			return
		}
		busy.add(consoleId)
		val app = context.applicationContext
		val prefs = Preferences(app)
		val info = ConnectInfo(
			ps5 = host.isPS5,
			host = host.host,
			registKey = registered.rpRegistKey,
			morning = registered.rpKey,
			videoProfile = ConnectVideoProfile.preset(Preferences.Resolution.RES_360P.preset, Preferences.FPS.FPS_30.preset, Codec.CODEC_H264),
			adaptiveFramePacingEnabled = false
		)
		val session = StreamSession(info, LogManager(app), prefs.logVerbose, StreamInput(app, prefs, isRemotePlay = true))
		session.headless = true
		var finished = false
		var sleepSent = false
		lateinit var observer: Observer<StreamState>
		val token = Any()

		fun finish(result: Result)
		{
			if(finished) return
			finished = true
			handler.removeCallbacksAndMessages(token)
			session.state.removeObserver(observer)
			busy.remove(consoleId)
			session.shutdown { handler.post { session.close() } }
			onResult(result)
		}

		observer = Observer { state ->
			when(state)
			{
				is StreamStateConnected ->
				{
					session.enterBackground() // decode into a throw-away surface, nothing is shown
					handler.postAtTime({
						session.requestConsoleSleep()
						sleepSent = true
						handler.postAtTime({ finish(Result.DONE) }, token, android.os.SystemClock.uptimeMillis() + SEND_MS)
					}, token, android.os.SystemClock.uptimeMillis() + SETTLE_MS)
				}
				is StreamStateLoginPinRequest ->
				{
					val pin = if(state.pinIncorrect) null else ConsolePinStore(app).getPin(consoleId)
					if(pin != null) session.setLoginPin(pin) else finish(Result.NEEDS_PIN)
				}
				// The console closes the stream itself once it goes to rest mode.
				is StreamStateQuit -> finish(if(sleepSent) Result.DONE else Result.FAILED)
				is StreamStateCreateError -> finish(Result.FAILED)
				else -> {}
			}
		}
		session.state.observeForever(observer)
		handler.postAtTime({ finish(Result.FAILED) }, token, android.os.SystemClock.uptimeMillis() + TIMEOUT_MS)
		session.resume()
	}
}
