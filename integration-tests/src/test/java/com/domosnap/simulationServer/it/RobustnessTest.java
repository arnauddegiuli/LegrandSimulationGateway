package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.domosnap.simulationServer.MonitorSession;
import com.domosnap.simulationServer.Server;

/**
 * A client must never be able to kill a session or block the simulator: frame too long, monitor client that doesn't
 * read, client that doesn't open its session, inactive command session.
 */
class RobustnessTest {

	private static final int TIMEOUT_MS = 500;

	private static SimulatorFixture simulator;

	@BeforeAll
	static void start() throws Exception {
		System.setProperty(Server.HANDSHAKE_TIMEOUT_PROPERTY, String.valueOf(TIMEOUT_MS));
		System.setProperty(Server.COMMAND_SESSION_TIMEOUT_PROPERTY, String.valueOf(TIMEOUT_MS));
		simulator = new SimulatorFixture();
	}

	@AfterAll
	static void stop() {
		simulator.close();
		System.clearProperty(Server.HANDSHAKE_TIMEOUT_PROPERTY);
		System.clearProperty(Server.COMMAND_SESSION_TIMEOUT_PROPERTY);
	}

	// ------------------------------------------------------------------ Frame too long

	@Test
	void frameTooLongGetsNackAndSessionStaysOpen() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request("*#1*" + "1".repeat(5000) + "##"));
			assertEquals(List.of(NACK), command.request("*" + "1*".repeat(600) + "##"));
			assertEquals(ACK, last(command.request("*#1*12##")));
			assertFalse(command.isClosedByServer());
		}
	}

	@Test
	void frameOfTheMaximumLengthIsRead() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			String frame = "*#1*" + "1".repeat(1024 - 6) + "##"; // 1024 characters: read, then NACK (no such light)
			assertEquals(1024, frame.length());
			assertEquals(List.of(NACK), command.request(frame));
			assertEquals(ACK, last(command.request("*#1*12##")));
		}
	}

	// ------------------------------------------------------------------ Monitor client that doesn't read

	@Test
	void monitorClientThatDoesNotReadIsDisconnectedWithoutBlockingTheSender() throws Exception {
		CountDownLatch never = new CountDownLatch(1);
		// The first write (the ACK) passes, the next ones block as a client that doesn't read
		Writer blocking = new Writer() {
			private int writes;

			@Override
			public void write(char[] cbuf, int off, int len) throws IOException {
				if (writes++ > 0) {
					try {
						never.await();
					} catch (InterruptedException e) {
						throw new IOException(e);
					}
				}
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		MonitorSession session = new MonitorSession(new Socket(), new PrintWriter(blocking));
		session.start(ACK);

		assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
			for (int i = 0; i < MonitorSession.QUEUE_SIZE + 10; i++) {
				session.monitor("*1*1*12##");
			}
		}, "monitor() must never block");
		assertTrue(session.isStopped(), "the session of a client that doesn't follow is closed");
	}

	@Test
	void otherSessionsWorkWhileAMonitorClientDoesNotRead() throws Exception {
		try (Socket lazy = openMonitorWithoutReading();
				OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
				for (int i = 0; i < 40; i++) {
					assertEquals(25 + 1, command.request("*#18*5101*511#11#25##").size());
				}
			});
			assertEquals(40 * 25, monitor.readFor(1000).size(), "the other monitor gets every frame");
		}
	}

	/**
	 * A monitor session (authenticated) whose client never reads anything after the ACK.
	 */
	private static Socket openMonitorWithoutReading() throws IOException {
		Socket socket = new Socket("127.0.0.1", simulator.port());
		socket.setReceiveBufferSize(1024);
		InputStream in = socket.getInputStream();
		readFrame(in); // *#*1##
		socket.getOutputStream().write("*99*1##".getBytes(StandardCharsets.US_ASCII));
		readFrame(in); // nonce
		socket.getOutputStream().write("*#25280520##".getBytes(StandardCharsets.US_ASCII));
		readFrame(in); // *#*1##
		return socket;
	}

	// ------------------------------------------------------------------ Handshake

	@Test
	void clientThatDoesNotOpenItsSessionIsDisconnected() throws Exception {
		try (Socket socket = new Socket("127.0.0.1", simulator.port())) {
			InputStream in = socket.getInputStream();
			assertEquals(ACK, readFrame(in));
			// Nothing sent: the server closes after the handshake timeout
			socket.setSoTimeout(5 * TIMEOUT_MS);
			assertEquals(NACK, readFrame(in));
			assertEquals(-1, in.read(), "connection closed");
		}
	}

	@Test
	void wrongPasswordGetsNackAndConnectionIsClosed() throws Exception {
		try (Socket socket = new Socket("127.0.0.1", simulator.port())) {
			socket.setSoTimeout(2000);
			InputStream in = socket.getInputStream();
			readFrame(in);
			socket.getOutputStream().write("*99*0##".getBytes(StandardCharsets.US_ASCII));
			readFrame(in); // nonce
			socket.getOutputStream().write("*#12345##".getBytes(StandardCharsets.US_ASCII));
			assertEquals(NACK, readFrame(in));
			assertEquals(-1, in.read(), "connection closed");
		}
	}

	@Test
	void unknownSessionTypeGetsNackAndConnectionIsClosed() throws Exception {
		try (Socket socket = new Socket("127.0.0.1", simulator.port())) {
			socket.setSoTimeout(2000);
			InputStream in = socket.getInputStream();
			readFrame(in);
			socket.getOutputStream().write("*99*9##".getBytes(StandardCharsets.US_ASCII));
			assertEquals(NACK, readFrame(in));
			assertEquals(-1, in.read(), "connection closed");
		}
	}

	// ------------------------------------------------------------------ Inactive command session

	@Test
	void inactiveCommandSessionIsClosed() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(null, command.readFrame(4 * TIMEOUT_MS));
			assertTrue(command.isClosedByServer(), "closed after " + TIMEOUT_MS + " ms without any frame");
		}
	}

	@Test
	void activeCommandSessionStaysOpen() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			for (int i = 0; i < 6; i++) {
				assertEquals(ACK, last(command.request("*#1*12##")));
				command.readFrame(TIMEOUT_MS / 2); // wait, less than the timeout
			}
			assertFalse(command.isClosedByServer());
		}
	}

	@Test
	void monitorSessionIsNeverClosedForInactivity() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port())) {
			monitor.readFor(3 * TIMEOUT_MS);
			assertFalse(monitor.isClosedByServer());
			try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
				command.request("*1*1*12##");
			}
			assertEquals(List.of("*1*1*12##"), monitor.readFor(300));
		}
	}

	// ------------------------------------------------------------------ Helpers

	private static String readFrame(InputStream in) throws IOException {
		StringBuilder sb = new StringBuilder();
		int c;
		while ((c = in.read()) != -1) {
			sb.append((char) c);
			if (sb.length() > 2 && sb.charAt(sb.length() - 1) == '#' && sb.charAt(sb.length() - 2) == '#') {
				return sb.toString();
			}
		}
		return sb.length() == 0 ? null : sb.toString();
	}

	private static String last(List<String> frames) {
		return frames.isEmpty() ? null : frames.get(frames.size() - 1);
	}
}
