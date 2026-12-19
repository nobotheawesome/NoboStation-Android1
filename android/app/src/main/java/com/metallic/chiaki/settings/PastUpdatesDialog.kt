// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.settings

import android.app.Activity
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.appcompat.app.AppCompatActivity
import com.metallic.chiaki.common.UpdateNotifier
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.pylux.stream.BuildConfig
import com.pylux.stream.R
import kotlinx.coroutines.launch

/** Settings > About > Past updates: every recent release with what changed in it. */
object PastUpdatesDialog
{
	fun show(activity: Activity)
	{
		val dp = activity.resources.displayMetrics.density
		fun px(v: Int) = (v * dp).toInt()

		val column = LinearLayout(activity).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(px(24), px(8), px(24), px(8))
		}
		val progress = ProgressBar(activity).apply { isIndeterminate = true }
		column.addView(progress)

		val dialog = activity.alertDialogBuilder()
			.setTitle(R.string.past_updates_title)
			.setView(ScrollView(activity).apply { addView(column) })
			.setPositiveButton(R.string.quick_settings_close, null)
			.show()

		val scope = (activity as? AppCompatActivity)?.lifecycleScope ?: return
		scope.launch {
			val releases = UpdateNotifier.fetchAll()
			if(!dialog.isShowing)
				return@launch
			column.removeView(progress)
			if(releases == null)
			{
				column.addView(TextView(activity).apply { text = activity.getString(R.string.past_updates_failed) })
				return@launch
			}
			if(releases.isEmpty())
			{
				column.addView(TextView(activity).apply { text = activity.getString(R.string.past_updates_empty) })
				return@launch
			}
			releases.forEach { release ->
				column.addView(TextView(activity).apply {
					text = if(release.version == BuildConfig.NOBOSTATION_RELEASE_VERSION)
						activity.getString(R.string.past_updates_version_current, release.version)
					else
						activity.getString(R.string.past_updates_version, release.version)
					setTypeface(typeface, Typeface.BOLD)
					textSize = 16f
					setPadding(0, px(16), 0, px(4))
				}, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
				column.addView(TextView(activity).apply {
					text = if(release.notes.isEmpty()) activity.getString(R.string.past_updates_no_notes) else UpdateNotifier.formatNotes(release.notes)
					textSize = 14f
				})
			}
		}
	}
}
