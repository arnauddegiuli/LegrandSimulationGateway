package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;

/**
 * Automation (WHO 2, shutters), doc/WHO_2.pdf. A new simulator for each test.
 * <p>
 * Configuration: the shutters used by the engine tests (22 to 84, 23 up), which keep their state; the shutters
 * added for the spec at addresses free for the lights and the shutters, with a full travel of 2 s: 89 basic
 * (closed), 88 advanced (50%), 87 advanced (closed), 0014 advanced (opened); group #7 = 87, 88.
 */
class AutomationTest {

	private static final List<String> ENGINE_SHUTTERS = List.of(
			"*2*0*22##", "*2*1*23##", "*2*0*24##", "*2*0*25##", "*2*0*26##", "*2*0*33##", "*2*0*34##", "*2*0*45##",
			"*2*0*46##", "*2*0*47##", "*2*0*54##", "*2*0*55##", "*2*0*56##", "*2*0*57##", "*2*0*62##", "*2*0*65##",
			"*2*0*67##", "*2*0*74##", "*2*0*83##", "*2*0*84##");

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

	@Test
	void shuttersOfTheEngineTestsAreUnchanged() throws Exception {
		List<String> all = command.request("*#2*0##");
		List<String> engine = new ArrayList<>(all);
		engine.removeIf(f -> !ENGINE_SHUTTERS.contains(f));
		assertEquals(ENGINE_SHUTTERS, engine);
		assertEquals(ENGINE_SHUTTERS.size() + 4 + 1, all.size(), all.toString());
	}

	@Test
	void shutterOfTheEngineTestsKeepsItsState() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*2*22##"));
		assertEquals(List.of("*2*2*22##"), monitor.readFor(500), "never reaches the end");
		assertEquals(List.of("*2*2*22##", ACK), command.request("*#2*22##"));
	}

	// ------------------------------------------------------------------ Base motor actuator (§3.0.1)

	@Test
	void basicShutterStopsAtTheEndOfItsTravel() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*1*89##"));
		assertEquals(List.of("*2*1*89##", ACK), command.request("*#2*89##"));
		assertEquals(List.of("*2*1*89##", "*2*1*89##", "*2*0*89##"), monitor.readFor(2600));
		assertEquals(List.of("*2*0*89##", ACK), command.request("*#2*89##"));
		// Already opened: it stops at once (the first frame is the answer to the status request)
		assertEquals(List.of(ACK), command.request("*2*1*89##"));
		assertEquals(List.of("*2*0*89##", "*2*1*89##", "*2*0*89##"), monitor.readFor(300));
	}

	// ------------------------------------------------------------------ Advanced motor actuator (§3.0.2)

	@Test
	void advancedShutterUp() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*1*88##")); // 50% -> 100% in 1 s
		assertEquals(List.of("*2*1000#1*88##", "*#2*88*10*11*50*0*0##", "*2*1*88##",
				"*#2*88*10*10*100*0*0##", "*2*0*88##"), monitor.readFor(1600));
		assertEquals(List.of("*#2*88*10*10*100*0*0##", ACK), command.request("*#2*88*10##"));
	}

	@Test
	void advancedShutterStoppedOnTheWay() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*2*88##")); // 50% -> 0% in 1 s
		monitor.readFor(500);
		assertEquals(List.of(ACK), command.request("*2*0*88##"));
		int level = level(command.request("*#2*88*10##").get(0), "10");
		assertTrue(level >= 10 && level <= 40, "level " + level);
		monitor.readFor(300);
		assertEquals(List.of(), monitor.readFor(1000), "no end of travel after the stop");
	}

	@Test
	void goToLevel() throws Exception {
		assertEquals(List.of(ACK), command.request("*#2*87*#11#0*40##")); // 0% -> 40% in 0.8 s
		assertEquals(List.of("*2*1000#1*87##", "*#2*87*10*11*0*0*0##", "*2*1*87##",
				"*#2*87*10*10*40*0*0##", "*2*0*87##"), monitor.readFor(1500));
		// Down to 10%
		assertEquals(List.of(ACK), command.request("*#2*87*#11#0*10##"));
		List<String> frames = monitor.readFor(1200);
		assertEquals("*#2*87*10*12*40*0*0##", frames.get(1));
		assertEquals("*#2*87*10*10*10*0*0##", frames.get(3));
	}

	@Test
	void upByStepWithAPriority() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*11#20#3*87##"));
		List<String> frames = monitor.readFor(1000);
		assertEquals("*#2*87*10*13*0*3*0##", frames.get(1), "status 13: step by step up, priority 3");
		assertEquals("*#2*87*10*10*20*3*0##", frames.get(3), frames.toString());
	}

	@Test
	void downAdvancedWithoutStepClosesAll() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*12*88##"));
		monitor.readFor(1500);
		assertEquals(List.of("*#2*88*10*10*0*0*0##", ACK), command.request("*#2*88*10##"));
	}

	@Test
	void stopAdvanced() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*1*87##"));
		assertEquals(List.of(ACK), command.request("*2*10#1*87##"));
		List<String> frames = monitor.readFor(2500);
		assertTrue(frames.get(frames.size() - 1).equals("*2*0*87##"), frames.toString());
		assertTrue(frames.get(frames.size() - 2).matches("\\*#2\\*87\\*10\\*10\\*\\d+\\*1\\*0##"), frames.toString());
		assertEquals(6, frames.size(), "no end of travel after the stop: " + frames);
	}

	@Test
	void statusOfAnAdvancedShutterSendsItsLevelOnTheMonitor() throws Exception {
		assertEquals(List.of("*2*0*0014##", ACK), command.request("*#2*0014##"));
		// §3.0.5: the dimension 10, then the what (the answer)
		assertEquals(List.of("*#2*0014*10*10*100*0*0##", "*2*0*0014##"), monitor.readFor(300));
		assertIsDimensionStatus("*#2*0014*10*10*100*0*0##");
	}

	// ------------------------------------------------------------------ Addressing

	@Test
	void groupCommand() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*1*#7##"));
		assertEquals(List.of("*2*1*87##", "*2*1*88##", ACK), command.request("*#2*#7##"));
		List<String> frames = monitor.readFor(2600);
		assertEquals("*2*1*#7##", frames.get(0), "the command as it is");
		assertTrue(frames.contains("*2*0*87##") && frames.contains("*2*0*88##"), "each end of travel: " + frames);
		assertEquals(List.of("*#2*87*10*10*100*0*0##", "*#2*88*10*10*100*0*0##", ACK), command.request("*#2*#7*10##"));
	}

	@Test
	void areaCommandSendsTheEndOfEachShutter() throws Exception {
		assertEquals(List.of(ACK), command.request("*2*2*8##")); // 89 and 87 are already closed, 83 / 84 never move
		List<String> frames = monitor.readFor(1500);
		assertEquals("*2*2*8##", frames.get(0));
		assertTrue(frames.contains("*2*0*89##") && frames.contains("*2*0*88##") && frames.contains("*2*0*87##"),
				frames.toString());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*2*11*22##",              // advanced command on a shutter of the engine tests
			"*2*11*89##",              // advanced command on a basic shutter
			"*#2*22*10##",             // dimension 10 of a shutter without level
			"*#2*89*10##",             // dimension 10 of a basic shutter
			"*#2*88*#11#0*101##",      // level > 100
			"*#2*88*#11*50##",         // no priority
			"*#2*89*#11#0*50##",       // go to level on a basic shutter
			"*2*11#0*88##",            // step 0
			"*2*3*88##",               // unknown what
			"*2*1*99##",               // shutter that doesn't exist
			"*2*1*12#4#01##",          // local bus
	})
	void unsupportedGetsNack(String frame) throws Exception {
		assertEquals(List.of(NACK), command.request(frame));
	}

	private static int level(String frame, String dimension) {
		Matcher m = Pattern.compile("\\*#2\\*\\d+\\*" + dimension + "\\*\\d+\\*(\\d+)\\*\\d+\\*\\d+##").matcher(frame);
		assertTrue(m.matches(), frame);
		return Integer.parseInt(m.group(1));
	}

	private static void assertIsDimensionStatus(String frame) throws Exception {
		CommandParser parser = CommandParser.parse(frame);
		assertEquals(CommandEnum.DIMENSION_STATUS, parser.getType(), frame);
		assertEquals("10", parser.getDimension(), frame);
		assertEquals(4, parser.getDimensionList().size(), frame);
	}
}
