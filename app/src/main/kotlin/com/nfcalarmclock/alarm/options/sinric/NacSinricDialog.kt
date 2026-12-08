package com.nfcalarmclock.alarm.options.sinric

import android.view.View
import android.widget.AdapterView
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.alarm.options.NacGenericAlarmOptionsDialog
import com.nfcalarmclock.view.calcAlpha
import com.nfcalarmclock.view.setTextFromIndex
import com.nfcalarmclock.view.setupInputLayoutColor
import com.nfcalarmclock.view.setupSwitchColor

/**
 * Sinric Pro trigger of an alarm: on or off, and how many minutes before the alarm.
 */
class NacSinricDialog
	: NacGenericAlarmOptionsDialog()
{

	/**
	 * Layout resource ID.
	 */
	override val layoutId = R.layout.dlg_sinric

	/**
	 * Trigger Sinric Pro switch.
	 */
	private lateinit var useSwitch: SwitchCompat

	/**
	 * Views that are only usable when the switch is on.
	 */
	private lateinit var dependentViews: List<View>

	/**
	 * Selected how early time. [Units: min]
	 */
	private var selectedHowEarlyTime: Int = 5

	/**
	 * Called when the Ok button is clicked.
	 */
	override fun onOkClicked(alarm: NacAlarm)
	{
		alarm.shouldUseSinric = useSwitch.isChecked
		alarm.timeToRunSinric = selectedHowEarlyTime
	}

	/**
	 * Setup all alarm options.
	 */
	override fun setupAlarmOptions(alarm: NacAlarm)
	{
		selectedHowEarlyTime = alarm.timeToRunSinric

		setupUseSwitch(alarm.shouldUseSinric)
		setupHowEarly(alarm.timeToRunSinric)
		setupKeysMissing()
		setDependentUsability()
	}

	/**
	 * Setup the usability of the views that depend on the switch.
	 */
	private fun setDependentUsability()
	{
		val state = useSwitch.isChecked
		val alpha = calcAlpha(state)

		dependentViews.forEach { v ->
			v.alpha = alpha
			v.isEnabled = state
		}
	}

	/**
	 * Say that the keys must be set first, if they are missing.
	 */
	private fun setupKeysMissing()
	{
		val text: TextView = dialog!!.findViewById(R.id.sinric_keys_missing)
		val isMissing = NacSinric.getKeys(sharedPreferences).formatError() != null

		text.visibility = if (isMissing) View.VISIBLE else View.GONE
	}

	/**
	 * Setup the trigger switch.
	 */
	private fun setupUseSwitch(default: Boolean)
	{
		val relativeLayout: RelativeLayout = dialog!!.findViewById(R.id.sinric_use_container)
		useSwitch = dialog!!.findViewById(R.id.sinric_use_switch)

		useSwitch.isChecked = default
		useSwitch.setupSwitchColor(sharedPreferences)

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
		val autoCompleteTextView: MaterialAutoCompleteTextView = dialog!!.findViewById(R.id.sinric_how_early_dropdown_menu)
		val title: TextView = dialog!!.findViewById(R.id.sinric_how_early_title)
		val inputLayout: TextInputLayout = dialog!!.findViewById(R.id.sinric_how_early_input_layout)

		inputLayout.setupInputLayoutColor(requireContext(), sharedPreferences)

		// Same times as the upcoming reminder
		val allItems: Array<String> = Array(32) { i ->
			val time = NacAlarm.calcUpcomingReminderTimeToShow(i)
			resources.getQuantityString(R.plurals.unit_minute, time, time)
		}

		autoCompleteTextView.setSimpleItems(allItems)
		autoCompleteTextView.setTextFromIndex(NacAlarm.calcUpcomingReminderTimeToShowIndex(default))

		autoCompleteTextView.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
			selectedHowEarlyTime = NacAlarm.calcUpcomingReminderTimeToShow(position)
		}

		dependentViews = listOf(title, inputLayout)
	}

}
