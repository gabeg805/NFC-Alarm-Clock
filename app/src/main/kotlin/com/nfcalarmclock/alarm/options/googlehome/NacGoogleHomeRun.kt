package com.nfcalarmclock.alarm.options.googlehome

import android.content.Context
import android.util.AtomicFile
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.NacCalendar
import com.nfcalarmclock.system.getDeviceProtectedStorageContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What started a set of Google Home actions.
 */
enum class NacGoogleHomeTrigger
{
	BEFORE_ALARM,
	AT_ALARM,
	TEST
}

/**
 * Result of one action.
 *
 * @param action The action.
 * @param isSuccess Whether every change of the action worked.
 * @param steps What was done, in order.
 * @param error Why it failed, or null.
 */
data class NacGoogleHomeResult(
	val action: NacGoogleHomeAction,
	val isSuccess: Boolean,
	val steps: List<String> = emptyList(),
	val error: String? = null
)
{

	companion object
	{

		/**
		 * Every action failed for the same reason.
		 */
		fun allFailed(actions: List<NacGoogleHomeAction>, error: String): List<NacGoogleHomeResult>
		{
			return actions.map { NacGoogleHomeResult(it, isSuccess = false, error = error) }
		}

	}

}

/**
 * One device of a run, as saved in the log.
 */
data class NacGoogleHomeRunDevice(
	val name: String,
	val summary: String,
	val isSuccess: Boolean,
	val steps: List<String>,
	val error: String?
)

/**
 * One set of actions that ran, as saved in the log.
 *
 * @param time When it finished. [Units: ms since epoch]
 * @param alarm Time and name of the alarm, e.g. "07:30 Work".
 */
data class NacGoogleHomeRun(
	val time: Long,
	val alarm: String,
	val trigger: NacGoogleHomeTrigger,
	val devices: List<NacGoogleHomeRunDevice>
)
{

	/**
	 * Number of devices that worked.
	 */
	val numSuccess: Int
		get() = devices.count { it.isSuccess }

	/**
	 * Whether every device worked.
	 */
	val isSuccess: Boolean
		get() = numSuccess == devices.size

	/**
	 * Convert to JSON.
	 */
	fun toJson(): JSONObject
	{
		return JSONObject()
			.put(KEY_TIME, time)
			.put(KEY_ALARM, alarm)
			.put(KEY_TRIGGER, trigger.name)
			.put(KEY_DEVICES, JSONArray().apply {
				devices.forEach { d ->
					put(JSONObject()
						.put(KEY_NAME, d.name)
						.put(KEY_SUMMARY, d.summary)
						.put(KEY_SUCCESS, d.isSuccess)
						.put(KEY_STEPS, JSONArray(d.steps))
						.put(KEY_ERROR, d.error ?: JSONObject.NULL))
				}
			})
	}

	companion object
	{

		private const val KEY_TIME = "time"
		private const val KEY_ALARM = "alarm"
		private const val KEY_TRIGGER = "trigger"
		private const val KEY_DEVICES = "devices"
		private const val KEY_NAME = "name"
		private const val KEY_SUMMARY = "summary"
		private const val KEY_SUCCESS = "ok"
		private const val KEY_STEPS = "steps"
		private const val KEY_ERROR = "error"

		/**
		 * Create from JSON. Null if it is not a valid run.
		 */
		fun fromJson(json: JSONObject): NacGoogleHomeRun?
		{
			return try
			{
				val devices = json.getJSONArray(KEY_DEVICES)

				NacGoogleHomeRun(
					time = json.getLong(KEY_TIME),
					alarm = json.optString(KEY_ALARM),
					trigger = NacGoogleHomeTrigger.valueOf(json.getString(KEY_TRIGGER)),
					devices = (0 until devices.length()).map { i ->
						val d = devices.getJSONObject(i)
						val steps = d.optJSONArray(KEY_STEPS) ?: JSONArray()

						NacGoogleHomeRunDevice(
							name = d.optString(KEY_NAME),
							summary = d.optString(KEY_SUMMARY),
							isSuccess = d.optBoolean(KEY_SUCCESS),
							steps = (0 until steps.length()).map { steps.optString(it) },
							error = if (d.isNull(KEY_ERROR)) null else d.optString(KEY_ERROR))
					})
			}
			catch (e: Exception)
			{
				null
			}
		}

	}

}

/**
 * Log of the Google Home runs. Always kept, even when debug mode is off.
 *
 * Saved in device protected storage, so runs before the phone is unlocked are
 * kept too.
 */
object NacGoogleHomeRunLog
{

	/**
	 * Most runs to keep.
	 */
	const val MAX_RUNS = 200

	/**
	 * Most steps to keep of each device.
	 */
	private const val MAX_STEPS = 40

	/**
	 * Most characters of a step or an error.
	 */
	private const val MAX_LENGTH = 1000

	/**
	 * Name of the log file.
	 */
	private const val FILE_NAME = "google_home_runs.json"

	/**
	 * Changes each time the log changes.
	 */
	private val _version = MutableStateFlow(0)
	val version: StateFlow<Int> = _version.asStateFlow()

	/**
	 * Get the log file.
	 */
	private fun getFile(context: Context): AtomicFile
	{
		val dir = getDeviceProtectedStorageContext(context).filesDir

		return AtomicFile(File(dir, FILE_NAME))
	}

	/**
	 * Get all runs, newest first.
	 */
	@Synchronized
	fun getAll(context: Context): List<NacGoogleHomeRun>
	{
		val file = getFile(context)

		if (!file.baseFile.exists())
		{
			return emptyList()
		}

		return try
		{
			val array = JSONArray(String(file.readFully(), Charsets.UTF_8))

			(0 until array.length()).mapNotNull { i ->
				array.optJSONObject(i)?.let { NacGoogleHomeRun.fromJson(it) }
			}
		}
		catch (e: Exception)
		{
			NacLog.e("Unable to read the Google Home log", e)
			emptyList()
		}
	}

	/**
	 * Add a run. Drops the oldest runs past the limit.
	 */
	@Synchronized
	fun add(context: Context, run: NacGoogleHomeRun)
	{
		val runs = (listOf(run) + getAll(context)).take(MAX_RUNS)

		write(context, runs)
	}

	/**
	 * Delete all runs.
	 */
	@Synchronized
	fun clear(context: Context)
	{
		getFile(context).delete()
		_version.value++
	}

	/**
	 * Save the results of a set of actions. Runs on the IO thread.
	 */
	suspend fun record(context: Context, alarm: NacAlarm?, trigger: NacGoogleHomeTrigger,
		results: List<NacGoogleHomeResult>) = withContext(Dispatchers.IO)
	{
		// Nothing ran
		if (results.isEmpty())
		{
			return@withContext
		}

		val useFahrenheit = NacSharedPreferences(context).shouldGoogleHomeUseFahrenheit
		val alarmName = alarm?.let {
			"${NacCalendar.getClockTime(context, it.hour, it.minute)} ${it.name}".trim()
		} ?: ""
		val devices = results.map { r ->
			NacGoogleHomeRunDevice(
				name = r.action.deviceName,
				summary = NacGoogleHomeText.getSummary(context, r.action, useFahrenheit),
				isSuccess = r.isSuccess,
				steps = r.steps.takeLast(MAX_STEPS).map { it.take(MAX_LENGTH) },
				error = r.error?.take(MAX_LENGTH))
		}

		try
		{
			add(context, NacGoogleHomeRun(System.currentTimeMillis(), alarmName, trigger, devices))
		}
		catch (e: Exception)
		{
			// The log must never stop the actions or the alarm
			NacLog.e("Unable to save the Google Home log", e)
		}
	}

	/**
	 * Write the runs to the file.
	 */
	private fun write(context: Context, runs: List<NacGoogleHomeRun>)
	{
		val file = getFile(context)
		val stream = file.startWrite()

		try
		{
			val json = JSONArray().apply { runs.forEach { put(it.toJson()) } }

			stream.write(json.toString().toByteArray(Charsets.UTF_8))
			file.finishWrite(stream)
		}
		catch (e: Exception)
		{
			file.failWrite(stream)
			throw e
		}

		_version.value++
	}

}
