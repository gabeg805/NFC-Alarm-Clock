package com.nfcalarmclock.alarm

import android.annotation.SuppressLint
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.provider.AlarmClock
import android.view.LayoutInflater
import android.view.MenuInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.core.view.MenuCompat
import androidx.core.view.get
import androidx.core.view.isNotEmpty
import androidx.core.view.size
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.OnScrollListener
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.snackbar.BaseTransientBottomBar
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textview.MaterialTextView
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmService.Companion.dismissAlarmService
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmService.Companion.startAlarmService
import com.nfcalarmclock.alarm.card.NacAlarmCardAdapter
import com.nfcalarmclock.alarm.options.googlehome.NacGoogleHomeDialog
import com.nfcalarmclock.alarm.card.NacAlarmCardAdapterLiveData
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardAlarmOptionsClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardCollapsedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardDaysChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardDismissClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardDismissEarlyClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardDismissOptionsClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardExpandedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardMediaClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardNameClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardSnoozeOptionsClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardSwitchChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardTimeClickedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardUpdatedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardUseFlashlightChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardUseNfcChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardUseRepeatChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardUseVibrateChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardHolder.OnCardVolumeChangedListener
import com.nfcalarmclock.alarm.card.NacAlarmCardTouchHelper
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.alarm.db.NacNextAlarm
import com.nfcalarmclock.alarm.options.NacAlarmOptionsDialog
import com.nfcalarmclock.alarm.options.dateandtime.NacDateAndTimePickerDialog
import com.nfcalarmclock.alarm.options.dismissoptions.NacDismissEarlyService
import com.nfcalarmclock.alarm.options.dismissoptions.NacDismissOptionsDialog
import com.nfcalarmclock.alarm.options.name.NacNameDialog
import com.nfcalarmclock.alarm.options.snoozeoptions.NacSnoozeOptionsDialog
import com.nfcalarmclock.alarm.options.upcomingreminder.NacUpcomingReminderService
import com.nfcalarmclock.card.NacBaseCardAdapter
import com.nfcalarmclock.card.NacBaseCardTouchHelperCallback
import com.nfcalarmclock.card.NacCardLayoutManager
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.main.NacMainActivity
import com.nfcalarmclock.nfc.NacNfcTagViewModel
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.statistics.NacAlarmStatisticViewModel
import com.nfcalarmclock.system.NacBundle.BUNDLE_INTENT_ACTION
import com.nfcalarmclock.system.NacCalendar
import com.nfcalarmclock.system.NacCalendar.getNextAlarmDay
import com.nfcalarmclock.system.createTimeTickReceiver
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.permission.postnotifications.NacPostNotificationsPermission
import com.nfcalarmclock.system.registerMyReceiver
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.system.toBundle
import com.nfcalarmclock.system.unregisterMyReceiver
import com.nfcalarmclock.view.performHapticFeedback
import com.nfcalarmclock.view.quickToast
import com.nfcalarmclock.view.showSnackbar
import com.nfcalarmclock.widget.refreshAllWidgets
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Show all alarms.
 */
@UnstableApi
@AndroidEntryPoint
class NacShowAlarmsFragment
	: Fragment()
{

	/**
	 * Navigation controller.
	 */
	private val navController by lazy {
		(childFragmentManager.findFragmentById(R.id.options_content) as NavHostFragment).navController
	}

	/**
	 * Alarm view model.
	 */
	private val alarmViewModel: NacAlarmViewModel by viewModels()

	/**
	 * Statistic view model.
	 */
	private val statisticViewModel: NacAlarmStatisticViewModel by viewModels()

	/**
	 * NFC tag view model.
	 */
	private val nfcTagViewModel: NacNfcTagViewModel by viewModels()

	/**
	 * Shared preferences.
	 */
	private lateinit var sharedPreferences: NacSharedPreferences

	/**
	 * Floating action button to add new alarms.
	 */
	private lateinit var floatingActionButton: FloatingActionButton

	/**
	 * Bottom navigation.
	 */
	private lateinit var bottomNavigation: BottomNavigationView

	/**
	 * Next alarm text view.
	 */
	private lateinit var nextAlarmTextView: MaterialTextView

	/**
	 * Recycler view containing the alarm cards.
	 */
	private lateinit var recyclerView: RecyclerView

	/**
	 * Alarm card adapter.
	 */
	private lateinit var alarmCardAdapter: NacAlarmCardAdapter

	/**
	 * Mutable live data for the alarm card that can be modified and sorted, or
	 * not sorted, depending on the circumstance.
	 *
	 * Live data from the view model cannot be sorted, hence the need for this.
	 */
	private lateinit var alarmCardAdapterLiveData: NacAlarmCardAdapterLiveData

	/**
	 * Alarm card touch helper.
	 */
	private lateinit var alarmCardTouchHelper: NacAlarmCardTouchHelper

	/**
	 * The IDs of alarms that were recently added.
	 */
	private var recentlyAddedAlarmIds: MutableList<Long> = ArrayList()

	/**
	 * The IDs of alarms that were recently updated.
	 */
	private var recentlyUpdatedAlarmIds: MutableList<Long> = ArrayList()

	/**
	 * The IDs of two alarms. The first is the alarm that was copied, and the second is
	 * the alarm that resulted from the copy.
	 */
	private var recentlyCopiedAlarmIds: Pair<Long, Long>? = null

	/**
	 * Handler to refresh next alarm message.
	 */
	private lateinit var nextAlarmMessageHandler: Handler

	/**
	 * The current snackbar being used.
	 */
	private var currentSnackbar: Snackbar? = null

	/**
	 * New alarm card to show.
	 */
	private var newAlarmCardToShow: NacAlarmCardHolder? = null

	/**
	 * Check if the user has created the maximum number of alarms.
	 */
	private val hasCreatedMaxAlarms: Boolean
		get()
		{
			// Get the current and max counts
			val currentSize = alarmCardAdapter.itemCount
			val maxAlarms = resources.getInteger(R.integer.max_alarms)

			// Check the size
			return (currentSize+1 > maxAlarms)
		}

	/**
	 * Receiver for the time tick intent. This is called when the time increments
	 * every minute.
	 */
	private val timeTickReceiver = createTimeTickReceiver { _, _ ->

		// Set the message for when the next alarm will be run
		setNextAlarmMessage()

		// Refresh alarms that will run soon
		refreshAlarmsThatWillAlarmSoon()

	}

	/**
	 * Add an alarm to the database.
	 *
	 * @param alarm An alarm.
	 * @param onInsertListener Listener to call after the alarm is inserted and has an ID.
	 */
	private fun addAlarm(
		alarm: NacAlarm,
		messageId: Int? = null,
		onInsertListener: () -> Unit = {})
	{
		lifecycleScope.launch {

			// Insert alarm
			alarmViewModel.insert(alarm) {

				// Save the statistics
				statisticViewModel.insertCreated()

				// Schedule the alarm
				NacScheduler.update(requireContext(), alarm)

				// Show the snackbar
				if (messageId != null)
				{
					val message = getString(messageId)
					val action = getString(R.string.action_undo)

					currentSnackbar = showSnackbar(
						currentSnackbar, bottomNavigation, floatingActionButton,
						message, action, sharedPreferences.themeColor,
						onClickListener = {
							// Undo the insert. This will delete the alarm
							deleteAlarm(alarm)
						})
				}

				// Call the listener
				onInsertListener()

			}

		}
	}

	/**
	 * Add an alarm that was created from the SET_ALARM intent.
	 */
	private fun addAlarmFromSetAlarmIntent()
	{
		// Get the alarm from the intent
		arguments?.getAlarm()?.let { alarm ->

			NacLog.i("Adding alarm from set alarm intent")

			// Add the alarm
			addAlarm(alarm) {
				recentlyAddedAlarmIds.add(alarm.id)
			}

		}

	}

	/**
	 * Setup the app version if it is not already setup.
	 */
	/**
	 * Add the first alarm, when the app is first run.
	 */
	private fun addFirstAlarm()
	{
		// Create the alarm
		val alarm = NacAlarm.build(sharedPreferences)

		alarm.id = 0
		alarm.hour = 8
		alarm.minute = 0
		alarm.name = getString(R.string.example_name)

		// Add the alarm
		addAlarm(alarm)
	}

	/**
	 * Copy an alarm and add it to the database.
	 *
	 * @param alarm An alarm.
	 */
	private fun copyAlarm(alarm: NacAlarm)
	{
		NacLog.i("Copying alarm")

		// Create a copy of the alarm
		val copiedAlarm = alarm.copy()

		// Add the copied alarm. When it is added, it will be interacted with but most
		// likely will not be scrolled as it is probably already on screen. This is
		// because the index of the copied alarm is right after the original alarm
		addAlarm(copiedAlarm, R.string.message_alarm_copy) {
			recentlyAddedAlarmIds.add(copiedAlarm.id)
			recentlyCopiedAlarmIds = Pair(alarm.id, copiedAlarm.id)
		}
	}

	/**
	 * Delete an alarm from the database.
	 *
	 * @param alarm An alarm.
	 */
	private fun deleteAlarm(alarm: NacAlarm)
	{
		NacLog.i("Deleting alarm")

		// Get the local media path
		val localMediaPath = alarm.localMediaPath

		// Delete the alarm, save the stats, and cancel the alarm
		alarmViewModel.delete(alarm)
		statisticViewModel.insertDeleted(alarm)
		NacScheduler.cancel(requireContext(), alarm)

		// Remove the alarm id in the recently added list. If it is not present, this
		// will not do anything
		recentlyAddedAlarmIds.remove(alarm.id)

		// Show the snackbar
		val message = getString(R.string.message_alarm_delete)
		val action = getString(R.string.action_undo)

		currentSnackbar = showSnackbar(
			currentSnackbar, bottomNavigation, floatingActionButton,
			message, action, sharedPreferences.themeColor,
			onClickListener = {
				// Undo the delete. This will restore the alarm
				restoreAlarm(alarm)
			},
			onDismissListener = { event ->

				// Snackbar was not dismissed via timeout
				if (event != BaseTransientBottomBar.BaseCallback.DISMISS_EVENT_TIMEOUT)
				{
					return@showSnackbar
				}

				// Cleanup media file
				lifecycleScope.launch {
					(activity as NacMainActivity?)?.cleanupMediaFileAfterDelete(
						localMediaPath, alarmViewModel.getAllAlarms())
				}

			})
	}

	/**
	 * Dismiss an alarm early that was sent the intent action to do so.
	 */
	private fun dismissAlarmEarlyFromIntent()
	{
		// Get the alarm from the intent
		arguments?.getAlarm()?.let { alarm ->

			NacLog.i("Dismissing alarm early from intent")

			// Dismiss the alarm early and update it
			alarm.dismissEarly()
			updateAlarm(alarm)

			// Clear any notifications
			val context = requireContext()

			NacDismissEarlyService.stopService(context, alarm)
			NacUpcomingReminderService.stopService(context, alarm)

		}
	}

	/**
	 * Get the alarm card at the given index.
	 *
	 * @return The alarm card at the given index.
	 */
	private fun getAlarmCardAt(index: Int): NacAlarmCardHolder?
	{
		return recyclerView.findViewHolderForAdapterPosition(index) as NacAlarmCardHolder?
	}

	/**
	 * Measure a card.
	 */
	private fun measureCard(card: NacAlarmCardHolder)
	{
		NacLog.i("Measuring alarm card")

		// Array that will store the heights
		val heights = IntArray(3)

		// Measure the card
		card.measureCard(heights)

		// Setup the shared preferences with those heights
		sharedPreferences.cardHeightCollapsed = heights[0]
		sharedPreferences.cardHeightCollapsedDismiss = heights[1]
		sharedPreferences.cardHeightExpanded = heights[2]
		sharedPreferences.cardIsMeasured = true
	}

	/**
	 * Create the root view.
	 */
	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?
	): View?
	{
		NacLog.i("Creating show alarms fragment")
		return inflater.inflate(R.layout.frg_show_alarms, container, false)
	}

	/**
	 * Fragment is paused.
	 */
	override fun onPause()
	{
		// Super
		super.onPause()

		NacLog.i("Pausing show alarms fragment")

		// Save scroll position of recyclerview and sort order of alarms
		alarmViewModel.recyclerViewState = recyclerView.layoutManager?.onSaveInstanceState()
		alarmViewModel.sortOrderedAlarmIds = alarmCardAdapter.currentList.map { it.id }

		// Clear the alarm options dialogs. Keep them while the Google account flow
		// is open on top, or its result would be lost
		if (!NacGoogleHomeDialog.isLinking)
		{
			var i = 0
			while (navController.popBackStack() && i < 3)
			{
				i++
			}
		}

		// Dismiss the snackbar
		currentSnackbar?.dismiss()

		// Cleanup
		unregisterMyReceiver(requireContext(), timeTickReceiver)
		nextAlarmMessageHandler.removeCallbacksAndMessages(null)
	}

	/**
	 * Fragment is resumed.
	 */
	@SuppressLint("UnsafeIntentLaunch")
	@OptIn(UnstableApi::class)
	override fun onResume()
	{
		// Super
		super.onResume()

		NacLog.i("Resuming show alarms fragment")

		// Get the intent action and alarm from the fragment arguments bundle. These
		// could be null, but if an action occurred, they will not be
		val action = arguments?.getString(BUNDLE_INTENT_ACTION)

		when (action)
		{
			// Alarm should be dismissed early
			ACTION_DISMISS_ALARM_EARLY -> dismissAlarmEarlyFromIntent()

			// Add alarm that was created from the SET_ALARM intent
			AlarmClock.ACTION_SET_ALARM -> addAlarmFromSetAlarmIntent()
		}

		// Clear the action from the back stack entry
		arguments?.remove(BUNDLE_INTENT_ACTION)

		// Restore the recyclerview state
		restoreRecyclerViewState()

		// Set the next alarm message
		setNextAlarmMessage()

		// Register the time tick receiver
		registerMyReceiver(requireContext(), timeTickReceiver, IntentFilter(Intent.ACTION_TIME_TICK))
	}

	/**
	 * Fragment is stopped.
	 */
	override fun onStart()
	{
		// Super
		super.onStart()

		NacLog.i("Starting show alarms fragment")
	}

	/**
	 * Fragment is stopped.
	 */
	override fun onStop()
	{
		// Super
		super.onStop()

		NacLog.i("Stopping show alarms fragment")
	}

	/**
	 * Root view is created.
	 */
	override fun onViewCreated(view: View, savedInstanceState: Bundle?)
	{
		// Setup
		super.onViewCreated(view, savedInstanceState)

		// Set member variables
		val context = requireContext()
		sharedPreferences = NacSharedPreferences(context)
		nextAlarmTextView = view.findViewById(R.id.tv_next_alarm)
		floatingActionButton = requireActivity().findViewById(R.id.floating_action_button)
		bottomNavigation = requireActivity().findViewById(R.id.bottom_navigation)
		recyclerView = view.findViewById(R.id.rv_alarm_list)
		alarmCardAdapter = NacAlarmCardAdapter()
		alarmCardAdapterLiveData = NacAlarmCardAdapterLiveData()
		nextAlarmMessageHandler = Handler(context.mainLooper)
		alarmCardTouchHelper = NacAlarmCardTouchHelper(object: NacBaseCardTouchHelperCallback.OnCardSwipedListener<NacAlarm> {

			override fun onCopySwipe(item: NacAlarm, index: Int)
			{
				// Get the alarm card
				val card = getAlarmCardAt(index)

				// Haptic feedback so that the user knows the action was received
				card?.root?.performHapticFeedback()

				// Reset the view on the alarm that was swiped
				alarmCardAdapter.notifyItemChanged(index)

				// Check if the max number of alarms was created
				if (hasCreatedMaxAlarms)
				{
					// Show toast that the max number of alarms were created
					quickToast(requireContext(), R.string.error_message_max_alarms)
					return
				}

				// Copy the alarm
				copyAlarm(item)
			}

			override fun onDeleteSwipe(item: NacAlarm, index: Int)
			{
				// Get the alarm card
				val card = getAlarmCardAt(index)

				// Haptic feedback so that the user knows the action was received
				card?.root?.performHapticFeedback()

				// Delete the alarm
				deleteAlarm(item)
			}

		})

		// Setup
		setupLiveDataObservers()
		setupAlarmCardAdapter()
		setupRecyclerView()
		setupFloatingActionButton()

		//lifecycleScope.launch {

		//	//nfcTagViewModel.getAllNfcTags().forEach {
		//	//	nfcTagViewModel.delete(it)
		//	//}

		//	//val tempTag = NacNfcTag("Hello", "102983kjshlak")
		//	//nfcTagViewModel.insert(tempTag)

		//	//val dummy = listOf(NacNfcTag("", "1982jh1g23k"), tempTag, NacNfcTag("", "skjdfh1234"))
		//	//val alarm = alarmViewModel.getAllAlarms().firstOrNull()
		//	//alarm?.setNfcTagIds(dummy)

		//	//if (alarm != null)
		//	//{
		//	//	alarmViewModel.update(alarm)
		//	//}

		//	//nfcTagViewModel.insert(NacNfcTag("Hello", "102983kjshlak"))
		//	//nfcTagViewModel.insert(NacNfcTag("There", "oi12khj12"))
		//	//nfcTagViewModel.insert(NacNfcTag("Sup", "1209jkhlh0"))

		//}
	}

	/**
	 * Refresh alarm cards that are showing the extra view when they should/shouldn't.
	 */
	private fun refreshAlarmCardsShowingExtraView()
	{
		// Look for any alarm cards that need to be refreshed
		for (i in 0 until alarmCardAdapter.itemCount)
		{
			// Get the alarm card
			val card = getAlarmCardAt(i)

			// Alarm card needs to be refreshed
			if ((card != null) && card.shouldRefreshExtraView())
			{
				alarmCardAdapter.notifyItemChanged(i)
			}
		}
	}

	/**
	 * Refresh alarms that will alarm soon.
	 */
	private fun refreshAlarmsThatWillAlarmSoon()
	{
		// Iterate over each alarm card in the adapter
		for (i in 0 until alarmCardAdapter.itemCount)
		{
			// Get the card and the alarm
			val card = getAlarmCardAt(i)
			val alarm = alarmCardAdapter.getItemAt(i)

			// Check if the alarm will alarm soon and the card needs to be updated
			if ((card != null)
				&& alarm.willAlarmSoon()
				&& card.shouldRefreshExtraView())
			{
				// Refresh the alarm
				alarmCardAdapter.notifyItemChanged(i)
			}
		}
	}

	/**
	 * Restore an alarm and add it back to the database.
	 *
	 * @param alarm An alarm.
	 */
	private fun restoreAlarm(alarm: NacAlarm)
	{
		NacLog.i("Restoring alarm")
		addAlarm(alarm, R.string.message_alarm_restore)
	}

	/**
	 * Restore the recyclerview saved state.
	 */
	private fun restoreRecyclerViewState()
	{
		if (alarmViewModel.recyclerViewState != null)
		{
			recyclerView.layoutManager?.onRestoreInstanceState(alarmViewModel.recyclerViewState)
			alarmViewModel.recyclerViewState = null
		}
	}

	/**
	 * Set the next alarm message in the text view.
	 */
	private fun setNextAlarmMessage(nextAlarm: NacNextAlarm? = null): NacNextAlarm?
	{
		// Cancel any post delayed runnables
		nextAlarmMessageHandler.removeCallbacksAndMessages(null)

		// Get the next alarm. Use the parameter when it is supplied, otherwise use the
		// alarm card adapter list
		val nextAlarm = nextAlarm
			?: NacCalendar.getNextAlarm(alarmCardAdapter.currentList)

		// Get the next alarm message
		val message = NacCalendar.Message.getNext(requireContext(),
			nextAlarm?.calendar, sharedPreferences.nextAlarmFormat)

		// Set the message in the text view
		nextAlarmTextView.text = message

		// Check if the next alarm message should be refreshed
		if (shouldRefreshNextAlarmMessage(nextAlarm))
		{
			// Set the message for when the next alarm will be run
			nextAlarmMessageHandler.postDelayed({
				setNextAlarmMessage(nextAlarm = nextAlarm.takeIf { nextAlarm!!.alarm.isEnabled })
			}, REFRESH_NEXT_ALARM_MESSAGE_PERIOD)
		}

		// Return the next alarm
		return nextAlarm
	}

	/**
	 * Setup the alarm card adapter.
	 */
	@OptIn(UnstableApi::class)
	private fun setupAlarmCardAdapter()
	{
		// Setup the listeners
		alarmCardAdapter.onViewHolderBoundListener = NacBaseCardAdapter.OnViewHolderBoundListener { card, index ->

			// Get the alarm
			val alarm = alarmCardAdapter.getItemAt(index)

			// Measure the card
			if (!sharedPreferences.cardIsMeasured)
			{
				measureCard(card)
			}

			// Check if the index is part of the expanded cards
			if (alarmViewModel.expandedAlarmIds.contains(alarm.id))
			{
				// Expand the card and change its color
				card.doExpandWithColor()
			}
			// Index is not part of the expanded cards, but the card is expanded. A card should
			// not be in this state, however, it has been seen to happen after a new install.
			//
			// Expand an alarm, click on the media button, select a ringtone, (maybe) change
			// some other component of an alarm such as an audio option, click on the card to
			// collapse it, and then copy the alarm. For some reason, the card will act as if
			// it is expanded
			//
			// Note: This could occur because by default, the alarm card shows all the widgets,
			//       which could explain why it thinks it is expanded.
			else if (card.isExpanded)
			{
				// Collapse the card
				card.doCollapseWithColor()
			}

			// Check if the alarm was recently added
			if (recentlyAddedAlarmIds.contains(alarm.id))
			{
				// Card is already visible so did not smooth scroll
				if (recyclerView.scrollState == RecyclerView.SCROLL_STATE_IDLE)
				{
					// Highlight the alarm card
					showNewAlarm(card, alarm)
				}
				// Currently smooth scrolling to card. Need to wait until scroll is
				// complete to show the new alarm card
				else
				{
					newAlarmCardToShow = card
				}

				// Remove the alarm from the recently added list
				recentlyAddedAlarmIds.remove(alarm.id)
			}

		}

		alarmCardAdapter.onViewHolderCreatedListener = NacBaseCardAdapter.OnViewHolderCreatedListener { card ->

			// Get the context
			val context = requireContext()

			// Collapsed listener
			card.onCardCollapsedListener = OnCardCollapsedListener { _, alarm ->

				// Remove the ID from the expanded list
				alarmViewModel.expandedAlarmIds.remove(alarm.id)

				// Sort the list when no cards are expanded
				if (alarmViewModel.expandedAlarmIds.isEmpty())
				{
					// TODO: This could be the cause of poor performance when there are a lot of alarms?
					alarmCardAdapterLiveData.sort()
				}

				// Highlight the alarm card if it was recently updated and then remove it
				// from the recently updated list
				if (recentlyUpdatedAlarmIds.contains(alarm.id))
				{
					card.highlight()
					recentlyUpdatedAlarmIds.remove(alarm.id)
				}

			}

			// Expanded listener. Add the ID to the expanded list
			card.onCardExpandedListener = OnCardExpandedListener { _, alarm ->
				alarmViewModel.expandedAlarmIds.add(alarm.id)
			}

			// Updated listener
			// setupDismissEarly
			// setupRepeatButtonLongPress
			// unskip/skipNextAlarm
			card.onCardUpdatedListener = OnCardUpdatedListener { _, alarm ->
				updateAllAlarmReferences(card, alarm)
			}

			// Time
			card.onCardTimeClickedListener = OnCardTimeClickedListener { _, alarm ->
				NacLog.i("Showing time dialog")
				showTimeDialog(card, alarm)
			}

			// Switch
			card.onCardSwitchChangedListener = OnCardSwitchChangedListener { _, alarm ->
				NacLog.i("Saving isEnabled=${alarm.isEnabled}")
				updateAllAlarmReferences(card, alarm)
			}

			// Dismiss
			card.onCardDismissClickedListener = OnCardDismissClickedListener { _, alarm ->

				// Alarm uses NFC
				if (alarm.shouldUseNfc)
				{
					// Start the alarm service
					NacLog.i("Starting active alarm service so user can dismiss alarm")
					startAlarmService(context, alarm)
				}
				// NFC not required to dismiss the alarm
				else
				{
					// Dismiss the alarm service
					NacLog.i("Dismissing active alarm service since NFC not required")
					dismissAlarmService(context, alarm)
				}

			}

			// Dismiss early
			card.onCardDismissEarlyClickedListener = OnCardDismissEarlyClickedListener { _, alarm ->
				NacLog.i("Dismissing alarm early")
				updateAllAlarmReferences(card, alarm)
			}

			// Days
			card.onCardDaysChangedListener = OnCardDaysChangedListener { _, alarm ->
				NacLog.i("Saving days=${alarm.days}")
				updateAllAlarmReferences(card, alarm)
			}

			// Repeat
			card.onCardUseRepeatChangedListener = OnCardUseRepeatChangedListener { _, alarm ->
				NacLog.i("Saving shouldRepeat=${alarm.shouldRepeat}")
				updateAlarm(alarm)
				alarm.toastRepeat(context)
			}

			// Vibrate
			card.onCardUseVibrateChangedListener = OnCardUseVibrateChangedListener { _, alarm ->
				NacLog.i("Saving shouldVibrate=${alarm.shouldVibrate}")
				updateAlarm(alarm)
				alarm.toastVibrate(context)
			}

			// NFC
			card.onCardUseNfcChangedListener = OnCardUseNfcChangedListener { _, alarm ->
				NacLog.i("Saving shouldUseNfc=${alarm.shouldUseNfc}")
				updateAlarm(alarm)

				lifecycleScope.launch {
					alarm.toastNfc(context, nfcTagViewModel.getAllNfcTags())
				}
			}

			// Flashlight
			card.onCardUseFlashlightChangedListener = OnCardUseFlashlightChangedListener { _, alarm ->
				NacLog.i("Saving shouldUseFlashlight=${alarm.shouldUseFlashlight}")
				updateAlarm(alarm)
				alarm.toastFlashlight(context)
			}

			// Media
			card.onCardMediaClickedListener = OnCardMediaClickedListener { _, alarm ->

				NacLog.i("Showing media picker")

				// Get the nav controller
				val navController = findNavController()

				// Ensure the current destination matches the nav map. This check is absurd,
				// but may be necessary if the user clicks the view really fast, or with two
				// fingers
				if (navController.currentDestination?.id == R.id.nacShowAlarmsFragment)
				{
					// Move to the card position that was just clicked, before navigating to the
					// media picker, that way, when onPause() is called and state is saved, it will
					// go back to this card easy
					recyclerView.layoutManager?.scrollToPosition(card.bindingAdapterPosition)

					// Navigate to the media picker
					navController.navigate(
						R.id.action_nacShowAlarmsFragment_to_nacAlarmMainMediaPickerFragment,
						alarm.toBundle()
					)
				}

			}

			// Volume
			card.onCardVolumeChangedListener = OnCardVolumeChangedListener { _, alarm ->
				NacLog.i("Saving volume=${alarm.volume}")
				updateAlarm(alarm)
			}

			// Name
			card.onCardNameClickedListener = OnCardNameClickedListener { _, alarm ->

				NacLog.i("Showing name dialog")

				// Show the dialog
				NacNameDialog.create(
					alarm.name,
					onNameEnteredListener = { name ->

						NacLog.i("Saving alarm name")

						// Reset the skip next alarm flag
						alarm.shouldSkipNextAlarm = false

						// Set the alarm name
						alarm.name = name

						// Refresh the views and update the alarm
						card.refreshNameViews()
						updateAlarm(alarm)

					})
					.show(parentFragmentManager, NacNameDialog.TAG)

			}

			// Dismiss options
			card.onCardDismissOptionsClickedListener = OnCardDismissOptionsClickedListener { _, alarm ->

				NacLog.i("Showing dismiss options")

				// Show the dialog
				NacDismissOptionsDialog.create(
					alarm,
					onSaveAlarmListener = {
						NacLog.i("Saving dismiss options")
						updateAlarm(it)
					})
					.show(parentFragmentManager, NacDismissOptionsDialog.TAG)

			}

			// Snooze options
			card.onCardSnoozeOptionsClickedListener = OnCardSnoozeOptionsClickedListener { _, alarm ->

				NacLog.i("Showing snooze options")

				// Show the dialog
				NacSnoozeOptionsDialog.create(
					alarm,
					onSaveAlarmListener = {
						NacLog.i("Saving snooze options")
						updateAlarm(it)
					})
					.show(parentFragmentManager, NacSnoozeOptionsDialog.TAG)

			}

			// Alarm options
			card.onCardAlarmOptionsClickedListener = OnCardAlarmOptionsClickedListener { _, alarm ->

				NacLog.i("Showing alarm options")

				// Show the dialog
				NacAlarmOptionsDialog.navigate(navController, alarm)
					?.observe(viewLifecycleOwner) { a ->

						NacLog.i("Saving alarm options")

						// Update all alarm references, since repeat options can just when
						// the alarm will run
						if (navController.currentDestination?.id == R.id.nacRepeatOptionsDialog)
						{
							updateAllAlarmReferences(card, alarm)
						}
						// Update only the alarm
						else
						{
							updateAlarm(a)
						}

						// Refresh the views
						card.refreshRepeatOptionViews()

					}

			}

			// Repeat, vibrate, NFC, and flashlight long click listener
			card.onCardButtonLongClickedListener = NacAlarmCardHolder.OnCardButtonLongClickedListener { _, alarm, destinationId ->

				NacLog.i("Long clicked on button. Navigating to: $destinationId")

				// Show the dialog
				NacAlarmOptionsDialog.quickNavigate(navController, destinationId, alarm)
					?.observe(viewLifecycleOwner) { a ->
						updateAlarm(a)
						card.refreshRepeatOptionViews()
					}

			}

			// Context menu for a card listener
			card.setOnCreateContextMenuListener { menu, _, _ ->

				// Check if it has already been created. Saw double the menu items one
				// time, but cannot seem to replicate it. Adding a check just to avoid
				// this happening in production
				if (menu.isNotEmpty())
				{
					return@setOnCreateContextMenuListener
				}

				// Inflate the context menu
				val menuInflater = MenuInflater(context)
				menuInflater.inflate(R.menu.menu_card, menu)

				// Show group dividers
				MenuCompat.setGroupDividerEnabled(menu, true)

				// Get the alarm for this card holder
				val alarm = card.alarm!!

				// Iterate over each menu item
				for (i in 0 until menu.size)
				{
					// Get the menu item
					val item = menu[i]

					// Check the ID of the menu item
					when (item.itemId)
					{
						// Show next alarm
						R.id.menu_show_next_alarm ->
						{
							// Show the next time the alarm will run
							item.setOnMenuItemClickListener { _ ->
								NacLog.i("Showing next alarm")
								showAlarmSnackbar(alarm)
								true
							}
						}

						// Show NFC tag
						R.id.menu_show_nfc_tag_id ->
						{
							// Set the visibility of this item based on if NFC is being
							// used for the alarm
							item.isVisible = alarm.shouldUseNfc

							// Show the NFC tag for the current alarm
							item.setOnMenuItemClickListener { _ ->
								lifecycleScope.launch {
									NacLog.i("Toasting alarm NFC ID")
									alarm.toastNfcId(context, nfcTagViewModel)
								}
								true
							}
						}

						// Skip next alarm
						R.id.menu_skip_next_alarm ->
						{
							// Set the visibility of the menu item based on if the
							// next alarm is NOT skipped
							item.isVisible = !card.alarm!!.shouldSkipNextAlarm && card.alarm!!.isEnabled

							// Skip the next alarm
							item.setOnMenuItemClickListener { _ ->
								NacLog.i("Skip next alarm: ${card.alarm!!.id}")
								card.skipNextAlarm()
								true
							}
						}

						// Unskip next alarm
						R.id.menu_unskip_next_alarm ->
						{
							// Set the visibility of the menu item based on if the
							// next alarm is skipped
							item.isVisible = card.alarm!!.shouldSkipNextAlarm && card.alarm!!.isEnabled

							// Unskip the next alarm
							item.setOnMenuItemClickListener { _ ->
								NacLog.i("Unskip next alarm: ${card.alarm!!.id}")
								card.unskipNextAlarm()
								true
							}
						}

						// Unknown
						else -> {}

					}
				}

			}

		}

		// Attach the recycler view to the touch helper
		alarmCardTouchHelper.attachToRecyclerView(recyclerView)

		alarmCardAdapter.registerAdapterDataObserver(object: RecyclerView.AdapterDataObserver()
		{

			/**
			 * Range of items are moved.
			 */
			override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int)
			{
				// Super
				super.onItemRangeMoved(fromPosition, toPosition, itemCount)

				// Restore the recyclerview state
				restoreRecyclerViewState()
			}

		})
	}

	/**
	 * Setup the floating action button.
	 */
	private fun setupFloatingActionButton()
	{
		// Set the click listener
		floatingActionButton.setOnClickListener { view: View ->

			// Haptic feedback so that the user knows the action was received
			view.performHapticFeedback()

			// Max number of alarms reached
			if (hasCreatedMaxAlarms)
			{
				// Show a toast that the max number of alarms was created
				quickToast(requireContext(), R.string.error_message_max_alarms)
				return@setOnClickListener
			}

			// Create the alarm
			val alarm = NacAlarm.build(sharedPreferences)

			NacLog.i("Adding alarm")

			// Add the alarm. When it is added, it will be scrolled to and interacted with
			addAlarm(alarm) {
				recentlyAddedAlarmIds.add(alarm.id)
			}
		}
	}

	/**
	 * Run the setup when it is the app's first time running.
	 */
	private fun setupForAppFirstRun()
	{
		NacLog.i("Setting up for first run of app")

		// Set the flags indicating that this is no longer the app's first run
		// and that statistics does not need to be started, since they have already started
		sharedPreferences.appFirstRun = false
		sharedPreferences.appStartStatistics = false

		// Add the first alarm
		addFirstAlarm()
	}

	/**
	 * Setup LiveData observers.
	 */
	private fun setupLiveDataObservers()
	{
		// Observer is called when list of all alarms changes. Including when the app
		// starts and the list is initially empty
		alarmViewModel.allAlarms.observe(viewLifecycleOwner) { alarms ->

			// Check if statistics should be started or not
			if (sharedPreferences.appStartStatistics)
			{
				// Setup statistics
				setupStatistics(alarms)
			}

			// Save the next alarm in the app, as opposed to using any alarm set on the device
			if (sharedPreferences.appShouldSaveNextAlarm)
			{
				// Get the previous timezone ID and alarm time
				val preTimeZoneId = sharedPreferences.appNextAlarmTimezoneId
				val preAlarmTimeMillis = sharedPreferences.appNextAlarmTimeMillis

				// Save the next alarm. This will overwrite the timezone ID and alarm time
				sharedPreferences.saveNextAlarm(alarms)

				// Compare the previous and current timezone ID and alarm time. This will
				// indicate if the next alarm changed or not
				if ((preTimeZoneId != sharedPreferences.appNextAlarmTimezoneId)
					|| (preAlarmTimeMillis != sharedPreferences.appNextAlarmTimeMillis))
				{
					// Refresh widgets
					refreshAllWidgets(requireContext())
				}
			}

			// Save the recyclerview state so that it does not scroll down with an
			// item that was changed. Instead it should retain its current scroll
			// position
			alarmViewModel.recyclerViewState = recyclerView.layoutManager?.onSaveInstanceState()

			// Restore the saved sorted order of alarms
			if (alarmViewModel.sortOrderedAlarmIds.size == alarms.size)
			{
				alarmCardAdapterLiveData.mergeSort(alarms, order = alarmViewModel.sortOrderedAlarmIds)
				alarmViewModel.sortOrderedAlarmIds = emptyList()
			}
			// Normal merge/sort logic
			else
			{
				// No cards are expanded
				if (alarmViewModel.expandedAlarmIds.isEmpty())
				{
					// Merge and sort the alarms
					alarmCardAdapterLiveData.mergeSort(alarms)
				}
				// One or more cards is expanded
				else
				{
					// Merge the alarms but do not sort yet
					alarmCardAdapterLiveData.merge(alarms, copiedIds = recentlyCopiedAlarmIds)

				}
			}

		}

		// Observe any changes to the alarms in the adapter
		alarmCardAdapterLiveData.observe(viewLifecycleOwner) { alarms ->

			// If this is the first time the app is running, set the flags accordingly
			if (sharedPreferences.appFirstRun)
			{
				setupForAppFirstRun()
			}

			// Update the alarm adapter
			alarmCardAdapter.submitList(alarms) {

				// Refresh the next alarm message after the alarm list is submitted. If
				// too many changes are made at once before the list is submitted, this
				// does not get called over and over. Instead it will just be called the
				// last time
				val nextAlarm = NacCalendar.getNextAlarm(alarms)
				setNextAlarmMessage(nextAlarm)

				// Refresh alarm cards
				refreshAlarmCardsShowingExtraView()

			}

			// Scroll down to any newly added alarms
			if (recentlyAddedAlarmIds.isNotEmpty())
			{
				// Find the index of the of first recently added alarm
				val id = recentlyAddedAlarmIds.first()

				// Clear the alarm IDs if there was a recently copied alarm
				if (id == recentlyCopiedAlarmIds?.second)
				{
					recentlyCopiedAlarmIds = null
				}

				// Find the first and last currently visible indices
				val linearLayoutManager = recyclerView.layoutManager as LinearLayoutManager
				val firstIndex = linearLayoutManager.findFirstCompletelyVisibleItemPosition()
				val lastIndex = linearLayoutManager.findLastCompletelyVisibleItemPosition()
				val index = alarms.indexOfFirst { it.id == id }

				// Scroll down to that alarm card if it is not visible
				if ((index >= 0) && (index < firstIndex) || (index > lastIndex))
				{
					try
					{
						recyclerView.smoothScrollToPosition(index)
					}
					catch (e: IllegalArgumentException)
					{
						NacLog.e("Unable to scroll to position '$index'. First = $firstIndex | Last = $lastIndex", throwable = e)
					}
				}
			}

		}

		// Set the shared preference whether to show the Manage NFC tags preference or not. It
		// will be shown if there are NFC tags to manage
		nfcTagViewModel.allNfcTags.observe(viewLifecycleOwner) {
			sharedPreferences.shouldShowManageNfcTagsPreference = it.isNotEmpty()
		}
	}

	/**
	 * Setup the recycler view.
	 */
	private fun setupRecyclerView()
	{
		// Get the context
		val context = requireContext()

		// Setup everything else
		recyclerView.adapter = alarmCardAdapter
		recyclerView.layoutManager = NacCardLayoutManager(context)
		recyclerView.setHasFixedSize(true)

		// Show/hide the FAB on scroll
		recyclerView.addOnScrollListener(object : OnScrollListener()
		{

			/**
			 * Scrolled.
			 */
			override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int)
			{
				super.onScrolled(recyclerView, dx, dy)

				if (dy > 0)
				{
					// Scroll Down
					if (floatingActionButton.isShown && (newAlarmCardToShow == null))
					{
						floatingActionButton.hide()
					}
				}
				else if (dy < 0)
				{
					// Scroll Up
					if (!floatingActionButton.isShown)
					{
						floatingActionButton.show()
					}
				}
			}

			/**
			 * Scroll state changed.
			 */
			override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int)
			{
				super.onScrollStateChanged(recyclerView, newState)

				// Not scrolling anywhere
				if (newState == RecyclerView.SCROLL_STATE_IDLE)
				{
					// Need to show a new alarm
					if ((newAlarmCardToShow != null) && newAlarmCardToShow!!.isCollapsed)
					{
						showNewAlarm(newAlarmCardToShow!!, newAlarmCardToShow!!.alarm!!)
					}
					// Do not need to show a new alarm or the new card was already
					// expanded and can be set to null
					else
					{
						newAlarmCardToShow = null
					}
				}
			}

		})
	}

	/**
	 * Setup statistics, and start collecting the data.
	 *
	 * Note: This is only done if this is not the app's first time running and
	 *       the statistics table was not created yet, so it should be started.
	 *
	 * @param alarms List of alarms.
	 */
	private fun setupStatistics(alarms: List<NacAlarm>)
	{
		lifecycleScope.launch {

			// Check if nothing has been created
			if (statisticViewModel.createdCount() == 0L)
			{
				// Add a created alarm row to the table for each alarm
				alarms.forEach { _ ->
					statisticViewModel.insertCreated()
				}
			}

			// Disable the flag indicating that statistics does not need to be started
			// anymore
			sharedPreferences.appStartStatistics = false

		}
	}

	/**
	 * Check if the next alarm message should be refreshed each second.
	 *
	 * @return True if the difference between the next alarm and right now is
	 *         less than 60 minutes, and False otherwise.
	 */
	private fun shouldRefreshNextAlarmMessage(nextAlarm: NacNextAlarm?): Boolean
	{
		// No next alarm
		if ((nextAlarm == null) || !nextAlarm.alarm.isEnabled)
		{
			return false
		}

		// Get the next calendar day the alarm will run as well as the
		// calendar right now
		val now = Calendar.getInstance()

		// Compute the difference between the two calendars and convert
		// it to minutes
		val diff = (nextAlarm.calendar.timeInMillis - now.timeInMillis) / 1000L / 60L

		// Check if the difference is less than an hour
		return diff < 60
	}

	/**
	 * Show a snackbar for an alarm.
	 */
	private fun showAlarmSnackbar(
		alarm: NacAlarm? = null,
		nextAlarm: NacNextAlarm? = null,
		showPermissionWarning: Boolean = false
	)
	{
		// Get the context
		val context = requireContext()

		// Get the action
		val action = if (showPermissionWarning)
		{
			getString(R.string.word_allow)
		}
		else
		{
			getString(R.string.action_alarm_dismiss)
		}

		// Get the message
		val message = if (showPermissionWarning)
		{
			// Notification warning
			getString(R.string.message_permission_post_notifications_warning)
		}
		else if (alarm != null)
		{
			// Get the next alarm day as a calendar
			val nextCal = if (alarm.isEnabled)
			{
				getNextAlarmDay(alarm)
			}
			else
			{
				null
			}

			// Determine whether the next calendar resides within the exclude time range
			var note = ""

			// TODO: Work on this to make it look better. How to convey that the alarm date/time was not automatically changed, so visually it is within the excluded time range, but the alarm was set correctly?
			if (alarm.shouldCheckExcludeTimeRange && (nextCal != null))
			{
				val nextCalNoAdjust = getNextAlarmDay(alarm, shouldAdjust = false)
				val excludeStartCal = NacCalendar.dateTimeToCalendar(alarm.excludeStartDateTime)!!
				val excludeEndCal = NacCalendar.dateTimeToCalendar(alarm.excludeEndDateTime)!!

				if ((nextCalNoAdjust != null) && (nextCalNoAdjust >= excludeStartCal) && (nextCalNoAdjust < excludeEndCal))
				{
					NacLog.i("Showing note in snackbar about alarm within exclude time range")
					note = "<font color='yellow'> Note: Alarm is within excluded time range.</font>"
				}
			}

			// When the given alarm will run + a note
			NacCalendar.Message.getWillRun(context, alarm, sharedPreferences.nextAlarmFormat, inputCalendar = nextCal) + note
		}
		else
		{
			// When the next alarm will run
			val next = nextAlarm ?: NacCalendar.getNextAlarm(alarmCardAdapter.currentList)
			NacCalendar.Message.getNext(context, next?.calendar, sharedPreferences.nextAlarmFormat)
		}

		// On click listener
		val onClickListener = if (showPermissionWarning)
		{
			// Request permission
			View.OnClickListener {
				NacLog.i("Requesting notification permission from snackbar. activity=$activity")
				if (activity != null)
				{
					NacPostNotificationsPermission.requestPermission(activity, 0)
				}
			}
		}
		else
		{
			// Do nothing
			null
		}

		// Show the snackbar
		currentSnackbar = showSnackbar(
			currentSnackbar, bottomNavigation, floatingActionButton,
			message, action, sharedPreferences.themeColor, onClickListener = onClickListener)
	}

	/**
	 * Show a snackbar for the next alarm that will run.
	 */
	private fun showNewAlarm(card: NacAlarmCardHolder, alarm: NacAlarm)
	{
		// Expand new alarm cards and show the time dialog. Then scroll a little bit
		// further because the expanded card messes with the initial scroll
		if (sharedPreferences.expandNewAlarm)
		{
			NacLog.i("Showing and expanding new alarm")

			card.expand {
				showTimeDialog(card, alarm)
				recyclerView.smoothScrollToPosition(card.bindingAdapterPosition+2)
			}
		}
		// Highlight new alarm cards
		else
		{
			card.highlight()
		}
	}

	/**
	 * Show a snackbar for the next alarm that will run.
	 */
	private fun showNextAlarm(card: NacAlarmCardHolder, alarm: NacAlarm, showPermissionWarning: Boolean = false)
	{
		// Set the next alarm message and get the next alarm
		val nextAlarm = setNextAlarmMessage()

		// Alarm is enabled
		if (alarm.isEnabled)
		{
			// Show a snackbar for the next time this alarm will run
			showAlarmSnackbar(alarm, showPermissionWarning = showPermissionWarning)
		}
		// Alarm is disabled. Find the next alarm and use it
		else
		{
			// Show a snackbar for the next alarm
			showAlarmSnackbar(nextAlarm = nextAlarm, showPermissionWarning = showPermissionWarning)
		}

		// Highlight the alarm card if it is collapsed
		if (card.isCollapsed)
		{
			card.highlight()
		}
		// Card is expanded
		else
		{
			// Save the ID of the alarm that was modified so that later when it is
			// collapsed, the collapsed logic can be run
			recentlyUpdatedAlarmIds.add(alarm.id)
		}
	}

	/**
	 * Show the time picker dialog.
	 */
	private fun showTimeDialog(card: NacAlarmCardHolder, alarm: NacAlarm)
	{
		// Ensure that the dialog can be shown to avoid the exception:
		// IllegalStateException: Can not perform this action after onSaveInstanceState
		if (parentFragmentManager.isStateSaved)
		{
			NacLog.w("Cannot show the time dialog after onSaveInstanceState() has been called")
			return
		}

		// Show the dialog
		NacDateAndTimePickerDialog.create(
			alarm,
			onDateClearedListener = {

				NacLog.i("Date cleared", offsetIndex = 1)

				// Clear the date
				alarm.date = ""

				// Enable the alarm and clear the skip next alarm flag
				alarm.isEnabled = true
				alarm.shouldSkipNextAlarm = false

				// Clear the dismiss early time
				alarm.timeOfDismissEarlyAlarm = 0

				// Update all alarm references
				// Refresh the schedule date views
				updateAllAlarmReferences(card, alarm)
				card.refreshScheduleDateViews()

			},
			onDateAndTimeSelectedListener = { _, _, year, month, day, hour, min ->

				// Set the date and time
				alarm.date = "$year-${month+1}-$day"
				alarm.hour = hour
				alarm.minute = min

				NacLog.i("Date and time selected: Date=${alarm.date} | Time=${hour.toString().padStart(2, '0')}:${min.toString().padStart(2, '0')}", offsetIndex = 1)

				// Enable the alarm and clear the skip next alarm flag
				alarm.isEnabled = true
				alarm.shouldSkipNextAlarm = false

				// Clear the dismiss early time
				alarm.timeOfDismissEarlyAlarm = 0

				// Update all alarm references
				// Refresh the schedule date and time views
				updateAllAlarmReferences(card, alarm)
				card.refreshScheduleDateViews()
				card.refreshTimeViews()

			},
			onTimeSelectedListener = { _, hour, min ->

				NacLog.i("Time selected=${hour.toString().padStart(2, '0')}:${min.toString().padStart(2, '0')}", offsetIndex = 1)

				// Set the time
				alarm.hour = hour
				alarm.minute = min

				// Enable the alarm and reset the skip next alarm flag
				alarm.isEnabled = true
				alarm.shouldSkipNextAlarm = false

				// Clear the dismiss early time
				alarm.timeOfDismissEarlyAlarm = 0

				// Update all alarm references
				// Refresh the time views
				updateAllAlarmReferences(card, alarm)
				card.refreshTimeViews()

			})
			.show(parentFragmentManager, NacDateAndTimePickerDialog.TAG)
	}

	/**
	 * Update the alarm and reschedule it.
	 */
	private fun updateAlarm(alarm: NacAlarm)
	{
		// Update the alarm
		alarmViewModel.update(alarm)

		// Reschedule the alarm
		NacScheduler.update(requireContext(), alarm)
	}

	/**
	 * Update all things that refer to the alarm.
	 */
	private fun updateAllAlarmReferences(card: NacAlarmCardHolder, alarm: NacAlarm)
	{
		// Get the context
		val context = requireContext()

		// Clear any notifications, just in case
		NacDismissEarlyService.stopService(context, alarm)
		NacUpcomingReminderService.stopService(context, alarm)

		// Show next alarm, update the alarm, and refresh widgets
		showNextAlarm(card, alarm, showPermissionWarning = !NacPostNotificationsPermission.hasPermission(context))
		updateAlarm(alarm)
		refreshAllWidgets(context)
	}

	companion object
	{

		/**
		 * Rate at which the next alarm message is refreshed.
		 */
		const val REFRESH_NEXT_ALARM_MESSAGE_PERIOD = 1000L

		/**
		 * Action to dismiss the alarm early.
		 */
		const val ACTION_DISMISS_ALARM_EARLY = "com.nfcalarmclock.alarm.ACTION_DISMISS_ALARM_EARLY"

	}

}