// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.main

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.core.view.isGone
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.metallic.chiaki.common.ext.enableFocusableInTouchModeForTv
import com.metallic.chiaki.common.ext.isTv
import com.pylux.stream.R
import com.metallic.chiaki.common.*
import com.metallic.chiaki.session.ConsoleSleeper
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.metallic.chiaki.common.ext.putRevealExtra
import com.metallic.chiaki.common.PsnTokenManager
import com.metallic.chiaki.common.ext.viewModelFactory
import com.pylux.stream.databinding.FragmentRemotePlayBinding
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.manualconsole.EditManualConsoleActivity
import com.metallic.chiaki.regist.RegistActivity
import com.metallic.chiaki.regist.PsnAutoRegistration
import com.metallic.chiaki.stream.StreamActivity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

class RemotePlayFragment : Fragment()
{
	companion object
	{
		private const val TAG = "RemotePlayFragment"
		private const val REQUEST_PSN_LOGIN = 1
		/** How long after the app opens a favorite console may still appear and be auto-connected. */
		private const val LAUNCH_FAVORITE_WINDOW_MS = 20_000L
		/** Process-wide, so rotating the screen or switching tabs never repeats the launch action. */
		private var launchActionDone = false
		private val processStart = android.os.SystemClock.elapsedRealtime()
	}

	private lateinit var viewModel: MainViewModel
	private lateinit var binding: FragmentRemotePlayBinding
	private var hostsAdapter: DisplayHostRecyclerViewAdapter? = null

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?
	): View
	{
		binding = FragmentRemotePlayBinding.inflate(inflater, container, false)
		return binding.root
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?)
	{
		super.onViewCreated(view, savedInstanceState)

		viewModel = ViewModelProvider(requireActivity(), viewModelFactory {
			MainViewModel(getDatabase(requireContext()), Preferences(requireContext()), ConsoleMetaStore(requireContext()))
		}).get(MainViewModel::class.java)

		setupFloatingActionButton()
		setupRecyclerView()
		observeViewModel()
		updateRefreshButtonText()
		// Speed dial is INVISIBLE when collapsed but children stay in the tree; keep them unfocusable until expanded.
		applySpeedDialFocusWhenCollapsed(binding.floatingActionButton.isExpanded)
	}

	override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?)
	{
		super.onActivityResult(requestCode, resultCode, data)
		if (requestCode == REQUEST_PSN_LOGIN && resultCode == android.app.Activity.RESULT_OK)
		{
			updateRefreshButtonText()
			Toast.makeText(requireContext(), R.string.remote_play_psn_login_success_toast, Toast.LENGTH_SHORT).show()
		}
	}

	private fun launchPsnLogin()
	{
		val intent = Intent(requireContext(), com.metallic.chiaki.cloudplay.PsnLoginActivity::class.java)
		startActivityForResult(intent, REQUEST_PSN_LOGIN)
	}

	private fun updateRefreshButtonText()
	{
		val prefs = Preferences(requireContext())
		val isLoggedIn = prefs.hasPsnRemotePlayTokens || prefs.hasNpssoToken()
		
		binding.refreshPsnLabelButton.text = if (isLoggedIn) {
			getString(R.string.remote_play_refresh_consoles_button)
		} else {
			getString(R.string.remote_play_login_to_add_consoles_button)
		}
	}

	private fun setupFloatingActionButton()
	{
		binding.floatingActionButton.setOnClickListener {
			expandFloatingActionButton(!binding.floatingActionButton.isExpanded)
		}
		binding.floatingActionButtonDialBackground.setOnClickListener {
			expandFloatingActionButton(false)
		}

		binding.addManualButton.setOnClickListener { addManualConsole() }
		binding.addManualLabelButton.setOnClickListener { addManualConsole() }

		binding.refreshPsnButton.setOnClickListener { refreshPsnConsoles() }
		binding.refreshPsnLabelButton.setOnClickListener { refreshPsnConsoles() }

		binding.registerButton.setOnClickListener { showRegistration() }
		binding.registerLabelButton.setOnClickListener { showRegistration() }

		binding.root.enableFocusableInTouchModeForTv(requireContext())
		val fabFocus = View.OnFocusChangeListener { v, hasFocus ->
			v.foreground = if (hasFocus)
				android.graphics.drawable.GradientDrawable().apply {
					shape = android.graphics.drawable.GradientDrawable.OVAL
					setColor(0x33FFD700.toInt())
					setStroke(3, 0xCCFFD700.toInt())
				}
			else null
		}
		binding.floatingActionButton.onFocusChangeListener = fabFocus
		binding.refreshPsnButton.onFocusChangeListener = fabFocus
		binding.registerButton.onFocusChangeListener = fabFocus
		binding.addManualButton.onFocusChangeListener = fabFocus

		val labelFocus = View.OnFocusChangeListener { v, hasFocus ->
			v.foreground = if (hasFocus)
				android.graphics.drawable.GradientDrawable().apply {
					shape = android.graphics.drawable.GradientDrawable.RECTANGLE
					cornerRadius = 16f
					setColor(0x33FFD700.toInt())
					setStroke(3, 0xCCFFD700.toInt())
				}
			else null
		}
		binding.refreshPsnLabelButton.onFocusChangeListener = labelFocus
		binding.registerLabelButton.onFocusChangeListener = labelFocus
		binding.addManualLabelButton.onFocusChangeListener = labelFocus
	}

	private fun setupRecyclerView()
	{
		val recyclerViewAdapter = DisplayHostRecyclerViewAdapter(
			this::hostTriggered,
			this::wakeupHost,
			this::editHost,
			this::deleteHost,
			this::toggleFavorite,
			this::showConsoleSettings,
			this::sleepConsole,
			this::switchUser
		)
		hostsAdapter = recyclerViewAdapter
		binding.hostsRecyclerView.adapter = recyclerViewAdapter
		binding.hostsRecyclerView.layoutManager = LinearLayoutManager(requireContext())
		binding.hostsRecyclerView.isFocusable = false
		binding.hostsRecyclerView.isFocusableInTouchMode = false
		binding.hostsRecyclerView.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS

		viewModel.displayHosts.observe(viewLifecycleOwner, Observer { hosts ->
			val top = binding.hostsRecyclerView.computeVerticalScrollOffset() == 0
			recyclerViewAdapter.hosts = hosts
			recordFavoriteStates(hosts)
			maybeLaunchFavorite(hosts)
			if (top)
				binding.hostsRecyclerView.scrollToPosition(0)
			updateEmptyInfo()
		})

		// Doesn't change *which* hosts are shown (displayHosts above already covers that), only
		// how a given tile's status reads — DiffUtil would otherwise skip rebinding an
		// unaffected-looking row, so this forces a full refresh instead of relying on
		// displayHosts to re-emit on its own. See MainViewModel.hostTransitions' doc comment.
		viewModel.hostTransitions.observe(viewLifecycleOwner, Observer { transitions ->
			recyclerViewAdapter.hostTransitions = transitions
			recyclerViewAdapter.notifyDataSetChanged()
		})
	}

	private fun observeViewModel()
	{
		viewModel.discoveryActive.observe(viewLifecycleOwner, Observer { active ->
			updateEmptyInfo()
		})
	}

	// Deliberately onResume/onPause, not onStart/onStop: MainActivity hosts this fragment inside
	// a ViewPager2, which only ever drops a non-current page down to STARTED (calling onPause),
	// never all the way to onStop, so onStart/onStop effectively never fired again once this
	// fragment was first created — discovery ran continuously in the background even while the
	// user was sat on the Cloud Play tab. onResume/onPause are the ones that actually track
	// whether this tab is the one currently on screen (see MainActivity.applyViewPagerPageFocusIsolation
	// for the same ViewPager2 behaviour being worked around elsewhere).
	override fun onResume()
	{
		viewModel.accountsChanged() // re-pick pairings after registering another user
		super.onResume()
		updateRefreshButtonText()
		viewModel.resumeDiscovery()
		// Also refresh PSN hosts if tokens are available
		val hasPsnTokens = Preferences(requireContext()).hasPsnRemotePlayTokens
		Log.i(TAG, "onResume: hasPsnTokens=$hasPsnTokens")
		if(hasPsnTokens)
			viewModel.refreshPsnHostsIfStale()
	}

	override fun onPause()
	{
		super.onPause()
		viewModel.discoveryManager.pause()
	}

	private fun updateEmptyInfo()
	{
		if(viewModel.displayHosts.value?.isEmpty() ?: true)
		{
			binding.emptyInfoLayout.visibility = View.VISIBLE
			val discoveryActive = viewModel.discoveryActive.value ?: false
			binding.emptyInfoImageView.setImageResource(if(discoveryActive) R.drawable.ic_discover_on else R.drawable.ic_discover_off)
			binding.emptyInfoTextView.setText(if(discoveryActive) R.string.display_hosts_empty_discovery_on_info else R.string.display_hosts_empty_discovery_off_info)
		}
		else
			binding.emptyInfoLayout.visibility = View.GONE
	}

	private fun expandFloatingActionButton(expand: Boolean)
	{
		binding.floatingActionButton.isExpanded = expand
		binding.floatingActionButton.isActivated = binding.floatingActionButton.isExpanded
		applySpeedDialFocusWhenCollapsed(expand)
	}

	/** Collapsed speed-dial uses INVISIBLE (not GONE); keep hidden actions out of focus traversal. */
	private fun applySpeedDialFocusWhenCollapsed(expanded: Boolean)
	{
		val dial = binding.floatingActionButtonDial
		val ids = intArrayOf(
			R.id.refreshPsnButton, R.id.refreshPsnLabelButton,
			R.id.registerButton, R.id.registerLabelButton,
			R.id.addManualButton, R.id.addManualLabelButton,
		)
		for (id in ids)
		{
			dial.findViewById<View>(id)?.apply {
				isFocusable = expanded
				// On phones, focusableInTouchMode makes the first tap only focus (yellow) and the second
				// tap click — same issue as [enableFocusableInTouchModeForTv]. TV D-pad still works with
				// isFocusable=true; touch-mode focus is for Leanback / TV remote edge cases.
				isFocusableInTouchMode = expanded && requireContext().isTv()
			}
		}
		dial.isFocusable = false
		dial.isFocusableInTouchMode = false
		binding.floatingActionButtonDialBackground.isFocusable = false
		binding.floatingActionButtonDialBackground.isFocusableInTouchMode = false
	}

	private fun addManualConsole()
	{
		Intent(requireContext(), EditManualConsoleActivity::class.java).also {
			it.putRevealExtra(binding.addManualButton, binding.rootLayout)
			startActivity(it, ActivityOptions.makeSceneTransitionAnimation(requireActivity()).toBundle())
		}
	}

	private fun showRegistration()
	{
		Intent(requireContext(), RegistActivity::class.java).also {
			it.putRevealExtra(binding.registerButton, binding.rootLayout)
			startActivity(it, ActivityOptions.makeSceneTransitionAnimation(requireActivity()).toBundle())
		}
	}

	private fun refreshPsnConsoles()
	{
		val prefs = Preferences(requireContext())
		if(prefs.hasPsnRemotePlayTokens)
		{
			Toast.makeText(requireContext(), R.string.remote_play_refreshing_consoles_toast, Toast.LENGTH_SHORT).show()
			viewModel.refreshPsnHosts()
			expandFloatingActionButton(false)
			return
		}
		// Have NPSSO (e.g. signed in via Cloud Play) but no Remote Play tokens yet – exchange now
		if(prefs.hasNpssoToken())
		{
			Toast.makeText(requireContext(), R.string.remote_play_setting_up_psn_toast, Toast.LENGTH_SHORT).show()
			expandFloatingActionButton(false)
			Thread {
				val tokenManager = PsnTokenManager(prefs)
				val npsso = prefs.getNpssoToken()
				val ok = tokenManager.exchangeNpssoForTokens(npsso)
				activity?.runOnUiThread {
					if(ok)
					{
						Toast.makeText(requireContext(), R.string.remote_play_refreshing_consoles_toast, Toast.LENGTH_SHORT).show()
						viewModel.refreshPsnHosts()
						updateRefreshButtonText()
					}
					else
					{
						Toast.makeText(requireContext(), R.string.remote_play_token_exchange_failed_toast, Toast.LENGTH_LONG).show()
					}
				}
			}.start()
			return
		}
		// Not logged in - show login dialog
		expandFloatingActionButton(false)
		requireContext().alertDialogBuilder()
			.setTitle(R.string.remote_play_login_required_title)
			.setMessage(R.string.remote_play_login_required_message)
			.setPositiveButton(R.string.psn_login_title) { _, _ ->
				launchPsnLogin()
			}
			.setNegativeButton(R.string.action_cancel, null)
			.create()
			.show()
	}

	private fun hostTriggered(host: DisplayHost)
	{
		Log.i(TAG, "hostTriggered: type=${host.javaClass.simpleName}, name=${host.name}, host=${host.host}, registered=${host.isRegistered}")

		// A saved (currently unseen) console has no address to connect to yet.
		if(host is SavedDisplayHost)
		{
			Toast.makeText(
				requireContext(),
				getString(R.string.display_host_saved_offline_toast, host.name ?: getString(R.string.display_host_remote_console)),
				Toast.LENGTH_LONG
			).show()
			return
		}

		// PSN host handling
		if(host is PsnDisplayHost)
		{
			handlePsnHostTriggered(host)
			return
		}

		val registeredHost = host.registeredHost
		if(registeredHost != null)
		{
			fun connect() {
				val prefs = Preferences(requireContext())
				val meta = ConsoleMetaStore(requireContext())
				val metaId = registeredHost.serverMac.toString()
				meta.markUsed(metaId)
				val connectInfo = ConnectInfo(
					ps5 = host.isPS5,
					host = host.host,
					registKey = registeredHost.rpRegistKey,
					morning = registeredHost.rpKey,
					videoProfile = meta.videoProfile(metaId, prefs),
					adaptiveFramePacingEnabled = prefs.videoPacing.isSmooth
				)
				Intent(requireContext(), StreamActivity::class.java).let {
					it.putExtra(StreamActivity.EXTRA_CONNECT_INFO, connectInfo)
					it.putExtra(StreamActivity.EXTRA_CONSOLE_ID, registeredHost.serverMac.toString())
					it.putExtra(StreamActivity.EXTRA_CONSOLE_NAME, registeredHost.serverNickname ?: host.name ?: "")
					startActivity(it)
				}
			}

			if(host is DiscoveredDisplayHost && host.discoveredHost.state == DiscoveryHost.State.STANDBY)
				wakeAndConnect(host) { connect() } // asleep: wake it, then connect on its own
			else
				connect()
		}
		else
		{
			// Not registered - check if we can offer automatic registration
			val prefs = Preferences(requireContext())
			val isPsnLoggedIn = prefs.hasPsnRemotePlayTokens
			// Check if this locally-discovered host also has a PSN DUID
			val duid = (host as? DiscoveredDisplayHost)?.psnDuid
			Log.i(TAG, "Unregistered host: isPsnLoggedIn=$isPsnLoggedIn, duid=$duid, hostType=${host.javaClass.simpleName}")

			if(!isPsnLoggedIn)
			{
		// Not logged in to PSN - ask if they want to login or do manual registration
		// Matches Qt: onRegistDialogRequested when !isPsnLoggedIn
		requireContext().alertDialogBuilder()
			.setTitle(R.string.remote_play_console_setup_title)
			.setMessage(R.string.remote_play_console_setup_message)
			.setPositiveButton(R.string.psn_login_title) { _, _ ->
				launchPsnLogin()
			}
			.setNegativeButton(R.string.action_manual) { _, _ ->
				launchManualRegistration(host)
			}
			.create()
			.show()
			}
			else if(duid != null)
			{
				// Logged in to PSN and host has a matching DUID - offer auto or manual
				// Matches Qt: onRegistDialogRequested when isPsnLoggedIn && duid
				Log.i(TAG, "Discovered host has PSN DUID=$duid, showing auto/manual dialog")
				val message = if(host.isPS5)
					getString(R.string.remote_play_auto_registration_confirm_ps5)
				else
					getString(R.string.remote_play_auto_registration_confirm_ps4)

				requireContext().alertDialogBuilder()
					.setTitle(R.string.remote_play_registration_type_title)
					.setMessage(message)
					.setPositiveButton(R.string.action_automatic) { _, _ ->
						Log.i(TAG, "User chose automatic PSN registration for discovered host")
						showAutoRegistrationDialog(duid, host.name ?: getString(R.string.console_generic_name), host.isPS5)
					}
					.setNegativeButton(R.string.action_manual) { _, _ ->
						launchManualRegistration(host)
					}
					.create()
					.show()
			}
			else
			{
				// Logged in to PSN but no DUID match - manual only
				launchManualRegistration(host)
			}
		}
	}

	private var autoRegistration: PsnAutoRegistration? = null

	private fun showAutoRegistrationDialog(duid: String, hostName: String, isPS5: Boolean)
	{
		val ctx = requireContext()

		// Build a simple layout with progress + status
		val layout = LinearLayout(ctx).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(64, 48, 64, 16)
		}
		val progressBar = ProgressBar(ctx).apply {
			isIndeterminate = true
		}
		val statusText = TextView(ctx).apply {
			textSize = 14f
			setPadding(0, 24, 0, 0)
			text = getString(R.string.remote_play_starting_registration)
		}
		layout.addView(progressBar)
		layout.addView(statusText)

		var dialog: AlertDialog? = null
		val registration = PsnAutoRegistration(
			context = ctx,
			duid = duid,
			hostName = hostName,
			isPS5 = isPS5,
			onStatus = { msg ->
				statusText.text = msg
			},
			onSuccess = { nickname ->
				dialog?.dismiss()
				autoRegistration = null
				Toast.makeText(ctx, getString(R.string.remote_play_registered_successfully_toast, nickname), Toast.LENGTH_SHORT).show()
			},
			onError = { msg ->
				progressBar.visibility = View.GONE
				statusText.text = msg
				// Replace the cancel button with a close button
				dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.text = getString(R.string.quick_settings_close)
			}
		)
		autoRegistration = registration

		dialog = ctx.alertDialogBuilder()
			.setTitle(getString(R.string.remote_play_registering_title, hostName))
			.setView(layout)
			.setNegativeButton(R.string.action_cancel) { _, _ ->
				registration.cancel()
				autoRegistration = null
			}
			.setOnDismissListener {
				// If dismissed without completing, clean up
				registration.dispose()
				autoRegistration = null
			}
			.setCancelable(true)
			.create()

		dialog.show()
		registration.start()
	}

	private fun launchManualRegistration(host: DisplayHost)
	{
		Intent(requireContext(), RegistActivity::class.java).let {
			it.putExtra(RegistActivity.EXTRA_HOST, host.host)
			it.putExtra(RegistActivity.EXTRA_BROADCAST, false)
			it.putExtra(RegistActivity.EXTRA_IS_PS5, host.isPS5)
			if(host is ManualDisplayHost)
				it.putExtra(RegistActivity.EXTRA_ASSIGN_MANUAL_HOST_ID, host.manualHost.id)
			startActivity(it)
		}
	}

	/**
	 * Handle tapping a PSN-discovered host.
	 * If registered: start PSN holepunch connection.
	 * If not registered: launch PSN remote registration.
	 */
	private fun handlePsnHostTriggered(host: PsnDisplayHost)
	{
		Log.i(TAG, "handlePsnHostTriggered: name=${host.name}, duid=${host.duid}, isPS5=${host.isPS5}, registered=${host.isRegistered}")
		val prefs = Preferences(requireContext())

		// Check for valid PSN tokens
		if(!prefs.hasPsnRemotePlayTokens)
		{
			Log.w(TAG, "No PSN tokens available, showing login prompt")
			requireContext().alertDialogBuilder()
				.setTitle(R.string.remote_play_login_required_title)
				.setMessage(R.string.remote_play_psn_login_required_for_holepunch_message)
				.setPositiveButton(android.R.string.ok, null)
				.show()
			return
		}

		val registeredHost = host.registeredHost
		if(registeredHost != null)
		{
			// Console is registered - connect via PSN holepunch
			Log.i(TAG, "PSN host registered, starting PSN connection (duid=${host.duid}, accountId=${prefs.psnAccountId.take(8)}...)")
			val meta = ConsoleMetaStore(requireContext())
			val metaId = registeredHost.serverMac.toString()
			meta.markUsed(metaId)
			val connectInfo = ConnectInfo(
				ps5 = host.isPS5,
				host = "", // No direct IP for PSN connections
				registKey = registeredHost.rpRegistKey,
				morning = registeredHost.rpKey,
				videoProfile = meta.videoProfile(metaId, prefs),
				adaptiveFramePacingEnabled = prefs.videoPacing.isSmooth,
				duid = host.duid,
				psnToken = prefs.psnAuthToken,
				psnAccountId = prefs.psnAccountId
			)
			Intent(requireContext(), StreamActivity::class.java).let {
				it.putExtra(StreamActivity.EXTRA_CONNECT_INFO, connectInfo)
				it.putExtra(StreamActivity.EXTRA_CONSOLE_ID, registeredHost.serverMac.toString())
				it.putExtra(StreamActivity.EXTRA_CONSOLE_NAME, registeredHost.serverNickname ?: host.name ?: "")
				startActivity(it)
			}
		}
		else
		{
			// Console not registered - ask automatic or manual
			// Matches Qt: onRegistDialogRequested when isPsnLoggedIn && duid
			Log.i(TAG, "PSN host NOT registered, showing auto/manual dialog (duid=${host.duid})")
			val message = if(host.isPS5)
				getString(R.string.remote_play_auto_registration_confirm_ps5)
			else
				getString(R.string.remote_play_auto_registration_confirm_ps4)

			requireContext().alertDialogBuilder()
				.setTitle(R.string.remote_play_registration_type_title)
				.setMessage(message)
				.setPositiveButton(R.string.action_automatic) { _, _ ->
					Log.i(TAG, "User chose automatic PSN registration")
					showAutoRegistrationDialog(host.duid, host.name ?: getString(R.string.console_generic_name), host.isPS5)
				}
				.setNegativeButton(R.string.action_manual) { _, _ ->
					Log.i(TAG, "User chose manual registration")
					// For PSN hosts, we don't have a local IP, so launch with broadcast
					Intent(requireContext(), RegistActivity::class.java).let {
						it.putExtra(RegistActivity.EXTRA_HOST, "")
						it.putExtra(RegistActivity.EXTRA_BROADCAST, true)
						it.putExtra(RegistActivity.EXTRA_IS_PS5, host.isPS5)
						startActivity(it)
					}
				}
				.create()
				.show()
		}
	}

	/** Wakes a console that's in rest mode and connects to it by itself once it's really ready,
	 *  behind a "Turning on <console>" popup (Cancel stops waiting; the console still wakes). */
	private fun wakeAndConnect(host: DisplayHost, connect: () -> Unit)
	{
		val id = host.id
		if(id == null || host.registeredHost == null)
		{
			connect()
			return
		}
		val name = host.name ?: getString(R.string.display_host_remote_console)
		val padding = (24 * resources.displayMetrics.density).toInt()
		val container = LinearLayout(requireContext()).apply {
			gravity = android.view.Gravity.CENTER
			setPadding(padding, padding, padding, 0)
			addView(ProgressBar(requireContext()).apply { isIndeterminate = true })
		}

		var finished = false
		var started = false
		var sawConfirmed = false
		lateinit var observer: Observer<Map<String, HostTransitionState>>
		val dialog = requireContext().alertDialogBuilder()
			.setTitle(getString(R.string.wake_and_connect_title, name))
			.setMessage(R.string.wake_and_connect_message)
			.setView(container)
			.setCancelable(false)
			.setNeutralButton(R.string.action_hide, null)
			.setNegativeButton(R.string.action_cancel) { _, _ ->
				finished = true
				viewModel.hostTransitions.removeObserver(observer)
			}
			.show()

		observer = Observer { transitions ->
			if(finished) return@Observer
			when(transitions[id])
			{
				HostTransitionState.WAKING -> started = true
				HostTransitionState.CONFIRMED_ON_WAITING ->
				{
					started = true
					sawConfirmed = true
				}
				null ->
				{
					// The wake-up (probe + the short settle time after it) has run its course.
					if(started)
					{
						finished = true
						viewModel.hostTransitions.removeObserver(observer)
						try { dialog.dismiss() } catch(e: Exception) { Log.w(TAG, "dialog dismiss failed", e) }
						if(sawConfirmed)
							connect()
						else
							Toast.makeText(requireContext(), getString(R.string.wake_and_connect_failed, name), Toast.LENGTH_LONG).show()
					}
				}
			}
		}
		// wakeupHost() sets the WAKING state synchronously, so it is already there when observing starts.
		wakeupHost(host)
		viewModel.hostTransitions.observe(viewLifecycleOwner, observer)
		// Leaving the screen mid-wake: close the popup rather than leave it hanging.
		viewLifecycleOwner.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
			override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner)
			{
				try { dialog.dismiss() } catch(e: Exception) { Log.w(TAG, "dialog dismiss failed", e) }
			}
		})
	}

	private fun toggleFavorite(host: DisplayHost)
	{
		val id = host.metaId ?: return
		val store = ConsoleMetaStore(requireContext())
		val nowFavorite = !store.isFavorite(id)
		store.setFavorite(id, nowFavorite)
		host.name?.let { store.setName(id, it) }
		hostsAdapter?.notifyDataSetChanged()
		Toast.makeText(
			requireContext(),
			getString(if(nowFavorite) R.string.favorite_added_toast else R.string.favorite_removed_toast, host.name ?: getString(R.string.display_host_remote_console)),
			Toast.LENGTH_SHORT
		).show()
	}

	/** While the app is open, quietly remember what state each favorite is in, so the background
	 *  checker only ever announces changes it saw happen, never a state the user already saw. */
	private fun recordFavoriteStates(hosts: List<DisplayHost>)
	{
		val ctx = context ?: return
		val store = ConsoleMetaStore(ctx)
		val favorites = store.favoriteIds().toSet()
		if(favorites.isEmpty())
			return
		var seen = false
		for(h in hosts)
		{
			if(h !is DiscoveredDisplayHost)
				continue
			val id = h.metaId ?: continue
			if(id !in favorites)
				continue
			seen = true
			h.name?.let { store.setName(id, it) }
			store.setAbsentCount(id, 0)
			when(h.discoveredHost.state)
			{
				DiscoveryHost.State.READY -> store.setLastState(id, ConsoleMetaStore.STATE_ON)
				DiscoveryHost.State.STANDBY -> store.setLastState(id, ConsoleMetaStore.STATE_REST)
				else -> {}
			}
		}
		if(seen)
			FavoriteStatusWorker.currentSubnet(ctx)?.let { store.homeSubnet = it }
	}

	/** Puts an online console into rest mode in the background; the popup can be hidden and the
	 *  result then arrives as a toast instead. */
	private fun sleepConsole(host: DisplayHost)
	{
		val id = host.metaId ?: return
		val appContext = requireContext().applicationContext
		val name = host.name ?: getString(R.string.display_host_remote_console)
		if(ConsoleSleeper.isBusy(id))
			return
		val padding = (24 * resources.displayMetrics.density).toInt()
		val container = LinearLayout(requireContext()).apply {
			gravity = android.view.Gravity.CENTER
			setPadding(padding, padding, padding, 0)
			addView(ProgressBar(requireContext()).apply { isIndeterminate = true })
		}
		val dialog = requireContext().alertDialogBuilder()
			.setTitle(getString(R.string.sleep_title, name))
			.setMessage(R.string.sleep_message)
			.setView(container)
			.setCancelable(false)
			.setNegativeButton(R.string.action_hide, null)
			.show()
		viewLifecycleOwner.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
			override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner)
			{
				try { dialog.dismiss() } catch(e: Exception) { Log.w(TAG, "dialog dismiss failed", e) }
			}
		})
		ConsoleSleeper.sleep(requireContext(), id, host) { result ->
			try { dialog.dismiss() } catch(e: Exception) { Log.w(TAG, "dialog dismiss failed", e) }
			val message = when(result)
			{
				ConsoleSleeper.Result.DONE -> R.string.sleep_done
				ConsoleSleeper.Result.NEEDS_PIN -> R.string.sleep_needs_pin
				ConsoleSleeper.Result.FAILED -> R.string.sleep_failed
			}
			Toast.makeText(appContext, appContext.getString(message, name), Toast.LENGTH_LONG).show()
		}
	}

	/** Lets the user pick which PSN account's pairing this console tile connects with. */
	private fun switchUser(host: DisplayHost)
	{
		val mac = host.registeredHost?.serverMac ?: return
		val store = ConsoleMetaStore(requireContext())
		val rows = viewModel.allRegisteredHosts.filter { it.serverMac == mac }.sortedBy { it.id }
		val labels = rows.mapIndexed { index, row ->
			store.accountLabel(row.id) ?: getString(R.string.switch_user_default_name, index + 1)
		}.toTypedArray()
		val currentId = host.registeredHost?.id
		requireContext().alertDialogBuilder()
			.setTitle(R.string.action_switch_user)
			.setSingleChoiceItems(labels, rows.indexOfFirst { it.id == currentId }.coerceAtLeast(0)) { dialog, which ->
				store.setActiveAccount(mac.toString(), rows[which].id)
				viewModel.accountsChanged()
				dialog.dismiss()
				Toast.makeText(requireContext(), getString(R.string.switch_user_done, labels[which]), Toast.LENGTH_SHORT).show()
			}
			.setNeutralButton(R.string.switch_user_add) { _, _ -> launchAddUser(host) }
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}

	private fun launchAddUser(host: DisplayHost)
	{
		Intent(requireContext(), RegistActivity::class.java).let {
			it.putExtra(RegistActivity.EXTRA_HOST, host.host)
			it.putExtra(RegistActivity.EXTRA_BROADCAST, false)
			it.putExtra(RegistActivity.EXTRA_IS_PS5, host.isPS5)
			it.putExtra(RegistActivity.EXTRA_ADD_USER, true)
			if(host is ManualDisplayHost)
				it.putExtra(RegistActivity.EXTRA_ASSIGN_MANUAL_HOST_ID, host.manualHost.id)
			startActivity(it)
		}
	}

	private fun showConsoleSettings(host: DisplayHost)
	{
		val id = host.metaId ?: return
		ConsoleStreamSettingsDialog.show(requireContext(), id, host.name ?: getString(R.string.display_host_remote_console))
	}

	/** Once per app launch: if the user turned on "Wake and connect favorite on open", connects to
	 *  the favorite console as soon as it shows up (waking it first when it's in rest mode). */
	private fun maybeLaunchFavorite(hosts: List<DisplayHost>)
	{
		if(launchActionDone)
			return
		val prefs = Preferences(requireContext())
		if(!prefs.autoConnectFavorite)
		{
			launchActionDone = true
			return
		}
		if(android.os.SystemClock.elapsedRealtime() - processStart > LAUNCH_FAVORITE_WINDOW_MS)
		{
			launchActionDone = true
			return
		}
		val favoriteId = ConsoleMetaStore(requireContext()).preferredFavoriteId()
		if(favoriteId == null)
		{
			launchActionDone = true
			return
		}
		val target = hosts.firstOrNull { it is DiscoveredDisplayHost && it.metaId == favoriteId } ?: return // not seen yet: keep waiting
		launchActionDone = true
		// Same path as tapping the tile (a sleeping console is woken first), but only after the
		// disclaimer and the update prompt have been dealt with, so they never end up under a stream.
		viewLifecycleOwner.lifecycleScope.launch {
			com.metallic.chiaki.common.VersionGuard.awaitCheck()
			if(com.metallic.chiaki.common.VersionGuard.isUpdateRequired())
				return@launch
			if(!UpdateNotifier.isDecided() && UpdateNotifier.awaitDecision() == UpdateNotifier.Decision.UPDATE)
				return@launch
			hostTriggered(target)
		}
	}

	private fun wakeupHost(host: DisplayHost)
	{
		val registeredHost = host.registeredHost ?: return
		viewModel.discoveryManager.sendWakeup(host.host, registeredHost.rpRegistKey, registeredHost.target.isPS5)
		// Wake-on-LAN gets the console's network stack up quickly, but confirmed on-device that
		// its actual Remote Play session-request listener takes a fair bit longer to come up —
		// this shows "Waking console" until a real connection to that listener succeeds. See
		// MainViewModel.markWaking's doc comment.
		viewModel.markWaking(host)
	}

	private fun editHost(host: DisplayHost)
	{
		if(host !is ManualDisplayHost)
			return
		Intent(requireContext(), EditManualConsoleActivity::class.java).also {
			it.putExtra(EditManualConsoleActivity.EXTRA_MANUAL_HOST_ID, host.manualHost.id)
			startActivity(it)
		}
	}

	private fun deleteHost(host: DisplayHost)
	{
		if(host !is ManualDisplayHost)
			return
		requireContext().alertDialogBuilder()
			.setMessage(getString(R.string.alert_message_delete_manual_host, host.manualHost.host))
			.setPositiveButton(R.string.action_delete) { _, _ ->
				viewModel.deleteManualHost(host.manualHost)
			}
			.setNegativeButton(R.string.action_keep) { _, _ -> }
			.create()
			.show()
	}
}

