package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;

/**
 * Lighting (WHO 1), doc/WHO_1.pdf. A new simulator for each test: the states start from light.properties.
 * <p>
 * Configuration: the light points used by the engine tests (11 to 94, 12 on), and the points added for the
 * spec at addresses free for the lights and the shutters: dimmers 99 (off), 98 (50%), 97 (100%), 96 (off),
 * 1015 (30%); lights 0015 (off), 0915 (on); groups #9 = 98, 99 and #8 = 96, 97, 0015.
 */
class LightTest {

	/** The points used by the engine tests, with their state: they must never change. */
	private static final List<String> ENGINE_POINTS = List.of(
			"*1*0*11##", "*1*1*12##", "*1*0*13##", "*1*0*14##", "*1*0*15##", "*1*0*16##", "*1*0*17##", "*1*0*18##",
			"*1*0*21##", "*1*0*31##", "*1*0*32##", "*1*0*35##", "*1*0*41##", "*1*0*42##", "*1*0*43##", "*1*0*44##",
			"*1*0*51##", "*1*0*52##", "*1*0*53##", "*1*0*61##", "*1*0*63##", "*1*0*64##", "*1*0*66##", "*1*0*71##",
			"*1*0*72##", "*1*0*73##", "*1*0*81##", "*1*0*82##", "*1*0*91##", "*1*0*92##", "*1*0*93##", "*1*0*94##");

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

	// ------------------------------------------------------------------ Configuration

	@Test
	void pointsOfTheEngineTestsAreUnchanged() throws Exception {
		List<String> all = command.request("*#1*0##");
		assertEquals(ACK, all.get(all.size() - 1));
		List<String> engine = new ArrayList<>(all);
		engine.removeIf(f -> !ENGINE_POINTS.contains(f));
		assertEquals(ENGINE_POINTS, engine);
		assertEquals(ENGINE_POINTS.size() + 7 + 1, all.size(), all.toString());
	}

	// ------------------------------------------------------------------ Light points (§3.1)

	@Test
	void lightOnOff() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*1*11##"));
		assertEquals(List.of("*1*1*11##", ACK), command.request("*#1*11##"));
		assertEquals(List.of(ACK), command.request("*1*0*11##"));
		assertEquals(List.of("*1*0*11##", ACK), command.request("*#1*11##"));
		assertEquals(List.of("*1*1*11##", "*1*1*11##", "*1*0*11##", "*1*0*11##"), monitor.readFor(300));
	}

	@Test
	void timedOnTurnsOffAfterTheDelay() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*18*13##")); // 0.5 s
		assertEquals(List.of("*1*1*13##", "*1*0*13##"), monitor.readFor(1500));
		assertEquals(List.of("*1*0*13##", ACK), command.request("*#1*13##"));
	}

	@Test
	void commandCancelsTheTimedOn() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*18*15##"));
		assertEquals(List.of(ACK), command.request("*1*1*15##"));
		assertEquals(List.of("*1*1*15##", "*1*1*15##"), monitor.readFor(1500));
		assertEquals(List.of("*1*1*15##", ACK), command.request("*#1*15##"));
	}

	@Test
	void blinking() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*20*16##"));
		assertEquals(List.of("*1*20*16##"), monitor.readFor(300));
		assertEquals(List.of("*1*20*16##", ACK), command.request("*#1*16##"));
	}

	@Test
	void commandTranslation() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*1000#1*17##"));
		assertEquals(List.of("*1*1000#1*17##"), monitor.readFor(300));
		assertEquals(List.of("*1*1*17##", ACK), command.request("*#1*17##"));
	}

	@Test
	void temporization() throws Exception {
		assertEquals(List.of(ACK), command.request("*#1*18*#2*0*0*1##")); // on during 1 s
		assertEquals(List.of(ACK), command.request("*#1*18*2##"));
		List<String> frames = monitor.readFor(2000);
		assertEquals(List.of("*1*1*18##", "*#1*18*2*0*0*1##", "*1*0*18##"), frames);
	}

	// ------------------------------------------------------------------ Dimmers (§3.2)

	@Test
	void dimmerLevels() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*5*99##"));
		assertEquals(List.of("*1*5*99##", ACK), command.request("*#1*99##"));
		assertEquals(List.of(ACK), command.request("*1*0*99##"));
		assertEquals(List.of("*1*0*99##", ACK), command.request("*#1*99##"));
		// ON: back to the last level
		assertEquals(List.of(ACK), command.request("*1*1*99##"));
		assertEquals(List.of("*1*5*99##", ACK), command.request("*#1*99##"));
		assertEquals(List.of("*1*5*99##", "*1*5*99##", "*1*0*99##", "*1*0*99##", "*1*5*99##", "*1*5*99##"),
				monitor.readFor(300));
	}

	@Test
	void dimmerUpAndDown() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*30*98##"));
		assertEquals(List.of(ACK), command.request("*1*31*98##"));
		assertEquals(List.of(ACK), command.request("*1*31*98##"));
		assertEquals(List.of("*1*6*98##", "*1*5*98##", "*1*4*98##"), monitor.readFor(300));
		// Limits: 10 and 2
		assertEquals(List.of(ACK), command.request("*1*30*97##"));
		assertEquals(List.of("*1*10*97##", ACK), command.request("*#1*97##"));
		assertEquals(List.of(ACK), command.request("*1*31#20#0*97##"));
		assertEquals(List.of("*1*2*97##", ACK), command.request("*#1*97##"));
		// x levels at y speed
		assertEquals(List.of(ACK), command.request("*1*30#3#50*98##"));
		monitor.readFor(300);
		assertEquals(List.of("*1*7*98##", ACK), command.request("*#1*98##"));
	}

	@Test
	void dimmerUpOfXLevelsSendsTheLevelAndTheSpeed() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*30#3#50*98##"));
		assertEquals(List.of("*#1*98*1*180*50##"), monitor.readFor(300));
		assertIsDimensionStatus("*#1*98*1*180*50##", "1");
	}

	@Test
	void dimmerOnAndOffAtASpeed() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*0#20*97##"));
		assertEquals(List.of(ACK), command.request("*1*1#30*97##"));
		assertEquals(List.of("*#1*97*1*100*20##", "*#1*97*1*200*30##"), monitor.readFor(300));
	}

	@Test
	void dimmerTimedOn() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*18*98##"));
		assertEquals(List.of("*1*18*98##", "*1*5*98##", "*1*0*98##"), monitor.readFor(1500));
	}

	@Test
	void dimmerLevelAndSpeed() throws Exception {
		// §3.4.1 write, §3.5.1 request: ACK on the command, the value on the monitor
		assertEquals(List.of(ACK), command.request("*#1*99*#1*150*10##"));
		assertEquals(List.of(ACK), command.request("*#1*99*1##"));
		assertEquals(List.of("*#1*99*1*150*10##", "*#1*99*1*150*10##"), monitor.readFor(300));
		assertEquals(List.of("*1*5*99##", ACK), command.request("*#1*99##"));
		// 100 = off
		assertEquals(List.of(ACK), command.request("*#1*99*#1*100*0##"));
		assertEquals(List.of("*1*0*99##", ACK), command.request("*#1*99##"));
	}

	// ------------------------------------------------------------------ Other dimensions (§3.5)

	@Test
	void onlyOnLights() throws Exception {
		assertEquals(List.of("*1*1*12##", "*1*10*97##", "*1*5*98##", "*1*1*0915##", "*1*3*1015##", ACK),
				command.request("*#1*0*3##"));
		assertEquals(List.of("*1*10*97##", "*1*5*98##", "*1*1*0915##", ACK), command.request("*#1*9*3##"));
	}

	@Test
	void workingTime() throws Exception {
		List<String> frames = command.request("*#1*12*8##");
		assertTrue(frames.get(0).matches("\\*#1\\*12\\*8\\*\\d+##"), frames.toString());
		assertEquals(List.of("*#1*12*9*10000##", ACK), command.request("*#1*12*9##"));
		assertEquals(List.of(ACK), command.request("*#1*12*#9*500##"));
		assertEquals(List.of("*#1*12*9*500##", ACK), command.request("*#1*12*9##"));
		assertIsDimensionStatus("*#1*12*9*500##", "9");
	}

	// ------------------------------------------------------------------ Addressing

	@Test
	void areaCommandIncludesPoint9() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*1*9##"));
		assertEquals(List.of("*1*1*9##"), monitor.readFor(300));
		assertEquals(List.of("*1*1*91##", "*1*1*92##", "*1*1*93##", "*1*1*94##", "*1*10*96##", "*1*10*97##",
				"*1*5*98##", "*1*10*99##", "*1*1*0915##", ACK), command.request("*#1*9##"), "0915: area 09");
	}

	@Test
	void areas00And10() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*1*00##"));
		assertEquals(List.of("*1*1*0015##", ACK), command.request("*#1*0015##"));
		assertEquals(List.of(ACK), command.request("*1*0*100##"));
		assertEquals(List.of("*1*0*1015##", ACK), command.request("*#1*100##"));
	}

	@Test
	void groups() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*0*#9##"));
		assertEquals(List.of("*1*0*#9##"), monitor.readFor(300));
		assertEquals(List.of("*1*0*98##", "*1*0*99##", ACK), command.request("*#1*#9##"));
		assertEquals(List.of("*1*10*97##", ACK), command.request("*#1*97##"), "not in the group");
		assertEquals(List.of(ACK), command.request("*#1*#5##"), "group without point");
	}

	@Test
	void generalCommand() throws Exception {
		assertEquals(List.of(ACK), command.request("*1*0*0##"));
		assertEquals(List.of(ACK), command.request("*#1*0*3##"), "nothing on");
		// A dimmer level on the general: only the dimmers
		assertEquals(List.of(ACK), command.request("*1*4*0##"));
		assertEquals(List.of("*1*4*96##", "*1*4*97##", "*1*4*98##", "*1*4*99##", "*1*4*1015##", ACK),
				command.request("*#1*0*3##"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*1*1*39##",             // point that doesn't exist
			"*1*1*12#4#01##",        // local bus: not supported
			"*1*5*11##",             // dimmer level on a light
			"*1*30*11##",            // up one level on a light
			"*1*1#100*11##",         // speed on a light
			"*#1*11*1##",            // dimmer level of a light
			"*#1*11*#1*150*10##",    // dimmer level on a light
			"*#1*99*#1*201*0##",     // level > 200
			"*#1*99*#1*99*0##",      // level < 100
			"*#1*99*#1*150##",       // no speed
			"*#1*12*#9*0##",         // max working time < 1
			"*#1*12*#2*0*60*0##",    // 60 minutes
			"*1*32*12##",            // unknown what
			"*1*1000*12##",          // translation without what
			"*#1*12*4##",            // dimension 4: no frame in the spec
			"*#1*0*1##",             // dimension 1 of the general
	})
	void unsupportedGetsNack(String frame) throws Exception {
		assertEquals(List.of(NACK), command.request(frame));
	}

	private static void assertIsDimensionStatus(String frame, String dimension) throws Exception {
		CommandParser parser = CommandParser.parse(frame);
		assertEquals(CommandEnum.DIMENSION_STATUS, parser.getType(), frame);
		assertEquals(dimension, parser.getDimension(), frame);
	}
}
