package com.nfcalarmclock.settings

import android.os.Bundle
import android.text.InputType
import android.view.View
import androidx.annotation.OptIn
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.findNavController
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.options.NacAlarmOptionsDialog
import com.nfcalarmclock.alarm.options.dismissoptions.NacDismissOptionsDialog
import com.nfcalarmclock.alarm.options.name.NacNameDialog
import com.nfcalarmclock.alarm.options.sinric.NacSinricService
import com.nfcalarmclock.alarm.options.snoozeoptions.NacSnoozeOptionsDialog
import com.nfcalarmclock.card.NacCardPreference
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.nfc.NacNfcTagViewModel
import com.nfcalarmclock.system.addMediaInfo
import com.nfcalarmclock.system.daysToValue
import com.nfcalarmclock.system.getDeviceProtectedStorageContext
import com.nfcalarmclock.system.getMediaArtist
import com.nfcalarmclock.system.getMediaPath
import com.nfcalarmclock.system.getMediaTitle
import com.nfcalarmclock.system.getMediaType
import com.nfcalarmclock.system.getRecursivelyPlayMedia
import com.nfcalarmclock.system.getShuffleMedia
import com.nfcalarmclock.system.media.buildLocalMediaPath
import com.nfcalarmclock.view.toast
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * General settings fragment.
 */
@AndroidEntryPoint
class NacGeneralSettingFragment
	: NacBaseSettingFragment()
{

	/**
	 * Settings navigation controller.
	 */
	val navController by lazy {
		(requireActivity().supportFragmentManager.findFragmentById(R.id.settings_media_content) as NavHostFragment).navController
	}

	/**
	 * NFC tag view model.
	 */
	private val nfcTagViewModel: NacNfcTagViewModel by viewModels()

	/**
	 * Called when the preference is created.
	 */
	override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?)
	{
		NacLog.i("Creating general settings screen")

		// Get the device protected storage context, if available
		val deviceContext = getDeviceProtectedStorageContext(requireContext())

		// Set device protected storage as the storage location to use
		preferenceManager.setStorageDeviceProtected()

		// Inflate the XML file and add the hierarchy to the current preference
		addPreferencesFromResource(R.xml.general_preferences)

		// Set the default values on this preference that are in the "android:defaultValue"
		// attribute
		PreferenceManager.setDefaultValues(deviceContext, R.xml.general_preferences,  false)

		// Setup the preferences
		setupDefaultAlarmCard()
		setupSinric()
	}

	/**
	 * Called after the view is created.
	 */
	override fun onViewCreated(view: View, savedInstanceState: Bundle?)
	{
		// Super
		super.onViewCreated(view, savedInstanceState)

		// Set the observer for the media picker
		findNavController().currentBackStackEntry
			?.savedStateHandle
			?.getLiveData<Bundle>("YOYOYO")
			?.observe(viewLifecycleOwner) { result ->

				NacLog.i("Saving shared preference media info")

				// Get the preference
				val context = requireContext()
				val key = getString(R.string.key_default_alarm_card)
				val pref = findPreference<NacCardPreference>(key)!!

				// Save the media info for this preference
				sharedPreferences!!.mediaPath = result.getMediaPath()
				sharedPreferences!!.mediaArtist = result.getMediaArtist()
				sharedPreferences!!.mediaTitle = result.getMediaTitle()
				sharedPreferences!!.mediaType	= result.getMediaType()
				sharedPreferences!!.localMediaPath = buildLocalMediaPath(
					context,
					sharedPreferences!!.mediaArtist,
					sharedPreferences!!.mediaTitle,
					sharedPreferences!!.mediaType)
				sharedPreferences!!.shouldShuffleMedia = result.getShuffleMedia()
				sharedPreferences!!.recursivelyPlayMedia = result.getRecursivelyPlayMedia()

				// Card is initialized
				if (pref.isCardInitialized())
				{
					// Update the card
					pref.card.alarm!!.mediaPath = sharedPreferences!!.mediaPath
					pref.card.alarm!!.mediaArtist = sharedPreferences!!.mediaArtist
					pref.card.alarm!!.mediaTitle = sharedPreferences!!.mediaTitle
					pref.card.alarm!!.mediaType = sharedPreferences!!.mediaType
					pref.card.setMediaButton()
				}
				// Card has not been initialized so setting any properties would fail
				else
				{
					// Update the card once the card is bound
					pref.onCardViewHolderBoundListener = NacCardPreference.OnCardViewHolderBoundListener {
						pref.card.alarm!!.mediaPath = sharedPreferences!!.mediaPath
						pref.card.alarm!!.mediaArtist = sharedPreferences!!.mediaArtist
						pref.card.alarm!!.mediaTitle = sharedPreferences!!.mediaTitle
						pref.card.alarm!!.mediaType = sharedPreferences!!.mediaType
						pref.card.setMediaButton()
					}
				}

			}
	}

	/**
	 * Setup the Sinric Pro keys and the test.
	 */
	private fun setupSinric()
	{
		val notSet = getString(R.string.label_sinric_not_set)

		// App Key and Device ID: show the value
		listOf(R.string.key_sinric_app_key, R.string.key_sinric_device_id).forEach { keyId ->

			findPreference<EditTextPreference>(getString(keyId))?.apply {
				summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
					p.text?.trim()?.ifEmpty { null } ?: notSet
				}
				setOnBindEditTextListener { it.isSingleLine = true }
			}

		}

		// App Secret: never show it, only whether it is set
		findPreference<EditTextPreference>(getString(R.string.key_sinric_app_secret))?.apply {
			summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
				if (p.text.isNullOrBlank()) notSet else getString(R.string.label_sinric_set)
			}
			setOnBindEditTextListener {
				it.isSingleLine = true
				it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
			}
		}

		// Test: on, then off, now. Runs in the service, so leaving the screen or
		// locking the phone does not stop it
		findPreference<Preference>(getString(R.string.key_sinric_test))?.setOnPreferenceClickListener {

			val context = requireContext().applicationContext

			NacSinricService.startTest(context)
			toast(context, R.string.message_sinric_testing)
			true
		}
	}

	/**
	 * Setup the default alarm card.
	 *
	 * Note: Only actions that open up a dialog are here, otherwise, the simple stuff is
	 *       handled in NacCardPreference
	 */
	@OptIn(UnstableApi::class)
	private fun setupDefaultAlarmCard()
	{
		// Get the preference
		val key = getString(R.string.key_default_alarm_card)
		val pref = findPreference<NacCardPreference>(key)!!

		// Set the list of NFC tags
		lifecycleScope.launch {
			pref.allNfcTags = nfcTagViewModel.getAllNfcTags()
		}

		// Media
		pref.onCardMediaClickedListener = NacCardPreference.OnCardMediaClickedListener { alarm ->

			// Create a bundle with the media info
			val mediaBundle = Bundle()
				.addMediaInfo(
					alarm.mediaPath,
					alarm.mediaArtist,
					alarm.mediaTitle,
					alarm.mediaType,
					alarm.shouldShuffleMedia,
					alarm.shouldRecursivelyPlayMedia)

			// Navigate to the media picker
			findNavController().navigate(R.id.action_nacGeneralSettingFragment_to_nacAlarmMainMediaPickerFragment2, mediaBundle)

		}

		// Name
		pref.onCardNameClickedListener = NacCardPreference.OnCardNameClickedListener { alarm ->

			NacLog.i("Showing shared preference name dialog")

			// Show the name dialog
			NacNameDialog.create(
				alarm.name,
				onNameEnteredListener = {

					NacLog.i("Saving default alarm name")

					// Save the name
					sharedPreferences!!.name = it

					// Refresh the views
					pref.card.refreshNameViews()

				})
				.show(childFragmentManager, NacNameDialog.TAG)

		}

		// Dismiss options
		pref.onCardDismissOptionsClickedListener = NacCardPreference.OnCardDismissOptionsClickedListener { alarm ->

			NacLog.i("Showing shared preference dismiss options dialog")

			// Show the dismiss options dialog
			NacDismissOptionsDialog.create(
				alarm,
				onSaveAlarmListener = { a ->

					NacLog.i("Saving default alarm dismiss options")

					// Save the changes
					sharedPreferences!!.shouldAutoDismiss = a.shouldAutoDismiss
					sharedPreferences!!.autoDismissTime = a.autoDismissTime
					sharedPreferences!!.canDismissEarly = a.canDismissEarly
					sharedPreferences!!.shouldShowDismissEarlyNotification = a.shouldShowDismissEarlyNotification
					sharedPreferences!!.dismissEarlyTime = a.dismissEarlyTime
					sharedPreferences!!.shouldDeleteAfterDismissed = a.shouldDeleteAfterDismissed

				})
				.show(childFragmentManager, NacDismissOptionsDialog.TAG)

		}

		// Snooze options
		pref.onCardSnoozeOptionsClickedListener = NacCardPreference.OnCardSnoozeOptionsClickedListener { alarm ->

			NacLog.i("Showing shared preference snooze options dialog")

			// Show the snooze options dialog
			NacSnoozeOptionsDialog.create(
				alarm,
				onSaveAlarmListener = { a ->

					NacLog.i("Saving default alarm snooze options")

					// Save the changes
					sharedPreferences!!.shouldAutoSnooze = a.shouldAutoSnooze
					sharedPreferences!!.autoSnoozeTime = a.autoSnoozeTime
					sharedPreferences!!.maxSnooze = a.maxSnooze
					sharedPreferences!!.snoozeDuration = a.snoozeDuration
					sharedPreferences!!.shouldEasySnooze = a.shouldEasySnooze

				})
				.show(childFragmentManager, NacSnoozeOptionsDialog.TAG)

		}

		// TODO: Repeat, vibrate, NFC, and flashlight long click listener

		// Alarm options
		pref.onCardAlarmOptionsClickedListener = NacCardPreference.OnCardAlarmOptionsClickedListener { alarm ->

			NacLog.i("Showing shared preference alarm options dialog")

			// Show the alarm options dialog
			NacAlarmOptionsDialog.navigate(navController, alarm)
				?.observe(this) { a ->

					// Check which destination this alarm update came from
					when (navController.currentDestination?.id)
					{

						// Repeat
						R.id.nacRepeatOptionsDialog -> {
							NacLog.i("Saving default alarm repeat options")
							sharedPreferences!!.shouldRepeat = true
							sharedPreferences!!.repeatFrequency = a.repeatFrequency
							sharedPreferences!!.repeatFrequencyUnits = a.repeatFrequencyUnits
							sharedPreferences!!.repeatFrequencyDaysToRunBeforeStarting = a.repeatFrequencyDaysToRunBeforeStarting.daysToValue()
							sharedPreferences!!.repeatFrequencyExcludeStartDateTime = a.excludeStartDateTime
							sharedPreferences!!.repeatFrequencyExcludeEndDateTime = a.excludeEndDateTime

							// Weekly frequency unit
							if (a.repeatFrequencyUnits == 4)
							{
								// Days are empty
								if (a.days.isEmpty())
								{
									sharedPreferences!!.days = a.days.daysToValue()
								}
							}
							// Every other frequency unit
							else
							{
								sharedPreferences!!.days = a.days.daysToValue()
							}
						}

						// Vibrate
						R.id.nacVibrateOptionsDialog -> {
							NacLog.i("Saving default alarm vibrate options")
							sharedPreferences!!.vibrateDuration = a.vibrateDuration
							sharedPreferences!!.vibrateWaitTime = a.vibrateWaitTime
							sharedPreferences!!.shouldVibratePattern = a.shouldVibratePattern
							sharedPreferences!!.vibrateRepeatPattern = a.vibrateRepeatPattern
							sharedPreferences!!.vibrateWaitTimeAfterPattern = a.vibrateWaitTimeAfterPattern
						}

						// NFC
						R.id.nacScanNfcTagDialog -> {
							NacLog.i("Saving default alarm NFC options")
							sharedPreferences!!.nfcTagId = a.nfcTagId
							sharedPreferences!!.shouldUseNfcTagDismissOrder = a.shouldUseNfcTagDismissOrder
							sharedPreferences!!.nfcTagDismissOrder = a.nfcTagDismissOrder
						}

						// Flashlight
						R.id.nacFlashlightOptionsDialog -> {
							NacLog.i("Saving default alarm flashlight options")
							sharedPreferences!!.flashlightStrengthLevel = a.flashlightStrengthLevel
							sharedPreferences!!.shouldBlinkFlashlight = a.shouldBlinkFlashlight
							sharedPreferences!!.flashlightOnDuration = a.flashlightOnDuration
							sharedPreferences!!.flashlightOffDuration = a.flashlightOffDuration
						}

						// Audio source
						R.id.nacAudioSourceDialog -> {
							NacLog.i("Saving default alarm audio source options")
							sharedPreferences!!.audioSource = a.audioSource
							sharedPreferences!!.shouldPlayAudioThroughSpeakersAndBluetooth = a.shouldPlayAudioThroughSpeakersAndBluetooth
						}

						// Text-to-speech
						R.id.nacTextToSpeechDialog -> {
							NacLog.i("Saving default alarm TTS options")
							sharedPreferences!!.shouldSayCurrentTime = a.shouldSayCurrentTime
							sharedPreferences!!.shouldSayAlarmName = a.shouldSayName
							sharedPreferences!!.ttsFrequency = a.ttsFrequency
							sharedPreferences!!.ttsVoice = a.ttsVoice
						}

						// Upcoming reminder
						R.id.nacUpcomingReminderDialog -> {
							NacLog.i("Saving default alarm reminder options")
							sharedPreferences!!.shouldShowReminder = a.shouldShowReminder
							sharedPreferences!!.timeToShowReminder = a.timeToShowReminder
							sharedPreferences!!.reminderFrequency = a.reminderFrequency
							sharedPreferences!!.shouldUseTtsForReminder = a.shouldUseTts && a.shouldUseTtsForReminder
						}

						// Sinric Pro
						R.id.nacSinricDialog -> {
							NacLog.i("Saving default alarm Sinric Pro options")
							sharedPreferences!!.shouldUseSinric = a.shouldUseSinric
							sharedPreferences!!.timeToRunSinric = a.timeToRunSinric
						}

						// Volume
						R.id.nacVolumeOptionsDialog -> {
							NacLog.i("Saving default alarm volume options")
							sharedPreferences!!.shouldGraduallyIncreaseVolume = a.shouldGraduallyIncreaseVolume
							sharedPreferences!!.graduallyIncreaseVolumeWaitTime = a.graduallyIncreaseVolumeWaitTime
							sharedPreferences!!.shouldRestrictVolume = a.shouldRestrictVolume
						}

						// Unknown
						else -> {}

					}

				}

		}
	}

}
