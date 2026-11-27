package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.SimulatorCommand;
import com.domosnap.simulationServer.controllermodules.automation.AutomationCommand;
import com.domosnap.simulationServer.controllermodules.energy.EnergyCommand;
import com.domosnap.simulationServer.controllermodules.gateway.GatewayCommand;
import com.domosnap.simulationServer.controllermodules.heating.HeatingCommand;
import com.domosnap.simulationServer.controllermodules.heating.HeatingPoint;
import com.domosnap.simulationServer.controllermodules.light.LightCommand;

/**
 * Felix shell commands: the actions change the states (through an OpenWebNet frame), the reads show the states of
 * the StatusManager.
 */
class ShellCommandTest {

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

	/**
	 * Felix registers the methods named in "functions": each public method must be there, and only them.
	 */
	@ParameterizedTest
	@ValueSource(classes = { LightCommand.class, AutomationCommand.class, HeatingCommand.class, EnergyCommand.class,
			GatewayCommand.class, SimulatorCommand.class })
	void functionsAreThePublicMethods(Class<?> commands) throws Exception {
		Field field = commands.getDeclaredField("functions");
		field.setAccessible(true);
		Set<String> functions = new TreeSet<>(List.of((String[]) field.get(null)));
		Set<String> methods = new TreeSet<>();
		for (Method m : commands.getDeclaredMethods()) {
			if (Modifier.isPublic(m.getModifiers()) && !Modifier.isStatic(m.getModifiers())) {
				methods.add(m.getName());
			}
		}
		assertEquals(methods, functions);
	}

	@Test
	void light() throws Exception {
		LightCommand light = new LightCommand(simulator.light());
		assertEquals(ACK, light.level("99", 5));
		assertEquals("dimmer 99: on level 5 (150) speed 255", light.status("99"));
		assertEquals(ACK, light.off("99"));
		assertEquals("dimmer 99: off level 5 (100) speed 255", light.status("99"));
		assertEquals(ACK, light.on("12"));
		assertEquals("light 12: on", light.status("12"));
		assertEquals(NACK, light.level("12", 5), "a light point is not a dimmer");
		assertEquals("No light point 39", light.status("39"));
		String list = light.list();
		assertEquals(39, list.lines().count(), list);
		assertTrue(list.contains("dimmer 98: on level 5"), list);
		assertEquals(List.of("*1*0*99##", ACK), command.request("*#1*99##"), "a client sees the change");
	}

	@Test
	void automation() throws Exception {
		AutomationCommand automation = new AutomationCommand(simulator.automation());
		assertEquals(ACK, automation.level("88", 70)); // 50% -> 70% in 0.4 s
		command.readFrame(800);
		assertEquals("advanced shutter 88: stopped level 70% priority 0", automation.status("88"));
		assertEquals(ACK, automation.up("23"));
		assertEquals("fixed shutter 23: up", automation.status("23"));
		assertEquals(NACK, automation.level("23", 50), "not an advanced shutter");
		assertEquals("No shutter 39", automation.status("39"));
		assertEquals(24, automation.list().lines().count());
	}

	@Test
	void heating() throws Exception {
		HeatingCommand heating = new HeatingCommand(simulator.heating());
		// The set point (desiredTemperature was broken: *#4*<zone>*#SET_TEMPERATURE*...##)
		assertEquals(ACK, heating.desiredTemperature(21.5, "98"));
		assertEquals("0215", simulator.heating().getStatusManager().get("98").getSetPoint());
		assertEquals(List.of("*#4*98*14*0215*3##", ACK), command.request("*#4*98*14##"));
		assertEquals(ACK, heating.desiredTemperature(19, "1"), "a zone of the engine tests");
		assertEquals(List.of("*#4*1*14*0190*3##", ACK), command.request("*#4*1*14##"));
		assertEquals(NACK, heating.desiredTemperature(45, "98"), "more than 40°");

		assertEquals(ACK, heating.currentTemperature(22.5, "98"));
		assertEquals(ACK, heating.mode("98", "303"));
		assertEquals(ACK, heating.offset("98", "02"));
		assertEquals("zone 98: mode 303 measure 0225 set point 0215 offset 02 fan coil 1 valves 0*1",
				heating.status("98"));

		assertEquals(ACK, heating.central("1101"));
		assertEquals("central unit: mode 1101 holiday 31*12*2026 23*59", heating.status("#0"));
		assertEquals("111", simulator.heating().getStatusManager().get("99").getWhat(), "heating program: automatic");
		assertEquals("probe 198: 0212", heating.status("198"));
		assertEquals("actuator 98#1: 1", heating.status("98#1"));
		assertEquals("No heating device 13", heating.status("13"));
		// The program 1101 of the central unit applies to every zone
		assertTrue(heating.list().contains("zone 1: mode 111 measure 0200"), heating.list());
		assertTrue(simulator.heating().getStatusManager().get(HeatingPoint.CENTRAL_KEY).getWhat().equals("1101"));
	}

	@Test
	void energy() throws Exception {
		EnergyCommand energy = new EnergyCommand(simulator.energy());
		assertEquals(3, energy.list().lines().count());
		List<String> status = energy.status("5101").lines().toList();
		assertEquals("counter 5101: totalizer base 2005412 Wh", status.get(0));
		assertTrue(status.get(1).matches("\\*#18\\*5101\\*113\\*\\d+##"), status.toString());
		assertTrue(status.get(2).startsWith("*#18*5101*54*"), status.toString());
		assertTrue(status.get(3).startsWith("*#18*5101*53*"), status.toString());
		assertTrue(status.get(4).startsWith("*#18*5101*51*"), status.toString());
		assertEquals("No counter 5199", energy.status("5199"));
		assertEquals(ACK, energy.subscribe("5101", 0));
		assertEquals(NACK, energy.subscribe("5199", 1));
	}

	@Test
	void gateway() throws Exception {
		String status = new GatewayCommand(simulator.gateway()).status();
		assertTrue(status.contains("model: *#13**15*200##"), status);
		assertTrue(status.contains("ip_address: *#13**10*192*168*1*35##"), status);
		assertEquals(11, status.lines().count(), status);
	}

	@Test
	void sendAnyFrame() throws Exception {
		SimulatorCommand simulatorCommand = new SimulatorCommand();
		assertEquals(ACK, simulatorCommand.send("*1*1*11##"));
		assertEquals("*1*1*11##" + ACK, simulatorCommand.send("*#1*11##"));
		assertEquals("*#13**15*200##" + ACK, simulatorCommand.send("*#13**15##"));
		assertEquals(NACK, simulatorCommand.send("*#1*a##"), "lexical error");
		assertEquals(NACK, simulatorCommand.send("hello"));
	}

	@Test
	void lexicalErrorGetsNack() {
		// What the former desiredTemperature sent: an exception up to the shell
		assertEquals(NACK, ControllerStateManagement.executeCommand("*#4*1*#SET_TEMPERATURE*0215*1##"));
		assertEquals(List.of(NACK), ControllerStateManagement.executeStatus("*#4*1*SET##"));
	}
}
