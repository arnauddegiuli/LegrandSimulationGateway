package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * openwebnet-simulator-fixes.md fix 2 (never close the session, never stay silent) and fix 5 (no ACK / NACK on the
 * monitor).
 */
class SessionTest {

	private static SimulatorFixture simulator;

	@BeforeAll
	static void start() throws Exception {
		simulator = new SimulatorFixture();
	}

	@AfterAll
	static void stop() {
		simulator.close();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*#1*99##",              // light that doesn't exist
			"*#99*1##",              // unknown WHO (status request)
			"*99*1*1##",             // unknown WHO (command)
			"*#18*51*113##",         // counter that doesn't exist
			"*#18*5199*113##",       // counter that doesn't exist
			"*#18*5101*999##",       // unknown dimension
			"*#18*5101*512#11##",    // 512 / 513 / 514: no request in the spec (commands 58 / 59 / 510)
			"*#18*5101*513#11##",
			"*#18*5101*514#11##",
			"*#18*5101*72#1##",      // totalizers: not supported
			"*18*75#1*5101##",       // reset totalizers: not supported
			"*#13**99##",            // unknown gateway dimension
			"*#13**15*200##",        // a status frame sent to the gateway
			"*1*1*##",               // wrong frame
			"*#1*a##",               // wrong frame
	})
	void unsupportedFrameGetsNackAndSessionStaysOpen(String frame) throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request(frame));
			assertFalse(command.isClosedByServer());
			// The session still works
			assertEquals(ACK, last(command.request("*#1*12##")));
		}
	}

	@Test
	void statusAnswerIsSentOnMonitorWithoutAck() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			List<String> answer = command.request("*#18*5101*113##");
			assertEquals(2, answer.size(), answer.toString());
			assertTrue(answer.get(0).matches("\\*#18\\*5101\\*113\\*\\d+##"), answer.toString());
			assertEquals(ACK, answer.get(1));

			assertEquals(List.of(answer.get(0)), monitor.readFor(500));
		}
	}

	@Test
	void nackIsNotSentOnMonitor() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request("*#18*51*113##"));
			assertEquals(List.of(NACK), command.request("*1*1*99##"));
			assertEquals(List.of(), monitor.readFor(500));
		}
	}

	@Test
	void lightCommandIsSentOnMonitor() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(ACK), command.request("*1*1*12##"));
			assertEquals(List.of("*1*1*12##", ACK), command.request("*#1*12##"));
			assertEquals(List.of(ACK), command.request("*1*0*12##"));
			assertEquals(List.of("*1*0*12##", ACK), command.request("*#1*12##"));

			assertEquals(List.of("*1*1*12##", "*1*1*12##", "*1*0*12##", "*1*0*12##"), monitor.readFor(500));
		}
	}

	private static String last(List<String> frames) {
		return frames.isEmpty() ? null : frames.get(frames.size() - 1);
	}
}
