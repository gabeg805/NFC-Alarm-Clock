package com.nfcalarmclock.alarm.options.googlehome

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.alarm.options.NacGenericAlarmOptionsDialog
import com.nfcalarmclock.view.calcAlpha
import com.nfcalarmclock.view.setTextFromIndex
import com.nfcalarmclock.view.setupInputLayoutColor
import com.nfcalarmclock.view.setupSwitchColor
import com.nfcalarmclock.view.setupThemeColor
import com.nfcalarmclock.view.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Google Home dialog: run device actions a set time before the alarm, and when
 * the alarm goes off.
 */
class NacGoogleHomeDialog
	: NacGenericAlarmOptionsDialog()
{

	/**
	 * Layout resource ID.
	 */
	override val layoutId = R.layout.dlg_google_home

	/**
	 * Use Google Home switch.
	 */
	private lateinit var useSwitch: SwitchCompat

	/**
	 * Views that are only usable when the switch is on.
	 */
	private lateinit var dependentViews: List<View>

	/**
	 * Devices of one section: before the alarm, or when the alarm goes off.
	 *
	 * @param atAlarm Whether the actions run when the alarm goes off.
	 * @param list Container of the action rows.
	 * @param addButton Button that adds a device.
	 * @param testButton Button that tests the actions of the section now.
	 */
	private class Section(
		val atAlarm: Boolean,
		val list: LinearLayout,
		val addButton: MaterialButton,
		val testButton: MaterialButton)

	/**
	 * Sections of devices.
	 */
	private lateinit var sections: List<Section>

	/**
	 * Selected how early time. [Units: min]
	 */
	private var selectedHowEarlyTime: Int = 5

	/**
	 * Actions being edited, of all sections.
	 */
	private val actions: MutableList<NacGoogleHomeAction> = mutableListOf()

	companion object
	{

		/**
		 * Whether the Google account flow is running. The alarm options dialogs must
		 * stay open meanwhile, since the flow pauses the app.
		 */
		@Volatile
		var isLinking = false
			private set

		/**
		 * Scope of the tests. Not tied to the dialog, so closing it does not
		 * stop a test.
		 */
		private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

		/**
		 * Test that is running, if any.
		 */
		private var testJob: Job? = null

	}

	/**
	 * Called when the Ok button is clicked.
	 */
	override fun onOkClicked(alarm: NacAlarm)
	{
		alarm.shouldUseGoogleHome = useSwitch.isChecked
		alarm.timeToRunGoogleHome = selectedHowEarlyTime
		alarm.googleHomeActions = NacGoogleHomeAction.listToJson(actions)
	}

	/**
	 * Setup all alarm options.
	 */
	override fun setupAlarmOptions(alarm: NacAlarm)
	{
		// Set the default selected values
		selectedHowEarlyTime = alarm.timeToRunGoogleHome
		actions.clear()
		actions.addAll(NacGoogleHomeAction.listFromJson(alarm.googleHomeActions))

		// Setup the views
		setupUseSwitch(alarm.shouldUseGoogleHome)
		setupHowEarly(alarm.timeToRunGoogleHome)
		setupDeviceButtons()
		refreshDeviceList()
		setDependentUsability()
		loadMissingFanSpeeds()
	}

	/**
	 * Load the fan speeds of actions saved by an older version, which did not
	 * save them. Only when already linked, so the account flow does not start.
	 */
	private fun loadMissingFanSpeeds()
	{
		// Nothing missing
		if (actions.none { it.fanSpeeds == null })
		{
			return
		}

		viewLifecycleOwner.lifecycleScope.launch {

			// Not linked
			if (!NacGoogleHome.isLinked(requireContext()))
			{
				return@launch
			}

			// Get the devices. None means they did not load, so try again next time
			val devices = NacGoogleHome.getDevices(requireContext())

			if (devices.isEmpty())
			{
				return@launch
			}

			// Update the actions. Saved when the dialog is closed with Ok
			for (i in actions.indices)
			{
				val a = actions[i]

				if (a.fanSpeeds == null)
				{
					actions[i] = a.copy(fanSpeeds = devices.firstOrNull { it.id == a.deviceId }?.fanSpeeds ?: emptyList())
				}
			}

			refreshDeviceList()

		}
	}

	/**
	 * Setup the usability of the views that depend on the switch.
	 */
	private fun setDependentUsability()
	{
		// Get the state and alpha
		val state = useSwitch.isChecked
		val alpha = calcAlpha(state)

		// Set the usability
		dependentViews.forEach { v ->
			v.alpha = alpha
			v.isEnabled = state
		}

		sections.forEach { section ->

			section.list.alpha = alpha
			for (i in 0 until section.list.childCount)
			{
				setEnabledRecursive(section.list.getChildAt(i), state)
			}

			// Test needs at least one action
			val canTest = state && actions.any { it.atAlarm == section.atAlarm }

			section.testButton.alpha = calcAlpha(canTest)
			section.testButton.isEnabled = canTest

		}
	}

	/**
	 * Enable/disable a view and all of its children.
	 */
	private fun setEnabledRecursive(view: View, state: Boolean)
	{
		view.isEnabled = state

		if (view is LinearLayout)
		{
			for (i in 0 until view.childCount)
			{
				setEnabledRecursive(view.getChildAt(i), state)
			}
		}
	}

	/**
	 * Setup the use Google Home switch.
	 */
	private fun setupUseSwitch(default: Boolean)
	{
		// Get the views
		val relativeLayout: RelativeLayout = dialog!!.findViewById(R.id.google_home_use_container)
		useSwitch = dialog!!.findViewById(R.id.google_home_use_switch)

		// Setup the switch
		useSwitch.isChecked = default
		useSwitch.setupSwitchColor(sharedPreferences)

		// Set the listener
		relativeLayout.setOnClickListener {
			useSwitch.toggle()
			setDependentUsability()
		}
	}

	/**
	 * Setup the how early views.
	 */
	private fun setupHowEarly(default: Int)
	{
		// Get the views
		val autoCompleteTextView: MaterialAutoCompleteTextView = dialog!!.findViewById(R.id.google_home_how_early_dropdown_menu)
		val title: TextView = dialog!!.findViewById(R.id.google_home_before_title)
		val description: TextView = dialog!!.findViewById(R.id.google_home_how_early_description)
		val inputLayout: TextInputLayout = dialog!!.findViewById(R.id.google_home_how_early_input_layout)

		// Setup the input layout
		inputLayout.setupInputLayoutColor(requireContext(), sharedPreferences)

		// Build the items for the dropdown menu. Same times as the upcoming reminder
		val allItems: Array<String> = Array(32) { i ->
			val time = NacAlarm.calcUpcomingReminderTimeToShow(i)
			resources.getQuantityString(R.plurals.unit_minute, time, time)
		}

		// Set the default selected item
		val index = NacAlarm.calcUpcomingReminderTimeToShowIndex(default)
		autoCompleteTextView.setSimpleItems(allItems)
		autoCompleteTextView.setTextFromIndex(index)

		// Set the listener
		autoCompleteTextView.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
			selectedHowEarlyTime = NacAlarm.calcUpcomingReminderTimeToShow(position)
		}

		// Save the dependent views
		dependentViews = listOf(title, description, inputLayout)
	}

	/**
	 * Setup the device sections, and the change account button.
	 */
	private fun setupDeviceButtons()
	{
		// Get the views
		val alarmTitle: TextView = dialog!!.findViewById(R.id.google_home_alarm_title)
		val alarmDescription: TextView = dialog!!.findViewById(R.id.google_home_alarm_description)
		val changeAccountButton: MaterialButton = dialog!!.findViewById(R.id.google_home_change_account_button)

		sections = listOf(
			Section(atAlarm = false,
				list = dialog!!.findViewById(R.id.google_home_device_list),
				addButton = dialog!!.findViewById(R.id.google_home_add_device_button),
				testButton = dialog!!.findViewById(R.id.google_home_test_button)),
			Section(atAlarm = true,
				list = dialog!!.findViewById(R.id.google_home_alarm_device_list),
				addButton = dialog!!.findViewById(R.id.google_home_alarm_add_device_button),
				testButton = dialog!!.findViewById(R.id.google_home_alarm_test_button)))

		sections.forEach { section ->

			// Setup the colors
			section.addButton.setupThemeColor(sharedPreferences)

			// Test the actions of the section now, including unsaved changes
			section.testButton.setOnClickListener {
				testActions(actions.filter { it.atAlarm == section.atAlarm }, section.testButton)
			}

			// Add a device
			section.addButton.setOnClickListener {
				runLinkTask {

					// Link the account first, if needed
					if (!NacGoogleHome.isLinked(requireContext()) && !NacGoogleHome.link(requireContext()))
					{
						showLinkError()
						return@runLinkTask
					}

					// Show the devices
					showDevicePicker(section.atAlarm)

				}
			}

			// Debug report
			if (BuildConfig.DEBUG)
			{
				section.addButton.setOnLongClickListener {
					viewLifecycleOwner.lifecycleScope.launch { showDebugReport() }
					true
				}
			}

		}

		// Change the linked account
		changeAccountButton.setOnClickListener {
			runLinkTask {

				if (!NacGoogleHome.link(requireContext(), forceRelink = true))
				{
					showLinkError()
				}

			}
		}

		// Save the dependent views
		dependentViews = dependentViews + listOf(alarmTitle, alarmDescription, changeAccountButton) + sections.map { it.addButton }
	}

	/**
	 * Run a task that may start the Google account flow. Only one runs at a time,
	 * since a second flow cancels the first one.
	 */
	private fun runLinkTask(task: suspend () -> Unit)
	{
		viewLifecycleOwner.lifecycleScope.launch {

			// Already running. Show the debug report, if this is a debug build
			if (isLinking)
			{
				if (BuildConfig.DEBUG)
				{
					showDebugReport()
				}

				return@launch
			}

			isLinking = true

			try
			{
				task()
			}
			finally
			{
				isLinking = false
			}

		}
	}

	/**
	 * Run actions now, to test them. Links the account first, if needed.
	 *
	 * @param list Actions to run.
	 * @param button Button that started the test. Disabled while running.
	 */
	private fun testActions(list: List<NacGoogleHomeAction>, button: View)
	{
		// Nothing to test
		if (list.isEmpty())
		{
			return
		}

		// A test is already running
		if (testJob?.isActive == true)
		{
			toast(requireContext(), R.string.message_google_home_testing)
			return
		}

		runLinkTask {

			// Link the account first, if needed
			if (!NacGoogleHome.isLinked(requireContext()) && !NacGoogleHome.link(requireContext()))
			{
				showLinkError()
				return@runLinkTask
			}

			// Run the actions outside of the dialog, so closing it does not stop
			// the test. The result is shown either way
			val context = requireContext().applicationContext
			val alarm = getFragmentArgument()

			button.isEnabled = false
			toast(context, R.string.message_google_home_testing)

			val job = testScope.launch {

				val results = NacGoogleHome.runActions(context, list)
				val failed = results.count { !it.isSuccess }

				// Save the details for the logs screen
				NacGoogleHomeRunLog.record(context, alarm, NacGoogleHomeTrigger.TEST, results)

				if (failed == 0)
				{
					toast(context, R.string.message_google_home_test_done)
				}
				else
				{
					toast(context, context.getString(R.string.message_google_home_test_failed, failed, list.size))
				}

			}

			testJob = job

			try
			{
				job.join()
			}
			finally
			{
				button.isEnabled = true
				setDependentUsability()
			}

			// Show what was sent and the device state, in debug builds
			if (BuildConfig.DEBUG)
			{
				showDebugReport()
			}

		}
	}

	/**
	 * Color the buttons of a dialog with the theme color.
	 */
	private fun AlertDialog.setupButtonColors(): AlertDialog
	{
		val colors = ColorStateList(
			arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
			intArrayOf(context.getColor(R.color.white_duller), sharedPreferences.themeColor))

		listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
			.forEach { getButton(it)?.setTextColor(colors) }

		return this
	}

	/**
	 * Show a text dialog that can be copied.
	 */
	private fun showTextDialog(titleId: Int, text: String)
	{
		AlertDialog.Builder(requireContext())
			.setTitle(titleId)
			.setMessage(text)
			.setPositiveButton(android.R.string.ok, null)
			.setNeutralButton(android.R.string.copy) { _, _ ->
				val clipboard = requireContext().getSystemService(ClipboardManager::class.java)
				clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.title_google_home), text))
			}
			.show()
			.setupButtonColors()
			.findViewById<TextView>(android.R.id.message)
			?.setTextIsSelectable(true)
	}

	/**
	 * Show the debug report. Debug builds only.
	 */
	private suspend fun showDebugReport()
	{
		val report = NacGoogleHome.debugReport()

		if (report.isNotBlank())
		{
			showTextDialog(R.string.title_google_home, "busy=$isLinking\n\n$report")
		}
	}

	/**
	 * Show why linking failed. Uses a dialog, since the error can be long.
	 */
	private fun showLinkError()
	{
		val error = NacGoogleHome.lastError

		// No details
		if (error.isNullOrBlank())
		{
			toast(requireContext(), R.string.message_google_home_link_failed)
			return
		}

		showTextDialog(R.string.message_google_home_link_failed, error)
	}

	/**
	 * Show the list of devices to pick from.
	 *
	 * @param atAlarm Whether the device is for when the alarm goes off.
	 */
	private suspend fun showDevicePicker(atAlarm: Boolean)
	{
		// Get the devices, without the ones that already have an action in the section
		val devices = NacGoogleHome.getDevices(requireContext())
			.filter { d ->
				(d.canPower || d.canThermostat)
					&& actions.none { (it.deviceId == d.id) && (it.atAlarm == atAlarm) }
			}

		// No devices
		if (devices.isEmpty())
		{
			toast(requireContext(), R.string.message_google_home_no_devices)

			// Show why, in debug builds
			if (BuildConfig.DEBUG)
			{
				showDebugReport()
			}

			return
		}

		// Build the device names, with the room
		val names = devices.map { d ->
			if (d.room.isEmpty()) d.name else "${d.name} (${d.room})"
		}.toTypedArray()

		// Show the dialog
		AlertDialog.Builder(requireContext())
			.setTitle(R.string.title_google_home_select_device)
			.setItems(names) { _, which ->
				showActionEditor(NacGoogleHomeAction.fromDevice(devices[which], atAlarm), index = -1)
			}
			.setNegativeButton(R.string.action_cancel, null)
			.show()
			.setupButtonColors()
	}

	/**
	 * Show the editor of an action.
	 *
	 * @param action The action to edit.
	 * @param index Index of the action in the list, or -1 if it is a new action.
	 */
	private fun showActionEditor(action: NacGoogleHomeAction, index: Int)
	{
		// Inflate the view
		val view = LayoutInflater.from(requireContext()).inflate(R.layout.nac_google_home_action_edit, null)

		// Power
		val powers = NacGoogleHomePower.entries
		var power = action.power
		setupEditorDropdown(view, R.id.google_home_power_title, R.id.google_home_power_input_layout,
			R.id.google_home_power_dropdown_menu, isVisible = action.canPower,
			items = powers.map { getPowerName(it) }, selected = powers.indexOf(power)) { i ->
			power = powers[i]
		}

		// Mode
		val modes = NacGoogleHomeMode.entries
		var mode = action.mode
		setupEditorDropdown(view, R.id.google_home_mode_title, R.id.google_home_mode_input_layout,
			R.id.google_home_mode_dropdown_menu, isVisible = action.canThermostat,
			items = modes.map { getModeName(it) }, selected = modes.indexOf(mode)) { i ->
			mode = modes[i]
		}

		// Temperature, in the selected unit. First item is "no change"
		var temperature = action.temperatureC

		fun setupTemperatures()
		{
			val temperatures = getTemperatureOptions()
			val tempIndex = temperature?.let { t ->
				temperatures.indices.minByOrNull { abs(temperatures[it] - t) }?.plus(1)
			} ?: 0
			val tempItems = listOf(getString(R.string.word_no_change)) + temperatures.map { formatTemperature(it) }

			setupEditorDropdown(view, R.id.google_home_temperature_title, R.id.google_home_temperature_input_layout,
				R.id.google_home_temperature_dropdown_menu, isVisible = action.canThermostat,
				items = tempItems, selected = tempIndex) { i ->
				temperature = if (i == 0) null else temperatures[i-1]
			}
		}

		setupTemperatures()

		// Temperature unit. Saved values stay in Celsius, so only the display changes
		val unitContainer: RelativeLayout = view.findViewById(R.id.google_home_fahrenheit_container)
		val unitSwitch: SwitchCompat = view.findViewById(R.id.google_home_fahrenheit_switch)

		if (action.canThermostat)
		{
			unitSwitch.isChecked = sharedPreferences.shouldGoogleHomeUseFahrenheit
			unitSwitch.setupSwitchColor(sharedPreferences)

			unitContainer.setOnClickListener {
				unitSwitch.toggle()
				sharedPreferences.shouldGoogleHomeUseFahrenheit = unitSwitch.isChecked
				setupTemperatures()
				refreshDeviceList()
			}
		}
		else
		{
			unitContainer.visibility = View.GONE
		}

		// Fan speed. First item is "no change"
		val fanSpeeds = action.fanSpeeds.orEmpty()
		var fanSpeed = action.fanSpeed?.takeIf { v -> fanSpeeds.any { it.value == v } }
		setupEditorDropdown(view, R.id.google_home_fan_title, R.id.google_home_fan_input_layout,
			R.id.google_home_fan_dropdown_menu, isVisible = fanSpeeds.isNotEmpty(),
			items = listOf(getString(R.string.word_no_change)) + fanSpeeds.map { getFanSpeedName(it) },
			selected = fanSpeeds.indexOfFirst { it.value == fanSpeed } + 1) { i ->
			fanSpeed = if (i == 0) null else fanSpeeds[i-1].value
		}

		// Show the dialog
		val editor = AlertDialog.Builder(requireContext())
			.setTitle(action.deviceName)
			.setView(view)
			.setPositiveButton(R.string.action_ok) { _, _ ->

				// Build the new action
				val newAction = action.copy(power = power, mode = mode, temperatureC = temperature,
					fanSpeed = fanSpeed)

				// Add or replace the action
				if (index < 0)
				{
					actions.add(newAction)
				}
				else
				{
					actions[index] = newAction
				}

				refreshDeviceList()

			}
			.setNegativeButton(R.string.action_cancel, null)
			.setNeutralButton(R.string.action_google_home_test, null)
			.show()
			.setupButtonColors()

		// Test only this device, with the current values. Keeps the editor open
		val neutralButton = editor.getButton(AlertDialog.BUTTON_NEUTRAL)

		neutralButton.setOnClickListener {
			val testAction = action.copy(power = power, mode = mode, temperatureC = temperature,
				fanSpeed = fanSpeed)

			testActions(listOf(testAction), neutralButton)
		}
	}

	/**
	 * Setup a dropdown in the action editor.
	 */
	private fun setupEditorDropdown(
		root: View,
		titleId: Int,
		inputLayoutId: Int,
		dropdownId: Int,
		isVisible: Boolean,
		items: List<String>,
		selected: Int,
		onSelected: (Int) -> Unit)
	{
		// Get the views
		val title: TextView = root.findViewById(titleId)
		val inputLayout: TextInputLayout = root.findViewById(inputLayoutId)
		val dropdown: MaterialAutoCompleteTextView = root.findViewById(dropdownId)

		// Hide if the device does not support it
		if (!isVisible)
		{
			title.visibility = View.GONE
			inputLayout.visibility = View.GONE
			return
		}

		// Setup the dropdown
		inputLayout.setupInputLayoutColor(requireContext(), sharedPreferences)
		dropdown.setSimpleItems(items.toTypedArray())
		dropdown.setTextFromIndex(selected, fallback = 0)
		dropdown.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
			onSelected(position)
		}
	}

	/**
	 * Refresh the action rows of each section.
	 */
	private fun refreshDeviceList()
	{
		// Views are not setup yet
		if (!::sections.isInitialized)
		{
			return
		}

		sections.forEach { section ->

			section.list.removeAllViews()

			// Add a row for each action of the section
			actions.forEachIndexed { index, action ->

				if (action.atAlarm != section.atAlarm)
				{
					return@forEachIndexed
				}

				// Inflate the row
				val row = LayoutInflater.from(requireContext())
					.inflate(R.layout.nac_google_home_action_row, section.list, false)

				// Set the text
				row.findViewById<TextView>(R.id.google_home_action_name).text = action.deviceName
				row.findViewById<TextView>(R.id.google_home_action_summary).text = getSummary(action)

				// Edit
				row.setOnClickListener {
					showActionEditor(action, index)
				}

				// Delete
				row.findViewById<ImageButton>(R.id.google_home_action_delete).setOnClickListener {
					actions.removeAt(index)
					refreshDeviceList()
				}

				section.list.addView(row)
			}

		}

		// Keep the usability in sync
		if (::useSwitch.isInitialized && ::dependentViews.isInitialized)
		{
			setDependentUsability()
		}
	}

	/**
	 * Get the summary of an action, e.g. "On · Cool · 22°C".
	 */
	private fun getSummary(action: NacGoogleHomeAction): String
	{
		return NacGoogleHomeText.getSummary(requireContext(), action, sharedPreferences.shouldGoogleHomeUseFahrenheit)
	}

	/**
	 * Get the name of a power state.
	 */
	private fun getPowerName(power: NacGoogleHomePower): String
	{
		return NacGoogleHomeText.getPowerName(requireContext(), power)
	}

	/**
	 * Get the name of a mode.
	 */
	private fun getModeName(mode: NacGoogleHomeMode): String
	{
		return NacGoogleHomeText.getModeName(requireContext(), mode)
	}

	/**
	 * Get the name of a fan speed.
	 */
	private fun getFanSpeedName(speed: NacGoogleHomeFanSpeed): String
	{
		return NacGoogleHomeText.getFanSpeedName(requireContext(), speed)
	}

	/**
	 * Temperatures that can be selected, in Celsius.
	 *
	 * Celsius: every 0.5 degree. Fahrenheit: every degree, converted to Celsius.
	 */
	private fun getTemperatureOptions(): List<Float>
	{
		val min = NacGoogleHomeAction.MIN_TEMPERATURE_C
		val max = NacGoogleHomeAction.MAX_TEMPERATURE_C

		return if (sharedPreferences.shouldGoogleHomeUseFahrenheit)
		{
			val minF = (min * 9f / 5f + 32f).roundToInt()
			val maxF = (max * 9f / 5f + 32f).roundToInt()

			(minF..maxF).map { f -> fahrenheitToCelsius(f) }
		}
		else
		{
			List(((max - min) * 2).toInt() + 1) { i -> min + i * 0.5f }
		}
	}

	/**
	 * Format a temperature in the selected unit.
	 */
	private fun formatTemperature(celsius: Float): String
	{
		return NacGoogleHomeText.formatTemperature(celsius, sharedPreferences.shouldGoogleHomeUseFahrenheit)
	}

	/**
	 * Convert Fahrenheit to Celsius, rounded to 2 decimals so it matches the options.
	 */
	private fun fahrenheitToCelsius(f: Int): Float
	{
		return ((f - 32) * 5f / 9f * 100f).roundToInt() / 100f
	}

}
