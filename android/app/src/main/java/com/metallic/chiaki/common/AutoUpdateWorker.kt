// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Downloads a new release's APK in the background (Wi-Fi only), showing progress in a
 *  notification, then says it is ready to install. Android never lets an app install silently, so
 *  the last tap is always the user's. */
class AutoUpdateWorker(context: Context, params: WorkerParameters): CoroutineWorker(context, params)
{
	override suspend fun doWork(): Result
	{
		val version = inputData.getString(KEY_VERSION) ?: return Result.failure()
		val apkUrl = inputData.getString(KEY_APK_URL) ?: return Result.failure()
		val release = UpdateNotifier.Release(
			version, inputData.getString(KEY_PAGE_URL) ?: "", emptyList(), apkUrl, inputData.getLong(KEY_SIZE, 0L))
		val context = applicationContext
		return withContext(Dispatchers.IO) {
			try
			{
				UpdateNotifications.showDownloadProgress(context, version, -1)
				var lastShown = -1
				val file = ApkUpdater.downloadQuietly(context, release) { percent ->
					if(isStopped)
						throw IOException("stopped")
					if(percent == 100 || percent >= lastShown + 4)
					{
						lastShown = percent
						UpdateNotifications.showDownloadProgress(context, version, percent)
					}
				}
				UpdateNotifications.notifyReadyToInstall(context, release, file)
				Result.success()
			}
			catch(e: CancellationException)
			{
				UpdateNotifications.cancelDownloadProgress(context)
				throw e
			}
			catch(e: Exception)
			{
				UpdateNotifications.cancelDownloadProgress(context)
				if(runAttemptCount < 3)
					Result.retry()
				else
				{
					// Couldn't fetch it; at least say it exists (the in-app Update button still works).
					UpdateNotifications.notifyIfNew(context, release)
					Result.failure()
				}
			}
		}
	}

	companion object
	{
		private const val KEY_VERSION = "version"
		private const val KEY_APK_URL = "apk_url"
		private const val KEY_PAGE_URL = "page_url"
		private const val KEY_SIZE = "size"

		fun enqueue(context: Context, release: UpdateNotifier.Release)
		{
			val apkUrl = release.apkUrl ?: return
			val request = OneTimeWorkRequestBuilder<AutoUpdateWorker>()
				.setInputData(workDataOf(
					KEY_VERSION to release.version,
					KEY_APK_URL to apkUrl,
					KEY_PAGE_URL to release.url,
					KEY_SIZE to release.apkSize))
				.setConstraints(Constraints.Builder()
					.setRequiredNetworkType(NetworkType.UNMETERED)
					.setRequiresStorageNotLow(true)
					.build())
				.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
				.build()
			WorkManager.getInstance(context).enqueueUniqueWork("auto_update_${release.version}", ExistingWorkPolicy.KEEP, request)
		}
	}
}
