package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileWriter;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.domosnap.simulationServer.controllermodules.StatusManager;
import com.domosnap.simulationServer.controllermodules.automation.AutomationCommand;
import com.domosnap.simulationServer.controllermodules.automation.ShutterPoint;
import com.domosnap.simulationServer.controllermodules.heating.HeatingCommand;
import com.domosnap.simulationServer.controllermodules.heating.HeatingPoint;
import com.domosnap.simulationServer.controllermodules.light.LightCommand;
import com.domosnap.simulationServer.controllermodules.light.LightPoint;

/**
 * The StatusManager of a module is the single source of truth of its states: a frame of a client and a Felix shell
 * command change the same state, and loadConfiguration replaces it.
 */
class StatusManagerTest {

	private SimulatorFixture simulator;
	private OpenWebNetClient command;

	@BeforeEach
	void start() throws Exception {
		simulator = new SimulatorFixture();
		command = OpenWebNetClient.command(simulator.port());
	}

	@AfterEach
	void stop() throws Exception {
		command.close();
		simulator.close();
	}

	@Test
	void lightStateIsInTheStatusManager() throws Exception {
		StatusManager<LightPoint> states = simulator.light().getStatusManager();
		assertTrue(states.get("12").isOn(), "from light.properties");

		// A frame of a client changes the state of the StatusManager
		assertEquals(List.of(ACK), command.request("*1*5*99##"));
		LightPoint dimmer = states.get("99");
		assertTrue(dimmer.isOn());
		assertEquals(5, dimmer.getLevel10());
		assertEquals(150, dimmer.getLevel100());

		// A shell command changes the same state, and a client sees it
		new LightCommand(simulator.light()).off("99");
		assertFalse(states.get("99").isOn());
		assertEquals(List.of("*1*0*99##", ACK), command.request("*#1*99##"));
	}

	@Test
	void loadConfigurationReplacesTheStates(@TempDir File dir) throws Exception {
		File file = new File(dir, "light.properties");
		try (FileWriter w = new FileWriter(file)) {
			w.write("11=1\n55=dimmer:7\n");
		}
		assertEquals("Load done (at least file exist...).", new LightCommand(simulator.light()).loadConfiguration(file.getPath()));

		StatusManager<LightPoint> states = simulator.light().getStatusManager();
		assertEquals(List.of("11", "55"), List.copyOf(states.keySet()));
		assertEquals(7, states.get("55").getLevel10());
		assertNull(states.get("12"), "the former points are gone");
		assertEquals(List.of("*1*1*11##", "*1*7*55##", ACK), command.request("*#1*0##"));
	}

	@Test
	void shutterStateIsInTheStatusManager() throws Exception {
		StatusManager<ShutterPoint> states = simulator.automation().getStatusManager();
		assertEquals(50, states.get("88").getLevel());
		assertEquals(ShutterPoint.Type.ADVANCED, states.get("88").getType());

		new AutomationCommand(simulator.automation()).up("88");
		assertEquals(1, states.get("88").getWhat(), "moving up");
		assertEquals(List.of(ACK), command.request("*2*0*88##"));
		assertEquals(0, states.get("88").getWhat());
		int level = states.get("88").getLevel();
		assertTrue(level >= 50 && level <= 100, "level " + level);
		assertEquals(List.of("*#2*88*10*10*" + level + "*0*0##", ACK), command.request("*#2*88*10##"));
	}

	@Test
	void heatingStateIsInTheStatusManager() throws Exception {
		StatusManager<HeatingPoint> states = simulator.heating().getStatusManager();
		assertEquals(HeatingPoint.Kind.ZONE, states.get("98").getKind());
		assertEquals(HeatingPoint.Kind.ZONE, states.get("1").getKind());
		assertEquals("0212", states.get("198").getMeasure(), "a probe");
		assertEquals("1", states.get("98#1").getValue(), "an actuator");
		assertEquals("1", states.get(HeatingPoint.CENTRAL_KEY).getWhat(), "the central unit");

		// Frames of a client
		assertEquals(List.of(ACK), command.request("*4*303*98##"));
		assertEquals("303", states.get("98").getWhat());
		assertEquals(List.of(ACK), command.request("*4*1101*#0##"));
		assertEquals("1101", states.get(HeatingPoint.CENTRAL_KEY).getWhat());
		assertEquals("111", states.get("98").getWhat(), "the zone follows the central unit");

		// A shell command
		new HeatingCommand(simulator.heating()).currentTemperature(19.5, "1");
		assertEquals("0195", states.get("1").getMeasure());
		new HeatingCommand(simulator.heating()).currentTemperature(22.5, "98");
		assertEquals("0225", states.get("98").getMeasure());
		assertEquals(List.of("*#4*98*0*0225##", ACK), command.request("*#4*98*0##"));
	}

	@Test
	void statusManagerBuildsTheStatesWithTheFactoryOfTheDevice() throws Exception {
		String configuration = "11=1\n22=dimmer:5\n33=dimmer:12\n44=2\nfoo=1\ngroup.1=11,22\n0015=0\n15=1\n";
		StatusManager<LightPoint> states = LightPoint.statusManager(
				new java.io.ByteArrayInputStream(configuration.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		// 33 (level 12), 44 (value 2) and foo are wrong: skipped; the group is not a state
		assertEquals(List.of("11", "15", "0015", "22"), List.copyOf(states.keySet()), "sorted, 15 before 0015");
		assertTrue(states.get("22").isDimmer());
		assertEquals(8, states.getConfiguration().size(), "the configuration keeps every line");
	}

	@Test
	void statusManagerKeepsItsConfiguration() throws Exception {
		StatusManager<LightPoint> states = simulator.light().getStatusManager();
		assertEquals("dimmer:0", states.getConfiguration().get("99"));
		assertEquals("98,99", states.getConfiguration().get("group.9"));
		assertSame(states.get("99"), states.get("99"));
		assertFalse(states.containsKey("group.9"), "a group is configuration, not a state");
	}
}
