package com.nfcalarmclock.alarm.options.googlehome

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Power state to set on a Google Home device.
 */
enum class NacGoogleHomePower
{
	UNCHANGED,
	ON,
	OFF
}

/**
 * Thermostat/AC mode to set on a Google Home device.
 */
enum class NacGoogleHomeMode
{
	UNCHANGED,
	HEAT,
	COOL
}

/**
 * Fan speed of a device.
 *
 * @param value Value to set: a standard fan mode (Auto, Low, Medium, High), or
 *   [CUSTOM_PREFIX] and one of the device's own speed names.
 * @param label Name to show. Empty for the standard fan modes, which use the
 *   app's own names.
 */
data class NacGoogleHomeFanSpeed(
	val value: String,
	val label: String = ""
)
{

	companion object
	{

		/**
		 * Prefix of the device's own speed names.
		 */
		const val CUSTOM_PREFIX = "custom:"

	}

}

/**
 * Google Home device, as returned by the Home APIs.
 *
 * @param id Device ID.
 * @param name Device name.
 * @param room Room name, if any.
 * @param canPower Whether the device can be turned on/off.
 * @param canThermostat Whether the device has a thermostat (mode and temperature).
 * @param fanSpeeds Fan speeds of the device. Empty if it has no fan.
 */
data class NacGoogleHomeDevice(
	val id: String,
	val name: String,
	val room: String = "",
	val canPower: Boolean = false,
	val canThermostat: Boolean = false,
	val fanSpeeds: List<NacGoogleHomeFanSpeed> = emptyList()
)

/**
 * Action to run on a Google Home device.
 *
 * @param deviceId Device ID.
 * @param deviceName Device name, saved so it can be shown without the Home APIs.
 * @param canPower Whether the device can be turned on/off.
 * @param canThermostat Whether the device has a thermostat (mode and temperature).
 * @param power Power state to set.
 * @param mode Thermostat/AC mode to set.
 * @param temperatureC Temperature to set, in Celsius. Null to leave unchanged.
 * @param fanSpeeds Fan speeds of the device. Null if unknown, since older
 *   versions did not save them.
 * @param fanSpeed Fan speed to set, a value of [fanSpeeds]. Null to leave unchanged.
 * @param atAlarm Whether the action runs when the alarm goes off, instead of a
 *   set time before it.
 */
data class NacGoogleHomeAction(
	val deviceId: String,
	val deviceName: String,
	val canPower: Boolean = false,
	val canThermostat: Boolean = false,
	val power: NacGoogleHomePower = NacGoogleHomePower.UNCHANGED,
	val mode: NacGoogleHomeMode = NacGoogleHomeMode.UNCHANGED,
	val temperatureC: Float? = null,
	val fanSpeeds: List<NacGoogleHomeFanSpeed>? = null,
	val fanSpeed: String? = null,
	val atAlarm: Boolean = false
)
{

	/**
	 * Whether the action will change anything or not.
	 */
	val hasChanges: Boolean
		get() = (power != NacGoogleHomePower.UNCHANGED)
			|| (mode != NacGoogleHomeMode.UNCHANGED)
			|| (temperatureC != null)
			|| (fanSpeed != null)

	/**
	 * Convert to a JSON object.
	 */
	fun toJson(): JSONObject
	{
		return JSONObject()
			.put(KEY_DEVICE_ID, deviceId)
			.put(KEY_DEVICE_NAME, deviceName)
			.put(KEY_CAN_POWER, canPower)
			.put(KEY_CAN_THERMOSTAT, canThermostat)
			.put(KEY_POWER, power.name)
			.put(KEY_MODE, mode.name)
			.apply {
				if (temperatureC != null)
				{
					put(KEY_TEMPERATURE_C, temperatureC.toDouble())
				}

				if (fanSpeeds != null)
				{
					put(KEY_FAN_SPEEDS, JSONArray().apply {
						fanSpeeds.forEach { put(JSONObject().put(KEY_VALUE, it.value).put(KEY_LABEL, it.label)) }
					})
				}

				if (fanSpeed != null)
				{
					put(KEY_FAN_SPEED, fanSpeed)
				}

				if (atAlarm)
				{
					put(KEY_AT_ALARM, true)
				}
			}
	}

	companion object
	{

		private const val KEY_DEVICE_ID = "device_id"
		private const val KEY_DEVICE_NAME = "device_name"
		private const val KEY_CAN_POWER = "can_power"
		private const val KEY_CAN_THERMOSTAT = "can_thermostat"
		private const val KEY_POWER = "power"
		private const val KEY_MODE = "mode"
		private const val KEY_TEMPERATURE_C = "temperature_c"
		private const val KEY_FAN_SPEEDS = "fan_speeds"
		private const val KEY_FAN_SPEED = "fan_speed"
		private const val KEY_VALUE = "value"
		private const val KEY_LABEL = "label"
		private const val KEY_AT_ALARM = "at_alarm"

		/**
		 * Lowest temperature that can be selected. [Units: C]
		 */
		const val MIN_TEMPERATURE_C = 16f

		/**
		 * Highest temperature that can be selected. [Units: C]
		 */
		const val MAX_TEMPERATURE_C = 30f

		/**
		 * Build an action from a device. Turns the device on before the alarm, and
		 * off when the alarm goes off.
		 */
		fun fromDevice(device: NacGoogleHomeDevice, atAlarm: Boolean = false): NacGoogleHomeAction
		{
			val power = when
			{
				!device.canPower -> NacGoogleHomePower.UNCHANGED
				atAlarm -> NacGoogleHomePower.OFF
				else -> NacGoogleHomePower.ON
			}

			return NacGoogleHomeAction(
				deviceId = device.id,
				deviceName = device.name,
				canPower = device.canPower,
				canThermostat = device.canThermostat,
				power = power,
				fanSpeeds = device.fanSpeeds,
				atAlarm = atAlarm)
		}

		/**
		 * Parse a JSON object into an action.
		 */
		private fun fromJson(json: JSONObject): NacGoogleHomeAction
		{
			return NacGoogleHomeAction(
				deviceId = json.getString(KEY_DEVICE_ID),
				deviceName = json.optString(KEY_DEVICE_NAME),
				canPower = json.optBoolean(KEY_CAN_POWER),
				canThermostat = json.optBoolean(KEY_CAN_THERMOSTAT),
				power = enumValueOrDefault(json.optString(KEY_POWER), NacGoogleHomePower.UNCHANGED),
				mode = enumValueOrDefault(json.optString(KEY_MODE), NacGoogleHomeMode.UNCHANGED),
				temperatureC = if (json.has(KEY_TEMPERATURE_C)) json.getDouble(KEY_TEMPERATURE_C).toFloat() else null,
				fanSpeeds = json.optJSONArray(KEY_FAN_SPEEDS)?.let { array ->
					List(array.length()) { i ->
						val speed = array.getJSONObject(i)
						NacGoogleHomeFanSpeed(speed.getString(KEY_VALUE), speed.optString(KEY_LABEL))
					}
				},
				fanSpeed = if (json.has(KEY_FAN_SPEED)) json.getString(KEY_FAN_SPEED) else null,
				atAlarm = json.optBoolean(KEY_AT_ALARM))
		}

		/**
		 * Parse the JSON array saved in the alarm. Invalid JSON returns an empty list.
		 */
		fun listFromJson(json: String): List<NacGoogleHomeAction>
		{
			// Nothing saved
			if (json.isBlank())
			{
				return emptyList()
			}

			return try
			{
				val array = JSONArray(json)

				List(array.length()) { i -> fromJson(array.getJSONObject(i)) }
			}
			catch (_: JSONException)
			{
				emptyList()
			}
		}

		/**
		 * Convert a list of actions to a JSON array string, to save in the alarm.
		 */
		fun listToJson(actions: List<NacGoogleHomeAction>): String
		{
			// Nothing to save
			if (actions.isEmpty())
			{
				return ""
			}

			return JSONArray()
				.apply { actions.forEach { put(it.toJson()) } }
				.toString()
		}

		/**
		 * Get an enum value from its name, or a default if the name is unknown.
		 */
		private inline fun <reified T: Enum<T>> enumValueOrDefault(name: String, default: T): T
		{
			return enumValues<T>().firstOrNull { it.name == name } ?: default
		}

	}

}
