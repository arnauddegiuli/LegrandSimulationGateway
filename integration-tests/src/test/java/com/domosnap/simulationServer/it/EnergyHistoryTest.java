package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;

/**
 * Energy history (doc/WHO_18.pdf §5.1.3 to §5.1.6, §5.2.17, §5.2.19 to §5.2.22), with a fixed clock:
 * Thursday 26 November 2026, 19:30 (Paris). All the values must be consistent.
 */
class EnergyHistoryTest {

	private static final Clock CLOCK = Clock.fixed(
			ZonedDateTime.of(2026, 11, 26, 19, 30, 0, 0, ZoneId.of("Europe/Paris")).toInstant(),
			ZoneId.of("Europe/Paris"));
	/** Totalizer base of the counter 5101 in energy.properties: energy before 2026. */
	private static final long TOTALIZER_BASE = 2005412;

	private static SimulatorFixture simulator;

	@BeforeAll
	static void start() throws Exception {
		simulator = new SimulatorFixture(CLOCK);
	}

	@AfterAll
	static void stop() {
		simulator.close();
	}

	// ------------------------------------------------------------------ 511: request (§5.2.17)

	@Test
	void dayOnHourlyBasis() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			List<String> frames = command.request("*#18*5101*511#11#25##");
			assertEquals(26, frames.size(), frames.toString());
			assertEquals(ACK, frames.get(25));
			long[] values = tags(frames.subList(0, 25), "511#11#25", 25);
			long sum = 0;
			for (int tag = 1; tag <= 24; tag++) {
				assertTrue(values[tag] > 0, "hour " + tag + ": " + frames);
				sum += values[tag];
			}
			assertEquals(sum, values[25], "tag 25 = total of the day");

			// Also on the monitor, without the ACK
			assertEquals(frames.subList(0, 25), monitor.readFor(500));
			assertIsStatusFrameForTheEngine(frames.get(0), "511", List.of("11", "25"));
		}
	}

	@Test
	void todayOnHourlyBasisStopsAtTheCurrentHour() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long[] values = tags(command.request("*#18*5101*511#11#26##"), "511#11#26", 25);
			for (int tag = 1; tag <= 19; tag++) {
				assertTrue(values[tag] > 0, "hour " + tag);
			}
			assertTrue(values[20] > 0, "19h-20h: half of the hour"); // 19:30
			for (int tag = 21; tag <= 24; tag++) {
				assertEquals(0, values[tag], "hour " + tag + " is in the future");
			}
			assertEquals(value(command, "*#18*5101*54##"), values[25], "total of today = 54");
		}
	}

	@Test
	void dayAfterTodayIsInThePreviousYear() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long[] day = tags(command.request("*#18*5101*511#12#25##"), "511#12#25", 25);
			for (int tag = 1; tag <= 24; tag++) {
				assertTrue(day[tag] > 0, "hour " + tag);
			}
			monitor.readFor(300);

			// 25 December 2025 in the previous year (510 -> 514)
			assertEquals(List.of(ACK), command.request("*18*510#12*5101##"));
			long[] lastYear = tags(monitor.readFor(500), "514#12", 31);
			assertEquals(day[25], lastYear[25]);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*#18*5101*511#13#1##",  // month 13
			"*#18*5101*511#0#1##",   // month 0
			"*#18*5101*511#2#30##",  // 30 February
			"*#18*5101*511#2#29##",  // 2026 and 2025 are not leap years
			"*#18*5101*511#11#31##", // 31 November
			"*#18*5101*511#11##",    // no day
			"*#18*5199*511#11#25##", // unknown counter
			"*#18*5101*52#26#12##",  // month in the future
			"*#18*5101*52#26#13##",  // month 13
			"*#18*5101*52#100#1##",  // year not on 2 digits
			"*#18*5101*52#26##",     // no month
	})
	void wrongHistoryRequestGetsNack(String frame) throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request(frame));
		}
	}

	// ------------------------------------------------------------------ Commands 57 / 58 / 59 / 510 (§5.1.3 to §5.1.6)

	@Test
	void command57SendsTheDayOnTheMonitor() throws Exception {
		List<String> request;
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			request = command.request("*#18*5101*511#11#25##");
		}
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(ACK), command.request("*18*57#11#25*5101##"));
			assertEquals(request.subList(0, 25), monitor.readFor(500), "same frames as the 511 request");
		}
	}

	@Test
	void command58SendsTheMonthlyAverageOnTheMonitor() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(ACK), command.request("*18*58#11*5101##"));
			List<String> frames = monitor.readFor(500);
			assertEquals(25, frames.size(), frames.toString());
			long[] values = tags(frames, "512#11", 25);
			long sum = 0;
			for (int tag = 1; tag <= 24; tag++) {
				assertTrue(values[tag] > 0, "hour " + tag);
				sum += values[tag];
			}
			assertEquals(sum, values[25], "tag 25 = average of a day");
			assertIsStatusFrameForTheEngine(frames.get(0), "512", List.of("11"));
		}
	}

	@Test
	void command59SendsTheDaysOfTheMonthOnTheMonitor() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long day25 = tags(command.request("*#18*5101*511#11#25##"), "511#11#25", 25)[25];
			long today = value(command, "*#18*5101*54##");
			long month = value(command, "*#18*5101*53##");
			long month52 = value(command, "*#18*5101*52#26#11##");
			monitor.readFor(300);

			assertEquals(List.of(ACK), command.request("*18*59#11*5101##"));
			List<String> frames = monitor.readFor(500);
			assertEquals(30, frames.size(), "one frame per day of November: " + frames);
			long[] days = tags(frames, "513#11", 30);
			long sum = 0;
			for (int day = 1; day <= 30; day++) {
				sum += days[day];
			}
			assertEquals(day25, days[25], "513 day 25 = 511 total of the 25th");
			assertEquals(today, days[26], "513 today = 54");
			for (int day = 27; day <= 30; day++) {
				assertEquals(0, days[day], "day " + day + " is in the future");
			}
			assertEquals(month, sum, "sum of the days = 53");
			assertEquals(month, month52, "53 = 52 of the current month");
			assertIsStatusFrameForTheEngine(frames.get(0), "513", List.of("11"));
		}
	}

	@Test
	void command510SendsThePreviousYearOnTheMonitor() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long month52 = value(command, "*#18*5101*52#25#11##");
			monitor.readFor(300);

			assertEquals(List.of(ACK), command.request("*18*510#11*5101##"));
			List<String> frames = monitor.readFor(500);
			long[] days = tags(frames, "514#11", 30);
			long sum = 0;
			for (int day = 1; day <= 30; day++) {
				assertTrue(days[day] > 0, "day " + day);
				sum += days[day];
			}
			assertEquals(month52, sum, "sum of the days of November 2025 = 52#25#11");
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*18*57#2#30*5101##",   // 30 February
			"*18*57#11*5101##",     // no day
			"*18*58#13*5101##",     // month 13
			"*18*59#0*5101##",      // month 0
			"*18*510#11#1*5101##",  // one parameter too many
			"*18*59#11*5199##",     // unknown counter
	})
	void wrongHistoryCommandGetsNack(String frame) throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request(frame));
		}
	}

	// ------------------------------------------------------------------ Totalizers (§5.2.19 to §5.2.22)

	@Test
	void totalizerIsTheBasePlusTheMonthsOfTheYear() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long year = 0;
			for (int m = 1; m <= 11; m++) {
				year += value(command, "*#18*5101*52#26#" + m + "##");
			}
			assertEquals(TOTALIZER_BASE + year, value(command, "*#18*5101*51##"));
		}
	}

	@Test
	void countersHaveDifferentConsumptions() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long c1 = value(command, "*#18*5101*52#26#10##");
			long c2 = value(command, "*#18*5102*52#26#10##");
			assertTrue(c1 > 0 && c2 > 0 && c1 != c2, c1 + " / " + c2);
		}
	}

	@Test
	void activePowerIsTheConsumptionOfTheCurrentHour() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			long hour = 2 * tags(command.request("*#18*5101*511#11#26##"), "511#11#26", 25)[20]; // half hour elapsed
			long power = value(command, "*#18*5101*113##");
			assertTrue(power >= hour * 0.8 && power <= hour * 1.2, "power " + power + " for an hour of " + hour + " Wh");
		}
	}

	// ------------------------------------------------------------------ Helpers

	/**
	 * @return the values of the frames *#18*5101*<dimension>*<tag>*<value>##, by tag (index 0 not used)
	 */
	private static long[] tags(List<String> frames, String dimension, int maxTag) {
		long[] values = new long[maxTag + 1];
		List<Integer> seen = new ArrayList<>();
		Pattern p = Pattern.compile("\\*#18\\*5101\\*" + Pattern.quote(dimension) + "\\*(\\d+)\\*(\\d+)##");
		for (String frame : frames) {
			if (ACK.equals(frame)) {
				continue;
			}
			Matcher m = p.matcher(frame);
			assertTrue(m.matches(), frame + " is not a " + dimension + " frame");
			int tag = Integer.parseInt(m.group(1));
			seen.add(tag);
			values[tag] = Long.parseLong(m.group(2));
		}
		List<Integer> expected = new ArrayList<>();
		for (int tag = 1; tag <= maxTag; tag++) {
			expected.add(tag);
		}
		assertEquals(expected, seen, "tags of " + dimension);
		return values;
	}

	/**
	 * @return the value of a request with one answer *#18*5101*<dimension>*<value>##
	 */
	private static long value(OpenWebNetClient command, String request) throws Exception {
		List<String> frames = command.request(request);
		assertEquals(2, frames.size(), request + " -> " + frames);
		assertEquals(ACK, frames.get(1));
		String frame = frames.get(0);
		return Long.parseLong(frame.substring(frame.lastIndexOf('*') + 1, frame.length() - 2));
	}

	private static void assertIsStatusFrameForTheEngine(String frame, String dimension, List<String> params)
			throws Exception {
		CommandParser parser = CommandParser.parse(frame);
		assertEquals(CommandEnum.DIMENSION_STATUS, parser.getType(), frame);
		assertEquals(dimension, parser.getDimension(), frame);
		assertEquals(params, parser.getDimensionParams(), frame);
	}
}
