package com.nfcalarmclock.alarm.options.sinric

import android.content.Context
import android.os.SystemClock
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/**
 * Sinric Pro trigger: turns the user's Sinric Pro switch on, then off, so a Google
 * Home automation that starts when the switch turns on runs.
 */
object NacSinric
{

	/**
	 * How long the switch stays on. [Units: sec] The Sinric strings say "10 seconds" too.
	 */
	private const val ON_SECONDS = 10

	/**
	 * Longest a trigger may take. [Units: sec]
	 */
	const val TIMEOUT_SEC = 60

	/**
	 * Keys of the switch, from the settings.
	 */
	fun getKeys(sharedPreferences: NacSharedPreferences): NacSinricKeys
	{
		return NacSinricKeys(
			sharedPreferences.sinricAppKey,
			sharedPreferences.sinricAppSecret,
			sharedPreferences.sinricDeviceId)
	}

	/**
	 * Trigger the switch, and save the result in the logs.
	 *
	 * @return Why it failed, or null if it worked.
	 */
	suspend fun run(context: Context, alarm: NacAlarm?, trigger: NacSinricTrigger): String?
	{
		val keys = getKeys(NacSharedPreferences(context))
		val steps = Collections.synchronizedList(mutableListOf<String>())
		val start = SystemClock.elapsedRealtime()

		// Each step, with the time since the start
		val trace = { message: String ->
			val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0

			steps.add(String.format(Locale.US, "%.1fs  %s", seconds, message))
			NacLog.i("Sinric Pro: $message")
		}

		val error = keys.formatError() ?: try
		{
			val isFinished = withTimeoutOrNull(TIMEOUT_SEC * 1000L) {
				runInterruptible(Dispatchers.IO) {
					NacSinricClient(keys, hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(), trace = trace)
						.pulse(ON_SECONDS)
				}
				true
			}

			if (isFinished == true) null else "Timed out after $TIMEOUT_SEC s"
		}
		catch (e: NacSinricException)
		{
			e.message ?: "Failed"
		}
		catch (e: CancellationException)
		{
			throw e
		}
		catch (e: Exception)
		{
			NacLog.e("Sinric Pro: unexpected error", e)
			"Unexpected error: ${e.javaClass.simpleName}"
		}

		NacLog.i("Sinric Pro: ${error ?: "done"}")
		NacSinricRunLog.record(context, alarm, trigger, error == null, steps.toList(), error)

		return error
	}

}
