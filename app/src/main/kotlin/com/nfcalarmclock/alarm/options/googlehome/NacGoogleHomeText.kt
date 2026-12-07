package com.nfcalarmclock.alarm.options.googlehome

import android.content.Context
import com.nfcalarmclock.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Text of Google Home actions, shared by the dialog and the notifications.
 */
object NacGoogleHomeText
{

	/**
	 * Get the summary of an action, e.g. "On · Cool · 22°C".
	 */
	fun getSummary(context: Context, action: NacGoogleHomeAction, useFahrenheit: Boolean): String
	{
		// Build the parts
		val parts = buildList {
			if (action.power != NacGoogleHomePower.UNCHANGED) add(getPowerName(context, action.power))
			if (action.mode != NacGoogleHomeMode.UNCHANGED) add(getModeName(context, action.mode))
			action.temperatureC?.let { add(formatTemperature(it, useFahrenheit)) }
			action.fanSpeed?.let { v ->
				val speed = action.fanSpeeds?.firstOrNull { it.value == v } ?: NacGoogleHomeFanSpeed(v)
				add(context.getString(R.string.message_google_home_fan_summary, getFanSpeedName(context, speed)))
			}
		}

		return if (parts.isEmpty())
		{
			context.getString(R.string.word_no_change)
		}
		else
		{
			parts.joinToString(" · ")
		}
	}

	/**
	 * Get the name of a power state.
	 */
	fun getPowerName(context: Context, power: NacGoogleHomePower): String
	{
		return when (power)
		{
			NacGoogleHomePower.UNCHANGED -> context.getString(R.string.word_no_change)
			NacGoogleHomePower.ON -> context.getString(R.string.word_on)
			NacGoogleHomePower.OFF -> context.getString(R.string.word_off)
		}
	}

	/**
	 * Get the name of a mode.
	 */
	fun getModeName(context: Context, mode: NacGoogleHomeMode): String
	{
		return when (mode)
		{
			NacGoogleHomeMode.UNCHANGED -> context.getString(R.string.word_no_change)
			NacGoogleHomeMode.HEAT -> context.getString(R.string.word_heat)
			NacGoogleHomeMode.COOL -> context.getString(R.string.word_cool)
		}
	}

	/**
	 * Get the name of a fan speed: the device's own name, or the app's name of a
	 * standard fan mode.
	 */
	fun getFanSpeedName(context: Context, speed: NacGoogleHomeFanSpeed): String
	{
		// Device's own name
		if (speed.label.isNotEmpty())
		{
			return speed.label
		}

		return when (speed.value)
		{
			"Auto" -> context.getString(R.string.word_auto)
			"Low" -> context.getString(R.string.word_low)
			"Medium" -> context.getString(R.string.word_medium)
			"High" -> context.getString(R.string.word_high)
			else -> speed.value.removePrefix(NacGoogleHomeFanSpeed.CUSTOM_PREFIX)
		}
	}

	/**
	 * Format a temperature, in Fahrenheit or Celsius.
	 */
	fun formatTemperature(celsius: Float, useFahrenheit: Boolean): String
	{
		return if (useFahrenheit)
		{
			"${(celsius * 9f / 5f + 32f).roundToInt()}°F"
		}
		else
		{
			String.format(Locale.getDefault(), "%.1f°C", celsius)
		}
	}

}
