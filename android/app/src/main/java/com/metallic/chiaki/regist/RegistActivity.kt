// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.regist

import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.Window
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.pylux.stream.R
import com.metallic.chiaki.cloudplay.PsnLoginActivity
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.ext.RevealActivity
import com.pylux.stream.databinding.ActivityRegistBinding
import com.metallic.chiaki.lib.RegistInfo
import com.metallic.chiaki.lib.Target
import java.lang.IllegalArgumentException

class RegistActivity: AppCompatActivity(), RevealActivity
{
	companion object
	{
		const val EXTRA_HOST = "regist_host"
		const val EXTRA_BROADCAST = "regist_broadcast"
		const val EXTRA_ASSIGN_MANUAL_HOST_ID = "assign_manual_host_id"
		/** Whether the console being registered is a PS5, when already known from local/PSN
		 *  discovery — pre-selects the matching radio button instead of leaving the console-version
		 *  picker on its PS5 default (see [RegistViewModel.ps4Version]), which otherwise sends a
		 *  PS5-formatted registration request to an actual PS4 and times out (confirmed via a real
		 *  user report: "Regist timed out waiting for search response" for a PS4 console). Absent
		 *  when the console type genuinely isn't known upfront (e.g. the standalone "Register"
		 *  button with no host context) — the user must pick manually in that case. */
		const val EXTRA_IS_PS5 = "regist_is_ps5"
		/** Set when opened from "Switch user" -> "Add user": a duplicate console result goes straight to the add-user name prompt. */
		const val EXTRA_ADD_USER = "regist_add_user"

		private const val PIN_LENGTH = 8

		private const val REQUEST_REGIST = 1
		private const val REQUEST_PSN_LOGIN = 2
		private const val REQUEST_OTHER_ACCOUNT = 3
	}

	private lateinit var viewModel: RegistViewModel
	private lateinit var binding: ActivityRegistBinding

	override val revealWindow: Window get() = window
	override val revealIntent: Intent get() = intent
	override val revealRootLayout: View get() = binding.rootLayout

	override fun onCreate(savedInstanceState: Bundle?)
	{
		val prefs = Preferences(this)
		if (prefs.getThemeColour() != "pink") setTheme(prefs.getThemeStyleRes())
		super.onCreate(savedInstanceState)
		binding = ActivityRegistBinding.inflate(layoutInflater)
		setContentView(binding.root)
		handleReveal()

		viewModel = ViewModelProvider(this).get(RegistViewModel::class.java)

		binding.hostEditText.setText(intent.getStringExtra(EXTRA_HOST) ?: "255.255.255.255")
		binding.broadcastCheckBox.isChecked = intent.getBooleanExtra(EXTRA_BROADCAST, true)

		if(savedInstanceState == null && intent.hasExtra(EXTRA_IS_PS5))
		{
			viewModel.ps4Version.value = if(intent.getBooleanExtra(EXTRA_IS_PS5, true))
				RegistViewModel.ConsoleVersion.PS5
			else
				RegistViewModel.ConsoleVersion.PS4_GE_8
		}

		binding.registButton.setOnClickListener { doRegist() }
		binding.obtainAccountIdButton.setOnClickListener { obtainAccountId() }
		binding.obtainOtherAccountIdButton.setOnClickListener { obtainOtherAccountId() }

		binding.ps4VersionRadioGroup.check(when(viewModel.ps4Version.value ?: RegistViewModel.ConsoleVersion.PS5) {
			RegistViewModel.ConsoleVersion.PS5 -> R.id.ps5RadioButton
			RegistViewModel.ConsoleVersion.PS4_GE_8 -> R.id.ps4VersionGE8RadioButton
			RegistViewModel.ConsoleVersion.PS4_GE_7 -> R.id.ps4VersionGE7RadioButton
			RegistViewModel.ConsoleVersion.PS4_LT_7 -> R.id.ps4VersionLT7RadioButton
		})

		binding.ps4VersionRadioGroup.setOnCheckedChangeListener { _, checkedId ->
			viewModel.ps4Version.value = when(checkedId)
			{
				R.id.ps5RadioButton -> RegistViewModel.ConsoleVersion.PS5
				R.id.ps4VersionGE8RadioButton -> RegistViewModel.ConsoleVersion.PS4_GE_8
				R.id.ps4VersionGE7RadioButton -> RegistViewModel.ConsoleVersion.PS4_GE_7
				R.id.ps4VersionLT7RadioButton -> RegistViewModel.ConsoleVersion.PS4_LT_7
				else -> RegistViewModel.ConsoleVersion.PS5
			}
		}

		viewModel.ps4Version.observe(this, Observer {
			binding.psnAccountIdHelpGroup.visibility = if(it == RegistViewModel.ConsoleVersion.PS4_LT_7) View.GONE else View.VISIBLE
			binding.psnIdTextInputLayout.hint = getString(when(it!!)
			{
				RegistViewModel.ConsoleVersion.PS4_LT_7 -> R.string.hint_regist_psn_online_id
				else -> R.string.hint_regist_psn_account_id
			})
			binding.pinHelpBeforeTextView.setText(if(it.isPS5) R.string.regist_pin_instructions_ps5_before else R.string.regist_pin_instructions_ps4_before)
			binding.pinHelpNavigationTextView.setText(if(it.isPS5) R.string.regist_pin_instructions_ps5_navigation else R.string.regist_pin_instructions_ps4_navigation)
		})
	}

	private fun obtainAccountId()
	{
		val accountId = Preferences(this).psnAccountId
		if(accountId.isEmpty())
		{
			// Not signed in yet (or the ID couldn't be read last time): sign in now and fill it in.
			Toast.makeText(this, R.string.regist_obtain_account_id_signing_in, Toast.LENGTH_LONG).show()
			startActivityForResult(Intent(this, PsnLoginActivity::class.java), REQUEST_PSN_LOGIN)
			return
		}
		binding.psnIdEditText.setText(accountId)
		binding.psnIdEditText.error = null
	}

	/** Gets the ID of a different PSN account (someone else's) without changing the account this app is signed in with. */
	private fun obtainOtherAccountId()
	{
		startActivityForResult(
			Intent(this, PsnLoginActivity::class.java).putExtra(PsnLoginActivity.EXTRA_ID_ONLY, true),
			REQUEST_OTHER_ACCOUNT)
	}

	private fun doRegist()
	{
		val ps4Version = viewModel.ps4Version.value ?: RegistViewModel.ConsoleVersion.PS5

		val host = binding.hostEditText.text.toString().trim()
		val hostValid = host.isNotEmpty()
		val broadcast = binding.broadcastCheckBox.isChecked

		var psnId = binding.psnIdEditText.text.toString().trim()
		if(ps4Version != RegistViewModel.ConsoleVersion.PS4_LT_7)
		{
			// A plain number (the raw PSN account ID) is converted to the format the console wants.
			val raw = psnId.toLongOrNull()
			if(raw != null && psnId.all { it.isDigit() } && psnId.length >= 6)
			{
				val bytes = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(raw).array()
				psnId = Base64.encodeToString(bytes, Base64.NO_WRAP)
				binding.psnIdEditText.setText(psnId)
				Toast.makeText(this, R.string.regist_raw_id_converted, Toast.LENGTH_SHORT).show()
			}
		}
		val psnOnlineId: String? = if(ps4Version == RegistViewModel.ConsoleVersion.PS4_LT_7) psnId else null
		val psnAccountId: ByteArray? =
			if(ps4Version != RegistViewModel.ConsoleVersion.PS4_LT_7)
				try { Base64.decode(psnId, Base64.DEFAULT) } catch(e: IllegalArgumentException) { null }
			else
				null
		val psnIdValid = when(ps4Version)
		{
			RegistViewModel.ConsoleVersion.PS4_LT_7 -> psnOnlineId?.isNotEmpty() ?: false
			else -> psnAccountId != null && psnAccountId.size == RegistInfo.ACCOUNT_ID_SIZE
		}


		val pin = binding.pinEditText.text.toString()
		val pinValid = pin.length == PIN_LENGTH

		binding.hostEditText.error = if(!hostValid) getString(R.string.entered_host_invalid) else null
		binding.psnIdEditText.error =
			if(!psnIdValid)
				getString(when(ps4Version)
				{
					RegistViewModel.ConsoleVersion.PS4_LT_7 -> R.string.regist_psn_online_id_invalid
					else -> R.string.regist_psn_account_id_invalid
				})
			else
				null
		binding.pinEditText.error = if(!pinValid) getString(R.string.regist_pin_invalid, PIN_LENGTH) else null

		if(!hostValid || !psnIdValid || !pinValid)
			return

		val target = when(ps4Version)
		{
			RegistViewModel.ConsoleVersion.PS5 -> Target.PS5_1
			RegistViewModel.ConsoleVersion.PS4_GE_8 -> Target.PS4_10
			RegistViewModel.ConsoleVersion.PS4_GE_7 -> Target.PS4_9
			RegistViewModel.ConsoleVersion.PS4_LT_7 -> Target.PS4_8
		}

		val registInfo = RegistInfo(target, host, broadcast, psnOnlineId, psnAccountId, pin.toInt())

		Intent(this, RegistExecuteActivity::class.java).also {
			it.putExtra(RegistExecuteActivity.EXTRA_REGIST_INFO, registInfo)
			if(intent.hasExtra(EXTRA_ASSIGN_MANUAL_HOST_ID))
				it.putExtra(RegistExecuteActivity.EXTRA_ASSIGN_MANUAL_HOST_ID, intent.getLongExtra(EXTRA_ASSIGN_MANUAL_HOST_ID, 0L))
			if(intent.getBooleanExtra(EXTRA_ADD_USER, false))
				it.putExtra(RegistExecuteActivity.EXTRA_ADD_USER, true)
			startActivityForResult(it, REQUEST_REGIST)
		}
	}

	override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?)
	{
		super.onActivityResult(requestCode, resultCode, data)
		if(requestCode == REQUEST_REGIST && resultCode == RESULT_OK)
			finish()
		if(requestCode == REQUEST_PSN_LOGIN && resultCode == RESULT_OK)
		{
			val accountId = Preferences(this).psnAccountId
			if(accountId.isEmpty())
				Toast.makeText(this, R.string.regist_obtain_account_id_failed, Toast.LENGTH_LONG).show()
			else
			{
				binding.psnIdEditText.setText(accountId)
				binding.psnIdEditText.error = null
			}
		}
		if(requestCode == REQUEST_OTHER_ACCOUNT && resultCode == RESULT_OK)
		{
			data?.getStringExtra(PsnLoginActivity.EXTRA_ACCOUNT_ID)?.let {
				binding.psnIdEditText.setText(it)
				binding.psnIdEditText.error = null
			}
		}
	}
}