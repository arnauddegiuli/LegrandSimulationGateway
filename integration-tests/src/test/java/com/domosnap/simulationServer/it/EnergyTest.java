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
			List<String> power = frames.stream().filter(f -> f.matches(ACTIVE_POWER)).toList();
			assertTrue(power.size() >= 3, "active power frames: " + frames);
			assertTrue(frames.stream().noneMatch(f -> f.equals(ACK) || f.equals(NACK)), frames.toString());

			// End of the subscription
			assertEquals(List.of(ACK), command.request("*#18*5101*#1200#1*0##"));
			monitor.readFor(2 * SimulatorFixture.SUBSCRIPTION_PERIOD_MS); // a frame may already be on its way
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

			assertTrue(!frames.isEmpty(), "no frame");
			assertTrue(frames.stream().allMatch(f -> f.matches("\\*#18\\*5102\\*113\\*\\d+##")), frames.toString());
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
	void totalizersAreStillAnswered() throws Exception {
		try (OpenWebNetClient command = OpenWebNetClient.command(simulator.port())) {
			assertEquals(List.of("*#18*5101*51*2005412##", ACK), command.request("*#18*5101*51##"));
			assertEquals(List.of("*#18*5101*53*20542##", ACK), command.request("*#18*5101*53##"));
			assertEquals(List.of("*#18*5101*54*11235##", ACK), command.request("*#18*5101*54##"));
			List<String> power = command.request("*#18*5101*113##");
			assertTrue(power.get(0).matches(ACTIVE_POWER), power.toString());
			assertEquals(ACK, power.get(1));
		}
	}
}
