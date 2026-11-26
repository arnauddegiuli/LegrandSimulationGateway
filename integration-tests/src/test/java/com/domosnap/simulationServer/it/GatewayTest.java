package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;

/**
 * openwebnet-simulator-fixes.md fix 3 (send the values, not the request) and fix 4 (apply the time setting).
 */
class GatewayTest {

	private static final String TZ = "[01]\\d{2}";
	private static final String TIME = "\\d{2}\\*\\d{2}\\*\\d{2}\\*" + TZ;
	private static final String DATE = "0[0-6]\\*\\d{2}\\*\\d{2}\\*\\d{4}";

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
	@CsvSource(delimiter = '|', value = {
			"*#13**10## | *#13**10*192*168*1*35##",
			"*#13**11## | *#13**11*255*255*255*0##",
			"*#13**12## | *#13**12*0*3*80*164*49*144##",
			"*#13**15## | *#13**15*200##",
			"*#13**16## | *#13**16*2*0*50##",
			"*#13**23## | *#13**23*2*6*32##",
			"*#13**24## | *#13**24*2*16*2##",
	})
	void fixedValues(String request, String answer) throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(answer, ACK), command.request(request));
			assertEquals(List.of(answer), monitor.readFor(300));
			assertIsStatusFrameForTheEngine(answer);
		}
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"*#13**0##  | \\*#13\\*\\*0\\*" + TIME + "##",
			"*#13**1##  | \\*#13\\*\\*1\\*" + DATE + "##",
			"*#13**22## | \\*#13\\*\\*22\\*" + TIME + "\\*" + DATE + "##",
			"*#13**19## | \\*#13\\*\\*19\\*\\d+\\*\\d+\\*\\d+\\*\\d+##",
	})
	void clockValues(String request, String answer) throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			List<String> frames = command.request(request);
			assertEquals(2, frames.size(), frames.toString());
			assertTrue(frames.get(0).matches(answer), frames.get(0) + " doesn't match " + answer);
			assertEquals(ACK, frames.get(1));
			assertEquals(List.of(frames.get(0)), monitor.readFor(300));
			assertIsStatusFrameForTheEngine(frames.get(0));
		}
	}

	@Test
	void writeDateTimeChangesTheClock() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			// 26 November 2026 (a Thursday: 04), 19:29:33 GMT+1
			assertEquals(List.of(ACK), command.request("*#13**#22*19*29*33*001*04*26*11*2026##"));
			assertDateTime(command, LocalDateTime.of(2026, 11, 26, 19, 29, 33), "001", "04");

			// Only the time, GMT-5: the date stays
			assertEquals(List.of(ACK), command.request("*#13**#0*08*15*00*105##"));
			assertDateTime(command, LocalDateTime.of(2026, 11, 26, 8, 15, 0), "105", "04");

			// Only the date: 4 April 2027 (a Sunday: 00), the time stays
			assertEquals(List.of(ACK), command.request("*#13**#1*00*04*04*2027##"));
			assertDateTime(command, LocalDateTime.of(2027, 4, 4, 8, 15, 0), "105", "00");

			// The time and the date requests use the same clock
			List<String> time = command.request("*#13**0##");
			assertTrue(time.get(0).matches("\\*#13\\*\\*0\\*08\\*1[56]\\*\\d{2}\\*105##"), time.toString());
			assertEquals(List.of("*#13**1*00*04*04*2027##", ACK), command.request("*#13**1##"));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*#13**#22*25*29*33*001*04*26*11*2026##", // hour 25
			"*#13**#22*19*29*33*201*04*26*11*2026##", // wrong time zone
			"*#13**#22*19*29*33*001*04*31*11*2026##", // 31 November
			"*#13**#22*19*29*33*001*04*26*11##",      // missing year
			"*#13**#0*19*29##",                       // missing values
			"*#13**#15*4##",                          // the model can't be written
	})
	void wrongWriteGetsNack(String frame) throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request(frame));
		}
	}

	/**
	 * Read *#13**22## and check it is the expected date and time, give or take the seconds spent by the test.
	 */
	private static void assertDateTime(OpenWebNetClient command, LocalDateTime expected, String timeZone,
			String dayOfWeek) throws Exception {
		List<String> frames = command.request("*#13**22##");
		Matcher m = Pattern.compile("\\*#13\\*\\*22\\*(\\d{2})\\*(\\d{2})\\*(\\d{2})\\*(\\d{3})\\*(\\d{2})\\*(\\d{2})\\*(\\d{2})\\*(\\d{4})##")
				.matcher(frames.get(0));
		assertTrue(m.matches(), frames.toString());
		LocalDateTime read = LocalDateTime.of(Integer.parseInt(m.group(8)), Integer.parseInt(m.group(7)),
				Integer.parseInt(m.group(6)), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
				Integer.parseInt(m.group(3)));
		long delta = Duration.between(expected, read).getSeconds();
		assertTrue(delta >= 0 && delta <= 3, "expected " + expected + " but read " + read);
		assertEquals(timeZone, m.group(4));
		assertEquals(dayOfWeek, m.group(5));
	}

	/**
	 * The engine must read the answer as a dimension status of the gateway (empty where).
	 */
	private static void assertIsStatusFrameForTheEngine(String frame) throws Exception {
		CommandParser parser = CommandParser.parse(frame);
		assertEquals(CommandEnum.DIMENSION_STATUS, parser.getType(), frame);
		assertEquals("13", parser.getWho(), frame);
		assertEquals("", parser.getWhere(), frame);
	}
}
