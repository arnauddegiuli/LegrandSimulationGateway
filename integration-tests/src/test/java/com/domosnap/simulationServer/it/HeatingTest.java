package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;

/**
 * Heating adjustment (WHO 4), doc/WHO_4.pdf. A new simulator for each test.
 * <p>
 * Configuration: the zones 1 to 9 used by the engine tests; the zones added at the highest numbers: 98 (automatic
 * heating, 20.5°, set point 21°, knob +1, fan coil 1, heating valve on, probes 198 and 298, actuators 98#1 on and
 * 98#2 off) and 99 (automatic conditioning, 26°, set point 24°, knob -1, conditioning valve on, actuator 99#1
 * opened); central unit in heating mode, holiday deadline 31/12/2026 23:59.
 */
class HeatingTest {

	private SimulatorFixture simulator;
	private OpenWebNetClient monitor;
	private OpenWebNetClient command;

	@BeforeEach
	void start() throws Exception {
		simulator = new SimulatorFixture();
		monitor = OpenWebNetClient.monitor(simulator.port());
		command = OpenWebNetClient.command(simulator.port());
	}

	@AfterEach
	void stop() throws Exception {
		command.close();
		monitor.close();
		simulator.close();
	}

	// ------------------------------------------------------------------ Zones of the engine tests

	@Test
	void zonesOfTheEngineTests() throws Exception {
		List<String> general = command.request("*#4*0##");
		assertEquals(List.of("*#4*1*0*0200##", "*#4*1*12*0180*3##", "*4*1*1##", "*#4*1*13*11##", "*#4*1*14*0190*3##"),
				general.subList(0, 5), "zone 1: 20°, set point 19° - 1°, heating mode");
		assertEquals(9 * 5 + 2 * 5 + 1, general.size(), "zones 1 to 9, 98, 99, ACK");
		assertEquals(List.of("*#4*9*0*0220##", ACK), command.request("*#4*9*0##"));
		assertEquals(List.of("*#4*3*14*0190*3##", ACK), command.request("*#4*3*14##"));
		monitor.readFor(300);
		// The modes the engine sends: 1 (heating mode), 303, 202
		for (String mode : List.of("303", "202", "1")) {
			assertEquals(List.of(ACK), command.request("*4*" + mode + "*2##"));
			assertEquals("*4*" + mode + "*2##", command.request("*#4*2##").get(2));
		}
		assertEquals(List.of(ACK), command.request("*#4*1*#14*0215*1##"));
		assertEquals(List.of("*#4*1*14*0215*3##", ACK), command.request("*#4*1*14##"));
	}

	// ------------------------------------------------------------------ Zones (§1.4, §1.5)

	@Test
	void zoneStatus() throws Exception {
		// §1.5.6: measure, set point with the offset (21° + 1°), mode, offset, set point
		List<String> expected = List.of("*#4*98*0*0205##", "*#4*98*12*0220*3##", "*4*111*98##", "*#4*98*13*01##",
				"*#4*98*14*0210*3##");
		List<String> answer = command.request("*#4*98##");
		assertEquals(expected, answer.subList(0, 5));
		assertEquals(ACK, answer.get(5));
		assertEquals(expected, monitor.readFor(300));
	}

	@Test
	void zoneDimensions() throws Exception {
		assertEquals(List.of("*#4*98*0*0205##", ACK), command.request("*#4*98*0##"));
		assertEquals(List.of("*#4*98*11*1##", ACK), command.request("*#4*98*11##"));
		assertEquals(List.of("*#4*99*12*0230*3##", ACK), command.request("*#4*99*12##"), "24° - 1°");
		assertEquals(List.of("*#4*99*13*11##", ACK), command.request("*#4*99*13##"));
		assertEquals(List.of("*#4*99*14*0240*3##", ACK), command.request("*#4*99*14##"));
		assertEquals(List.of("*#4*98*19*0*1##", ACK), command.request("*#4*98*19##"));
		assertIsDimensionStatus("*#4*98*14*0210*3##", "14", 2);
	}

	@Test
	void manualSetPointViaTheCentralUnit() throws Exception {
		assertEquals(List.of(ACK), command.request("*#4*#98*#14*0225*1##"));
		assertEquals(List.of("*4*110*#98##", "*#4*98*14*0225*3##", "*#4*98*0*0205##"), monitor.readFor(300));
		assertEquals(List.of("*4*110*#98##", ACK), command.request("*#4*#98##"), "§1.7.1 mode via the central unit");
		assertEquals(List.of("*#4*98*14*0225*3##", ACK), command.request("*#4*98*14##"));
	}

	@Test
	void zoneModes() throws Exception {
		assertEquals(List.of(ACK), command.request("*4*303*98##"));
		assertEquals(List.of("*4*303*98##", "*#4*98*0*0205##"), monitor.readFor(300), "§1.4.3: mode and measure");
		for (String mode : List.of("303", "102", "202", "302", "103", "203", "111", "211", "311")) {
			assertEquals(List.of(ACK), command.request("*4*" + mode + "*98##"));
			assertEquals("*4*" + mode + "*98##", command.request("*#4*98##").get(2));
		}
	}

	@Test
	void localRelease() throws Exception {
		assertEquals(List.of(ACK), command.request("*4*40*98##"));
		assertEquals(List.of("*#4*98*13*00##", ACK), command.request("*#4*98*13##"));
		assertEquals(List.of("*#4*98*12*0210*3##", ACK), command.request("*#4*98*12##"));
	}

	@Test
	void probes() throws Exception {
		assertEquals(List.of("*#4*198*0*0212##", ACK), command.request("*#4*198*0##"));
		assertEquals(List.of("*#4*98*0*0205##", "*#4*198*0*0212##", "*#4*298*0*0198##", ACK),
				command.request("*#4*098*0##"), "all the probes of the zone, master first");
	}

	@Test
	void actuators() throws Exception {
		assertEquals(List.of("*#4*98#1*20*1##", ACK), command.request("*#4*98#1*20##"));
		assertEquals(List.of("*#4*98#1*20*1##", "*#4*98#2*20*0##", ACK), command.request("*#4*98#0*20##"));
		assertEquals(List.of("*#4*98#1*20*1##", "*#4*98#2*20*0##", "*#4*99#1*20*2##", ACK),
				command.request("*#4*0#0*20##"));
	}

	@Test
	void simulatedTemperatureAndKnob() throws Exception {
		assertEquals(List.of(ACK), command.request("*#4*98*#0*0230##"));
		assertEquals(List.of(ACK), command.request("*#4*98*#13*12##"));
		assertEquals(List.of("*#4*98*0*0230##", "*#4*98*13*12##", "*#4*98*12*0190*3##"), monitor.readFor(300));
	}

	// ------------------------------------------------------------------ Central unit (§1.6, §1.7)

	@Test
	void centralUnitMode() throws Exception {
		assertEquals(List.of("*4*1*#0##", ACK), command.request("*#4*#0##"));
		assertEquals(List.of(ACK), command.request("*4*303*#0##"));
		List<String> frames = monitor.readFor(300);
		assertEquals(List.of("*4*1*#0##", "*4*303*#0##", "*4*303*1##", "*#4*1*0*0200##"), frames.subList(0, 4),
				"the answer, the central unit, then each zone with its measure");
		assertEquals(List.of("*4*303*98##", "*#4*98*0*0205##", "*4*303*99##", "*#4*99*0*0260##"),
				frames.subList(frames.size() - 4, frames.size()));
		assertEquals(2 + 11 * 2, frames.size(), "11 zones: 1 to 9, 98, 99");
		assertEquals(List.of("*4*303*#0##", ACK), command.request("*#4*#0##"));
		assertEquals("*4*303*1##", command.request("*#4*1##").get(2), "the zones of the engine tests follow too");
	}

	@Test
	void programsScenariosAndHolidays() throws Exception {
		assertEquals(List.of(ACK), command.request("*4*1101*#0##"));
		assertEquals("*4*111*98##", command.request("*#4*98##").get(2), "heating program: automatic heating");
		assertEquals(List.of(ACK), command.request("*4*2205*#0##"));
		assertEquals("*4*211*98##", command.request("*#4*98##").get(2), "conditioning scenario");
		assertEquals(List.of(ACK), command.request("*4*13002#3103*#0##"));
		assertEquals(List.of("*4*13002#3103*#0##", ACK), command.request("*#4*#0##"));
		assertEquals("*4*102*98##", command.request("*#4*98##").get(2), "holiday: antifreeze");
		assertEquals(List.of(ACK), command.request("*4*3000*#0##"));
		assertEquals("*4*311*98##", command.request("*#4*98##").get(2), "end of the holidays: last program");
		assertIsStandardCommand("*4*13002#3103*#0##");
	}

	@Test
	void centralUnitManualSetPoint() throws Exception {
		assertEquals(List.of(ACK), command.request("*#4*#0*#14*0200*3##"));
		assertEquals(List.of("*4*310#0200*#0##", ACK), command.request("*#4*#0##"));
		assertEquals(List.of("*#4*99*14*0200*3##", ACK), command.request("*#4*99*14##"));
		assertEquals("*4*310*99##", command.request("*#4*99##").get(2));
	}

	@Test
	void holidayDeadline() throws Exception {
		assertEquals(List.of("*#4*#0*30*31*12*2026##", ACK), command.request("*#4*#0*30##"));
		assertEquals(List.of("*#4*#0*31*23*59##", ACK), command.request("*#4*#0*31##"));
		assertEquals(List.of(ACK), command.request("*#4*#0*#30*12*06*2027##"));
		assertEquals(List.of(ACK), command.request("*#4*#0*#31*08*30##"));
		assertEquals(List.of("*#4*#0*30*12*06*2027##", ACK), command.request("*#4*#0*30##"));
		assertEquals(List.of("*#4*#0*31*08*30##", ACK), command.request("*#4*#0*31##"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*#4*98*#14*0450*1##",       // set point > 40°
			"*#4*98*#14*0215*4##",       // unknown mode
			"*#4*98*#14*0215##",         // no mode
			"*4*999*98##",               // unknown what
			"*4*1104*#0##",              // program 4
			"*4*1217*#0##",              // scenario 17
			"*4*13002#4103*#0##",        // wrong program at the end of the holidays
			"*#4*#0*#30*1*6*2027##",     // date not on 2 digits
			"*#4*98*22##",               // split: not supported
			"*#4*98*99##",               // unknown dimension
			"*#4*13##",                  // zone that doesn't exist
			"*#4*311*0##",               // probe that doesn't exist
			"*#4*98#5*20##",             // actuator that doesn't exist
			"*#4*#98*#0*0230##",         // simulated temperature via the central unit
			"*#1004*#0*7##",             // diagnostic: not supported
	})
	void unsupportedGetsNack(String frame) throws Exception {
		assertEquals(List.of(NACK), command.request(frame));
	}

	private static void assertIsDimensionStatus(String frame, String dimension, int values) throws Exception {
		CommandParser parser = CommandParser.parse(frame);
		assertEquals(CommandEnum.DIMENSION_STATUS, parser.getType(), frame);
		assertEquals(dimension, parser.getDimension(), frame);
		assertEquals(values, parser.getDimensionList().size(), frame);
	}

	private static void assertIsStandardCommand(String frame) throws Exception {
		CommandParser parser = CommandParser.parse(frame);
		assertEquals(CommandEnum.STANDARD_COMMAND, parser.getType(), frame);
		assertEquals("#0", parser.getWhere(), frame);
	}
}
