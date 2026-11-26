package com.domosnap.simulationServer.it;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;

import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.Server;
import com.domosnap.simulationServer.controllermodules.DimensionManager;
import com.domosnap.simulationServer.controllermodules.StatusManager;
import com.domosnap.simulationServer.controllermodules.energy.EnergySimulator;
import com.domosnap.simulationServer.controllermodules.gateway.GatewaySimulator;
import com.domosnap.simulationServer.controllermodules.light.LightSimulator;

/**
 * Starts the simulator without OSGi, on a free port, with the modules registered as their activators do.
 */
final class SimulatorFixture implements AutoCloseable {

	/** Period of the active power sent during a subscription, short for the tests. */
	static final long SUBSCRIPTION_PERIOD_MS = 200;

	private final Server server;
	private final EnergySimulator energy;
	private final Thread thread;

	SimulatorFixture() throws IOException {
		this(Clock.systemDefaultZone());
	}

	/**
	 * @param clock clock of the simulated energy consumption
	 */
	SimulatorFixture(Clock clock) throws IOException {
		System.setProperty(EnergySimulator.SUBSCRIPTION_PERIOD_PROPERTY, String.valueOf(SUBSCRIPTION_PERIOD_MS));
		server = new Server(0);

		ControllerStateManagement.registerControllerCommand(new LightSimulator(new StatusManager(resource("light.properties"))));
		ControllerStateManagement.registerControllerCommand(new GatewaySimulator());
		energy = new EnergySimulator(new StatusManager(resource("energystatus.properties")),
				new DimensionManager(resource("energydimension.properties")), clock);
		ControllerStateManagement.registerControllerCommand(energy);

		thread = new Thread(server::start, "simulator-under-test");
		thread.setDaemon(true);
		thread.start();
	}

	int port() {
		return server.getPort();
	}

	private static InputStream resource(String name) throws IOException {
		InputStream is = SimulatorFixture.class.getResourceAsStream("/" + name);
		if (is == null) {
			throw new IOException("Resource not found: " + name);
		}
		return is;
	}

	@Override
	public void close() {
		energy.shutdown();
		server.stop();
	}
}
