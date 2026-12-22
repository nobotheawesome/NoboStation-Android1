// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.metallic.chiaki.discovery.DiscoveryManager
import com.metallic.chiaki.discovery.serverMac
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.main.MainActivity
import com.pylux.stream.R
import kotlinx.coroutines.delay
import java.net.Inet4Address
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Tells you when a favorite console turns on or off while the app is closed.
 *
 * Built to cost next to nothing: WorkManager runs it about every 5 minutes (a repeating 15-minute job is kept as a safety net), only on Wi-Fi, and only when a favorite exists; each run is one ~4 second broadcast
 * probe on the local network with no wake lock, service or open connection afterwards.
 *
 * It only ever reports changes. The first time a console is seen its state is just remembered, and
 * the app itself records states it sees while open, so nothing is announced about how things
 * already were. "Off" from simply not being seen needs two checks in a row on the home network, so
 * a missed UDP reply or being away from home never produces a false "turned off".
 */
class FavoriteStatusWorker(context: Context, params: WorkerParameters): CoroutineWorker(context, params)
{
	override suspend fun doWork(): Result
	{
		try
		{
			return check()
		}
		finally
		{
			scheduleNext(applicationContext)
		}
	}

	private suspend fun check(): Result
	{
		val context = applicationContext
		if(!Preferences(context).notifyFavoriteStatus)
			return Result.success()
		val store = ConsoleMetaStore(context)
		val favorites = store.favoriteIds()
		if(favorites.isEmpty())
			return Result.success()
		val subnet = currentSubnet(context) ?: return Result.success() // not on a local network

		val seen = AtomicReference<List<DiscoveryHost>>(emptyList())
		val manager = DiscoveryManager()
		val subscription = manager.discoveredHosts.subscribe { seen.set(it) }
		try
		{
			manager.active = true
			delay(PROBE_MS)
		}
		finally
		{
			subscription.dispose()
			manager.dispose()
		}

		val byMac = seen.get().mapNotNull { host -> host.serverMac?.toString()?.let { it to host } }.toMap()
		if(favorites.any { it in byMac })
			store.homeSubnet = subnet // a favorite is here: this is the home network
		val atHome = store.homeSubnet == subnet

		for(id in favorites)
		{
			val host = byMac[id]
			host?.hostName?.let { store.setName(id, it) }
			when(host?.state)
			{
				DiscoveryHost.State.READY -> { store.setAbsentCount(id, 0); change(context, store, id, ConsoleMetaStore.STATE_ON) }
				DiscoveryHost.State.STANDBY -> { store.setAbsentCount(id, 0); change(context, store, id, ConsoleMetaStore.STATE_REST) }
				else ->
				{
					if(host == null && atHome)
					{
						val count = store.absentCount(id) + 1
						store.setAbsentCount(id, count)
						if(count >= 2)
							change(context, store, id, ConsoleMetaStore.STATE_OFF)
					}
				}
			}
		}
		return Result.success()
	}

	/** Stores [newState] and notifies only if it differs from a previously known state. */
	private fun change(context: Context, store: ConsoleMetaStore, id: String, newState: String)
	{
		val previous = store.lastState(id)
		store.setLastState(id, newState)
		if(previous != null && previous != newState)
			notify(context, id, store.name(id) ?: context.getString(R.string.favorite_status_default_name), newState)
	}

	@SuppressLint("MissingPermission")
	private fun notify(context: Context, id: String, name: String, newState: String)
	{
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
			ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
			return
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
			context.getSystemService(NotificationManager::class.java).createNotificationChannel(
				NotificationChannel(CHANNEL_ID, context.getString(R.string.favorite_status_channel_name), NotificationManager.IMPORTANCE_DEFAULT))
		val open = PendingIntent.getActivity(
			context, 0,
			Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		val notification = NotificationCompat.Builder(context, CHANNEL_ID)
			.setSmallIcon(R.drawable.ic_stat_update)
			.setColor(0xFF0051D4.toInt())
			.setContentTitle(context.getString(when(newState)
			{
				ConsoleMetaStore.STATE_ON -> R.string.favorite_status_on_title
				ConsoleMetaStore.STATE_REST -> R.string.favorite_status_rest_title
				else -> R.string.favorite_status_off_title
			}, name))
			.setContentText(context.getString(when(newState)
			{
				ConsoleMetaStore.STATE_ON -> R.string.favorite_status_on_text
				ConsoleMetaStore.STATE_REST -> R.string.favorite_status_rest_text
				else -> R.string.favorite_status_off_text
			}))
			.setContentIntent(open)
			.setAutoCancel(true)
			.build()
		try { NotificationManagerCompat.from(context).notify(NOTIFICATION_BASE + (id.hashCode() and 0xFFF), notification) }
		catch(e: SecurityException) { /* notifications turned off meanwhile */ }
	}

	companion object
	{
		private const val WORK_NAME = "favorite_status"
		private const val CHANNEL_ID = "favorite_status"
		private const val NOTIFICATION_BASE = 4200
		private const val PROBE_MS = 4000L
		private const val CHAIN_NAME = "favorite_status_next"
		/** Gap between checks. WorkManager's repeating jobs can't go below 15 minutes, so each run
		 *  schedules the next one itself; Android may still stretch this while the phone idles. */
		private const val CHECK_EVERY_MINUTES = 5L

		/** Queues the next check (replacing any queued one) while the setting is on. */
		fun scheduleNext(context: Context)
		{
			val manager = WorkManager.getInstance(context)
			if(!Preferences(context).notifyFavoriteStatus)
			{
				manager.cancelUniqueWork(CHAIN_NAME)
				return
			}
			val request = androidx.work.OneTimeWorkRequestBuilder<FavoriteStatusWorker>()
				.setInitialDelay(CHECK_EVERY_MINUTES, TimeUnit.MINUTES)
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
				.build()
			manager.enqueueUniqueWork(CHAIN_NAME, androidx.work.ExistingWorkPolicy.REPLACE, request)
		}

		/** Starts or stops the periodic check to match the setting. */
		fun apply(context: Context, enabled: Boolean = Preferences(context).notifyFavoriteStatus)
		{
			val manager = WorkManager.getInstance(context)
			if(!enabled)
			{
				manager.cancelUniqueWork(WORK_NAME)
				manager.cancelUniqueWork(CHAIN_NAME)
				return
			}
			scheduleNext(context)
			val request = PeriodicWorkRequestBuilder<FavoriteStatusWorker>(15, TimeUnit.MINUTES)
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
				.build()
			manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
		}

		/** The local network this phone is on, like "192.168.1.0/24"; null on mobile data. */
		fun currentSubnet(context: Context): String?
		{
			return try
			{
				val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
				val network = cm.activeNetwork ?: return null
				val caps = cm.getNetworkCapabilities(network) ?: return null
				if(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
					return null
				val address = cm.getLinkProperties(network)?.linkAddresses?.firstOrNull { it.address is Inet4Address } ?: return null
				val prefix = address.prefixLength
				val ip = ByteBuffer.wrap(address.address.address).int
				val mask = if(prefix == 0) 0 else -1 shl (32 - prefix)
				val net = ip and mask
				"${(net ushr 24) and 255}.${(net ushr 16) and 255}.${(net ushr 8) and 255}.${net and 255}/$prefix"
			}
			catch(e: Exception)
			{
				null
			}
		}
	}
}
