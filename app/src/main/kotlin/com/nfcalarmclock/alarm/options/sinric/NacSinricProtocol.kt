package com.nfcalarmclock.alarm.options.sinric

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Keys of a Sinric Pro switch.
 *
 * Plain Kotlin and Java only (no Android classes), so it can be checked on the JVM.
 */
data class NacSinricKeys(
	val appKey: String,
	val appSecret: String,
	val deviceId: String)
{

	/**
	 * What is wrong with the keys, or null if they look right.
	 */
	fun formatError(): String?
	{
		return when
		{
			appKey.isBlank() -> "App Key is not set"
			!APP_KEY_FORMAT.matches(appKey) -> "App Key must look like xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
			appSecret.isBlank() -> "App Secret is not set"
			appSecret.length < MIN_SECRET_LENGTH -> "App Secret is too short"
			deviceId.isBlank() -> "Device ID is not set"
			!DEVICE_ID_FORMAT.matches(deviceId) -> "Device ID must be 24 letters and digits (0-9, a-f)"
			else -> null
		}
	}

	/**
	 * Never show the secret.
	 */
	override fun toString(): String = "NacSinricKeys(appKey=$appKey, deviceId=$deviceId)"

	companion object
	{

		/**
		 * Format of an App Key: a UUID.
		 */
		private val APP_KEY_FORMAT = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

		/**
		 * Format of a Device ID: 24 hex digits.
		 */
		private val DEVICE_ID_FORMAT = Regex("[0-9a-fA-F]{24}")

		/**
		 * Shortest App Secret.
		 */
		private const val MIN_SECRET_LENGTH = 32

	}

}

/**
 * Error for the user: what went wrong, in a few words.
 */
class NacSinricException(message: String)
	: Exception(message)

/**
 * Messages and WebSocket frames of the Sinric Pro device protocol.
 */
object NacSinricProtocol
{

	/**
	 * Base64 alphabet (standard, with padding).
	 */
	private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

	/**
	 * Standard base64, with padding. Not java.util.Base64, which needs API 26.
	 */
	fun base64(data: ByteArray): String
	{
		val out = StringBuilder((data.size + 2) / 3 * 4)

		for (i in data.indices step 3)
		{
			val b0 = data[i].toInt() and 0xFF
			val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
			val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
			val n = (b0 shl 16) or (b1 shl 8) or b2

			out.append(BASE64[(n shr 18) and 0x3F])
			out.append(BASE64[(n shr 12) and 0x3F])
			out.append(if (i + 1 < data.size) BASE64[(n shr 6) and 0x3F] else '=')
			out.append(if (i + 2 < data.size) BASE64[n and 0x3F] else '=')
		}

		return out.toString()
	}

	/**
	 * Signature of a payload: base64 of its HMAC-SHA256, keyed with the App Secret.
	 */
	fun sign(secret: String, payload: String): String
	{
		val mac = Mac.getInstance("HmacSHA256")

		mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))

		return base64(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
	}

	/**
	 * Payload of an event saying the switch was turned on or off.
	 */
	fun eventPayload(deviceId: String, state: String, createdAt: Long, replyToken: String): String
	{
		return """{"action":"setPowerState","cause":{"type":"PHYSICAL_INTERACTION"},"createdAt":$createdAt,""" +
			""""deviceId":"$deviceId","replyToken":"$replyToken","type":"event","value":{"state":"$state"}}"""
	}

	/**
	 * Payload of the answer to a request from the server.
	 */
	fun responsePayload(action: String, clientId: String, createdAt: Long, deviceId: String,
		replyToken: String, valueJson: String): String
	{
		return """{"action":"$action","clientId":"$clientId","createdAt":$createdAt,"deviceId":"$deviceId",""" +
			""""message":"OK","replyToken":"$replyToken","success":true,"type":"response","value":$valueJson}"""
	}

	/**
	 * Full message: header, payload and its signature.
	 */
	fun message(payload: String, signature: String): String
	{
		return """{"header":{"payloadVersion":2,"signatureVersion":1},"payload":$payload,"signature":{"HMAC":"$signature"}}"""
	}

	/**
	 * Payload of a message, exactly as received, since the signature covers those bytes.
	 */
	fun rawPayload(message: String): String?
	{
		val key = "\"payload\":"
		val start = message.indexOf(key)
		val end = message.lastIndexOf(",\"signature\"")

		return if ((start < 0) || (end <= start)) null else message.substring(start + key.length, end)
	}

	/**
	 * String value of the first field with this name, or null.
	 */
	fun field(json: String, name: String): String?
	{
		return Regex("\"${Regex.escape(name)}\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)
	}

	/**
	 * Object value of the first field with this name, as raw JSON, or null.
	 */
	fun rawObject(json: String, name: String): String?
	{
		val match = Regex("\"${Regex.escape(name)}\"\\s*:\\s*\\{").find(json) ?: return null
		val start = match.range.last
		var depth = 0
		var inString = false

		for (i in start until json.length)
		{
			val c = json[i]

			if ((c == '"') && (json[i - 1] != '\\'))
			{
				inString = !inString
			}
			else if (!inString && (c == '{'))
			{
				depth++
			}
			else if (!inString && (c == '}'))
			{
				depth--

				if (depth == 0)
				{
					return json.substring(start, i + 1)
				}
			}
		}

		return null
	}

	/**
	 * WebSocket frame from the client: final, masked.
	 */
	fun encodeFrame(opcode: Int, data: ByteArray, mask: ByteArray): ByteArray
	{
		val header = when
		{
			data.size < 126 -> byteArrayOf((0x80 or opcode).toByte(), (0x80 or data.size).toByte())
			data.size <= 0xFFFF -> byteArrayOf((0x80 or opcode).toByte(), (0x80 or 126).toByte(),
				(data.size shr 8).toByte(), data.size.toByte())
			else -> byteArrayOf((0x80 or opcode).toByte(), (0x80 or 127).toByte()) +
				ByteArray(8) { i -> (data.size.toLong() shr (8 * (7 - i))).toByte() }
		}
		val masked = ByteArray(data.size) { i -> (data[i].toInt() xor mask[i % 4].toInt()).toByte() }

		return header + mask + masked
	}

}
