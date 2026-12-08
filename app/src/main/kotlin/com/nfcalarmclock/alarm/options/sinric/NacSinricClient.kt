package com.nfcalarmclock.alarm.options.sinric

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Acts as a Sinric Pro switch for a moment: connects, checks the keys, reports a
 * power state, and disconnects. Sinric passes the change on to Google Home.
 *
 * Blocking. Plain Kotlin and Java only (no Android classes), so it can be checked
 * on the JVM.
 *
 * @param keys Keys of the switch.
 * @param host Sinric Pro server.
 * @param hostnameVerifier Extra check of the server name, on top of the TLS one.
 * @param trace Called with each step, for the logs. Never gets the secret.
 */
class NacSinricClient(
	private val keys: NacSinricKeys,
	private val host: String = HOST,
	private val hostnameVerifier: HostnameVerifier? = null,
	private val trace: (String) -> Unit)
{

	/**
	 * Random numbers for the WebSocket key, masks and reply tokens.
	 */
	private val random = SecureRandom()

	/**
	 * Whether the keys already worked once. Then silence from the server is a
	 * network problem, not a wrong key.
	 */
	private var isVerified = false

	/**
	 * Turn the switch on, wait, then off. If it is already on, it is turned off
	 * first, so Google Home sees it turn on.
	 */
	fun pulse(onSeconds: Int = 10)
	{
		// Turn on, unless it is on: then turn it off first
		val first = session { current ->
			if (current == STATE_ON)
			{
				trace("switch was On, sending Off first")
				STATE_OFF
			}
			else
			{
				STATE_ON
			}
		}

		if (first == STATE_ON)
		{
			Thread.sleep(SETTLE_MILLIS)

			// Sinric must have taken the off, or Google sees no change
			session { current ->

				if (current != STATE_OFF)
				{
					throw NacSinricException("Sinric did not take the Off (switch is $current)")
				}

				STATE_ON
			}
		}

		Thread.sleep(onSeconds * 1000L)

		// Turn off. Sinric must have taken the on
		session { current ->

			if (current != STATE_ON)
			{
				throw NacSinricException("Sinric did not take the On (switch is $current)")
			}

			STATE_OFF
		}
	}

	/**
	 * Report one power state.
	 *
	 * @return The state of the switch before.
	 */
	fun sendState(state: String): String
	{
		return session { state }
	}

	/**
	 * Connect, check the keys, read the state of the switch, send the state that
	 * [decide] returns, if any, and disconnect. Connecting is tried twice.
	 *
	 * @return The state of the switch before.
	 */
	private fun session(decide: (String) -> String?): String
	{
		var error: IOException? = null

		for (attempt in 1..CONNECT_ATTEMPTS)
		{
			if (attempt > 1)
			{
				trace("retry in ${RETRY_MILLIS / 1000} s")
				Thread.sleep(RETRY_MILLIS)
			}

			val socket = try
			{
				open()
			}
			catch (e: IOException)
			{
				trace("no connection: ${describe(e)}")
				error = e
				continue
			}

			socket.use {
				return try
				{
					talk(it, decide)
				}
				catch (e: IOException)
				{
					throw NacSinricException("Connection to Sinric Pro lost: ${describe(e)}")
				}
			}
		}

		throw NacSinricException("No connection to Sinric Pro: ${describe(error)}")
	}

	/**
	 * Open a TLS connection and upgrade it to a WebSocket.
	 */
	private fun open(): SSLSocket
	{
		trace("connect")

		// TCP, then TLS with the server name checked
		val raw = Socket()

		try
		{
			raw.connect(InetSocketAddress(host, PORT), TIMEOUT_MILLIS)
		}
		catch (e: IOException)
		{
			raw.close()
			throw e
		}

		val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
		val socket = factory.createSocket(raw, host, PORT, true) as SSLSocket

		try
		{
			socket.sslParameters = socket.sslParameters.apply {
				endpointIdentificationAlgorithm = "HTTPS"
				serverNames = listOf(SNIHostName(host))
			}
			socket.soTimeout = TIMEOUT_MILLIS
			socket.startHandshake()

			if ((hostnameVerifier != null) && !hostnameVerifier.verify(host, socket.session))
			{
				throw IOException("server name does not match $host")
			}

			upgrade(socket)
		}
		catch (e: IOException)
		{
			socket.close()
			throw e
		}

		return socket
	}

	/**
	 * WebSocket opening handshake, with the switch's headers.
	 */
	private fun upgrade(socket: SSLSocket)
	{
		val key = NacSinricProtocol.base64(ByteArray(16).also { random.nextBytes(it) })
		val request = "GET / HTTP/1.1\r\n" +
			"Host: $host\r\n" +
			"Upgrade: websocket\r\n" +
			"Connection: Upgrade\r\n" +
			"Sec-WebSocket-Key: $key\r\n" +
			"Sec-WebSocket-Version: 13\r\n" +
			"appkey: ${keys.appKey}\r\n" +
			"deviceids: ${keys.deviceId}\r\n" +
			"platform: Android\r\n" +
			"SDKVersion: nfc-alarm-clock\r\n" +
			"mac: 02:00:00:00:00:01\r\n" +
			"restoredevicestates: true\r\n" +
			"\r\n"

		socket.outputStream.write(request.toByteArray(Charsets.UTF_8))
		socket.outputStream.flush()

		// Status line and headers
		val lines = generateSequence { readLine(socket.inputStream) }
			.takeWhile { it.isNotEmpty() }
			.toList()
		val status = lines.firstOrNull().orEmpty()

		if (!status.startsWith("HTTP/1.1 101"))
		{
			throw IOException("server answered \"$status\"")
		}

		val accept = lines.firstOrNull { it.startsWith("Sec-WebSocket-Accept:", ignoreCase = true) }
			?.substringAfter(":")?.trim()
		val expected = NacSinricProtocol.base64(MessageDigest.getInstance("SHA-1")
			.digest((key + WEBSOCKET_GUID).toByteArray(Charsets.UTF_8)))

		if (accept != expected)
		{
			throw IOException("bad WebSocket handshake")
		}
	}

	/**
	 * Read the server time and the switch state, check the signature, answer,
	 * and send the state [decide] returns.
	 *
	 * @return The state of the switch before.
	 */
	private fun talk(socket: SSLSocket, decide: (String) -> String?): String
	{
		val input = BufferedInputStream(socket.inputStream)
		val output = socket.outputStream

		// Server time. Nothing comes when the App Key is wrong, or the network stalls
		var serverTime: Long? = null
		val timeDeadline = System.currentTimeMillis() + TIMEOUT_MILLIS

		while (serverTime == null)
		{
			val text = readText(socket, input, output, timeDeadline)
				?: throw NacSinricException(if (isVerified) "No answer from Sinric Pro"
					else "No answer from Sinric Pro (wrong App Key?)")

			serverTime = Regex("\"timestamp\"\\s*:\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toLong()
		}

		trace("server time $serverTime")

		// Current state of the switch, signed with the App Secret. Nothing comes
		// when the Device ID is wrong, or the network stalls
		var request: String? = null
		val stateDeadline = System.currentTimeMillis() + STATE_TIMEOUT_MILLIS

		while (request == null)
		{
			val text = readText(socket, input, output, stateDeadline)
				?: throw NacSinricException(if (isVerified) "No switch state from Sinric Pro"
					else "No switch state from Sinric Pro (wrong Device ID?)")
			val payload = NacSinricProtocol.rawPayload(text) ?: continue

			if ((NacSinricProtocol.field(payload, "type") == "request")
				&& (NacSinricProtocol.field(payload, "deviceId") == keys.deviceId))
			{
				request = text
			}
		}

		val payload = NacSinricProtocol.rawPayload(request)!!

		if (NacSinricProtocol.sign(keys.appSecret, payload) != NacSinricProtocol.field(request, "HMAC"))
		{
			throw NacSinricException("Wrong App Secret")
		}

		isVerified = true

		val current = NacSinricProtocol.field(payload, "state") ?: "unknown"

		trace("switch was $current")

		// Answer the request, like Sinric's own clients
		val answer = NacSinricProtocol.responsePayload(
			action = NacSinricProtocol.field(payload, "action") ?: "setPowerState",
			clientId = NacSinricProtocol.field(payload, "clientId").orEmpty(),
			createdAt = serverTime,
			deviceId = keys.deviceId,
			replyToken = NacSinricProtocol.field(payload, "replyToken").orEmpty(),
			valueJson = NacSinricProtocol.rawObject(payload, "value") ?: "{}")

		sendText(output, NacSinricProtocol.message(answer, NacSinricProtocol.sign(keys.appSecret, answer)))

		// Report the new state
		val next = decide(current)

		if (next != null)
		{
			val event = NacSinricProtocol.eventPayload(keys.deviceId, next, serverTime, newReplyToken())

			sendText(output, NacSinricProtocol.message(event, NacSinricProtocol.sign(keys.appSecret, event)))
			trace("sent $next")
			Thread.sleep(SETTLE_MILLIS)
		}

		// Close
		try
		{
			sendFrame(output, OPCODE_CLOSE, byteArrayOf(0x03, 0xE8.toByte()))
		}
		catch (e: IOException)
		{
		}

		return current
	}

	/**
	 * Next text message, or null if none comes before the deadline. Answers pings.
	 */
	private fun readText(socket: SSLSocket, input: InputStream, output: OutputStream, deadline: Long): String?
	{
		val text = StringBuilder()

		while (true)
		{
			val left = deadline - System.currentTimeMillis()

			if (left <= 0)
			{
				return null
			}

			socket.soTimeout = left.toInt()

			val b0 = try
			{
				input.read()
			}
			catch (e: SocketTimeoutException)
			{
				return null
			}

			if (b0 < 0)
			{
				throw IOException("closed by the server")
			}

			val b1 = readByte(input)
			val opcode = b0 and 0x0F
			val isFinal = (b0 and 0x80) != 0
			var length = (b1 and 0x7F).toLong()

			if (length == 126L)
			{
				length = ((readByte(input) shl 8) or readByte(input)).toLong()
			}
			else if (length == 127L)
			{
				length = (0 until 8).fold(0L) { acc, _ -> (acc shl 8) or readByte(input).toLong() }
			}

			if (length > MAX_MESSAGE_BYTES)
			{
				throw IOException("message too large")
			}

			val mask = if ((b1 and 0x80) != 0) ByteArray(4) { readByte(input).toByte() } else null
			val data = ByteArray(length.toInt()) { i ->
				val b = readByte(input)
				(if (mask == null) b else b xor mask[i % 4].toInt()).toByte()
			}

			when (opcode)
			{
				OPCODE_TEXT, OPCODE_CONTINUATION ->
				{
					text.append(String(data, Charsets.UTF_8))

					if (isFinal)
					{
						return text.toString()
					}
				}

				OPCODE_PING -> sendFrame(output, OPCODE_PONG, data)
				OPCODE_CLOSE -> throw IOException("closed by the server")
			}
		}
	}

	/**
	 * Send a text message.
	 */
	private fun sendText(output: OutputStream, text: String)
	{
		sendFrame(output, OPCODE_TEXT, text.toByteArray(Charsets.UTF_8))
	}

	/**
	 * Send a frame, masked.
	 */
	private fun sendFrame(output: OutputStream, opcode: Int, data: ByteArray)
	{
		val mask = ByteArray(4).also { random.nextBytes(it) }

		output.write(NacSinricProtocol.encodeFrame(opcode, data, mask))
		output.flush()
	}

	/**
	 * Reply token of an event: milliseconds and 9 random letters or digits.
	 */
	private fun newReplyToken(): String
	{
		val chars = "abcdefghijklmnopqrstuvwxyz0123456789"

		return "${System.currentTimeMillis()}-" + (1..9).map { chars[random.nextInt(chars.length)] }.joinToString("")
	}

	companion object
	{

		/**
		 * Sinric Pro server.
		 */
		const val HOST = "ws.sinric.pro"

		/**
		 * States of the switch.
		 */
		const val STATE_ON = "On"
		const val STATE_OFF = "Off"

		/**
		 * Server port.
		 */
		private const val PORT = 443

		/**
		 * Time to connect, and to wait for the server time.
		 */
		private const val TIMEOUT_MILLIS = 10_000

		/**
		 * Time to wait for the state of the switch, after the server time.
		 */
		private const val STATE_TIMEOUT_MILLIS = 5_000

		/**
		 * Time to give the server after sending a state.
		 */
		private const val SETTLE_MILLIS = 2_000L

		/**
		 * Tries to connect, and the wait between them.
		 */
		private const val CONNECT_ATTEMPTS = 2
		private const val RETRY_MILLIS = 5_000L

		/**
		 * Largest message accepted from the server.
		 */
		private const val MAX_MESSAGE_BYTES = 1_000_000L

		/**
		 * WebSocket constants.
		 */
		private const val WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
		private const val OPCODE_CONTINUATION = 0x0
		private const val OPCODE_TEXT = 0x1
		private const val OPCODE_CLOSE = 0x8
		private const val OPCODE_PING = 0x9
		private const val OPCODE_PONG = 0xA

		/**
		 * One byte, or an error at the end of the stream.
		 */
		private fun readByte(input: InputStream): Int
		{
			val b = input.read()

			if (b < 0)
			{
				throw IOException("closed by the server")
			}

			return b
		}

		/**
		 * One line of the HTTP answer, without the line end, or null at the end.
		 */
		private fun readLine(input: InputStream): String?
		{
			val line = StringBuilder()

			while (true)
			{
				val b = input.read()

				if (b < 0)
				{
					return if (line.isEmpty()) null else line.toString()
				}

				if (b == '\n'.code)
				{
					return line.toString().trimEnd('\r')
				}

				line.append(b.toChar())
			}
		}

		/**
		 * Short description of an error.
		 */
		private fun describe(e: Exception?): String
		{
			return when (e)
			{
				null -> "unknown error"
				is java.net.UnknownHostException -> "no internet or DNS (${e.message})"
				is SocketTimeoutException -> "timed out"
				else -> e.message ?: e.javaClass.simpleName
			}
		}

	}

}
