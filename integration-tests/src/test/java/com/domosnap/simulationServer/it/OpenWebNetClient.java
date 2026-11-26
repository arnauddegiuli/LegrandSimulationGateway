package com.domosnap.simulationServer.it;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal OpenWebNet client for the tests: one authenticated command or monitor session on a real socket.
 */
class OpenWebNetClient implements AutoCloseable {

	static final String ACK = "*#*1##";
	static final String NACK = "*#*0##";
	private static final String COMMAND_SESSION = "*99*0##";
	private static final String MONITOR_SESSION = "*99*1##";
	/** Answer to the nonce of the simulator (password 12345). */
	private static final String PASSWORD = "*#25280520##";

	private final Socket socket;
	private final InputStream in;
	private final OutputStream out;
	private final StringBuilder pending = new StringBuilder();
	private boolean closedByServer;

	private OpenWebNetClient(int port, String sessionType) throws IOException {
		socket = new Socket("127.0.0.1", port);
		in = socket.getInputStream();
		out = socket.getOutputStream();
		expect(ACK);
		send(sessionType);
		readFrame(2000); // nonce
		send(PASSWORD);
		// A monitor session can get frames before its ACK: skip them
		String frame;
		do {
			frame = readFrame(2000);
		} while (frame != null && !ACK.equals(frame));
		if (frame == null) {
			throw new IOException("No ACK at the end of the authentication");
		}
	}

	static OpenWebNetClient command(int port) throws IOException {
		return new OpenWebNetClient(port, COMMAND_SESSION);
	}

	static OpenWebNetClient monitor(int port) throws IOException {
		return new OpenWebNetClient(port, MONITOR_SESSION);
	}

	private void expect(String frame) throws IOException {
		String read = readFrame(2000);
		if (!frame.equals(read)) {
			throw new IOException("Expected " + frame + " but got " + read);
		}
	}

	void send(String frame) throws IOException {
		out.write(frame.getBytes(StandardCharsets.US_ASCII));
		out.flush();
	}

	/**
	 * Send a frame on a command session and read the answer, up to the ACK or NACK included.
	 * @return the frames, or the frames read before the timeout (no ACK / NACK at the end)
	 */
	List<String> request(String frame) throws IOException {
		send(frame);
		List<String> result = new ArrayList<>();
		String read;
		do {
			read = readFrame(2000);
			if (read != null) {
				result.add(read);
			}
		} while (read != null && !ACK.equals(read) && !NACK.equals(read));
		return result;
	}

	/**
	 * Read all the frames received during a delay (monitor session).
	 */
	List<String> readFor(long millis) throws IOException {
		List<String> result = new ArrayList<>();
		long end = System.currentTimeMillis() + millis;
		long remaining;
		while ((remaining = end - System.currentTimeMillis()) > 0) {
			String frame = readFrame(remaining);
			if (frame != null) {
				result.add(frame);
			}
		}
		return result;
	}

	/**
	 * @return the next frame, or null after the timeout or if the server closed the connection
	 */
	String readFrame(long timeoutMillis) throws IOException {
		long end = System.currentTimeMillis() + timeoutMillis;
		while (true) {
			int index = pending.indexOf("##");
			if (index >= 0) {
				String frame = pending.substring(0, index + 2);
				pending.delete(0, index + 2);
				return frame;
			}
			long remaining = end - System.currentTimeMillis();
			if (remaining <= 0 || closedByServer) {
				return null;
			}
			socket.setSoTimeout((int) Math.max(1, remaining));
			byte[] buffer = new byte[1024];
			try {
				int n = in.read(buffer);
				if (n < 0) {
					closedByServer = true;
				} else {
					pending.append(new String(buffer, 0, n, StandardCharsets.US_ASCII));
				}
			} catch (SocketTimeoutException e) {
				// loop: checks the timeout
			}
		}
	}

	/**
	 * @return true if the server closed the connection (only known after a read)
	 */
	boolean isClosedByServer() {
		return closedByServer;
	}

	@Override
	public void close() throws IOException {
		socket.close();
	}
}
