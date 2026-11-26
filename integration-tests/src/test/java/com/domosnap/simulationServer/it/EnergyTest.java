package com.domosnap.simulationServer.it;

import static com.domosnap.simulationServer.it.OpenWebNetClient.ACK;
import static com.domosnap.simulationServer.it.OpenWebNetClient.NACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;

/**
 * openwebnet-simulator-fixes.md fix 1: active power subscription (WHO 18, dimension 1200).
 */
class EnergyTest {

	private static final String ACTIVE_POWER = "\\*#18\\*5101\\*113\\*\\d+##";

	private static SimulatorFixture simulator;

	@BeforeAll
	static void start() throws Exception {
		simulator = new SimulatorFixture();
	}

	@AfterAll
	static void stop() {
		simulator.close();
	}

	@Test
	void subscriptionSendsTheActivePowerOnMonitorUntilItsEnd() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(ACK), command.request("*#18*5101*#1200#1*10##"));

			List<String> frames = monitor.readFor(5 * SimulatorFixture.SUBSCRIPTION_PERIOD_MS);
			// §5.2.15: the subscription is confirmed on the monitor, then the active power
			assertEquals("*#18*5101*1200#1*10##", frames.get(0), frames.toString());
			List<String> power = frames.subList(1, frames.size());
			assertTrue(power.size() >= 3, "active power frames: " + frames);
			assertTrue(power.stream().allMatch(f -> f.matches(ACTIVE_POWER)), frames.toString());

			// End of the subscription (§5.2.16)
			assertEquals(List.of(ACK), command.request("*#18*5101*#1200#1*0##"));
			List<String> end = monitor.readFor(2 * SimulatorFixture.SUBSCRIPTION_PERIOD_MS);
			assertTrue(end.contains("*#18*5101*1200#1*0##"), "end of the subscription: " + end);
			List<String> after = monitor.readFor(4 * SimulatorFixture.SUBSCRIPTION_PERIOD_MS);
			assertTrue(after.stream().noneMatch(f -> f.matches(ACTIVE_POWER)), "after the end: " + after);
		}
	}

	@Test
	void subscriptionOfOneCounterDoesNotSendTheOthers() throws Exception {
		try (OpenWebNetClient monitor = OpenWebNetClient.monitor(simulator.port());
				OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(ACK), command.request("*#18*5102*#1200#1*1##"));
			List<String> frames = monitor.readFor(4 * SimulatorFixture.SUBSCRIPTION_PERIOD_MS);
			assertEquals(List.of(ACK), command.request("*#18*5102*#1200#1*0##"));

			assertEquals("*#18*5102*1200#1*1##", frames.get(0), frames.toString());
			List<String> power = frames.subList(1, frames.size());
			assertTrue(!power.isEmpty(), "no active power: " + frames);
			assertTrue(power.stream().allMatch(f -> f.matches("\\*#18\\*5102\\*113\\*\\d+##")), frames.toString());
		}
	}

	@Test
	void endOfSubscriptionWithoutSubscriptionIsAcknowledged() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(ACK), command.request("*#18*5103*#1200#1*0##"));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"*#18*5199*#1200#1*10##",  // unknown counter
			"*#18*51*#1200#1*10##",    // unknown counter
			"*#18*5101*#1200#1*256##", // more than 255 minutes
			"*#18*5101*#1200#2*10##",  // unknown subscription type
			"*#18*5101*#1200*10##",    // no subscription type
			"*#18*5101*#1200#1##",     // no duration
			"*#18*5101*#1200#1*1*2##", // two durations
	})
	void wrongSubscriptionGetsNack(String frame) throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of(NACK), command.request(frame));
		}
	}

	@Test
	void subscriptionEventIsAStatusFrameForTheEngine() throws Exception {
		CommandParser parser = CommandParser.parse("*#18*5101*1200#1*10##");
		assertEquals(CommandEnum.DIMENSION_STATUS, parser.getType());
		assertEquals("1200", parser.getDimension());
		assertEquals(List.of("1"), parser.getDimensionParams());
	}
}
