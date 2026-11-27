package com.domosnap.simulationServer.it;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;

import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.Server;
import com.domosnap.simulationServer.controllermodules.automation.AutomationSimulator;
import com.domosnap.simulationServer.controllermodules.automation.ShutterPoint;
import com.domosnap.simulationServer.controllermodules.heating.HeatingPoint;
import com.domosnap.simulationServer.controllermodules.heating.HeatingSimulator;
import com.domosnap.simulationServer.controllermodules.energy.EnergyCounter;
import com.domosnap.simulationServer.controllermodules.energy.EnergySimulator;
import com.domosnap.simulationServer.controllermodules.gateway.GatewaySimulator;
import com.domosnap.simulationServer.controllermodules.light.LightPoint;
import com.domosnap.simulationServer.controllermodules.light.LightSimulator;

/**
 * Starts the simulator without OSGi, on a free port, with the modules registered as their activators do.
 */
final class SimulatorFixture implements AutoCloseable {

	/** Period of the active power sent during a subscription, short for the tests. */
	static final long SUBSCRIPTION_PERIOD_MS = 200;

	private final Server server;
	private final EnergySimulator energy;
	private final GatewaySimulator gateway;
	private final LightSimulator light;
	private final AutomationSimulator automation;
	private final HeatingSimulator heating;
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

		light = new LightSimulator(LightPoint.statusManager(resource("light.properties")));
		ControllerStateManagement.registerControllerCommand(light);
		automation = new AutomationSimulator(ShutterPoint.statusManager(resource("automation.properties")));
		ControllerStateManagement.registerControllerCommand(automation);
		heating = new HeatingSimulator(HeatingPoint.statusManager(resource("heating.properties")));
		ControllerStateManagement.registerControllerCommand(heating);
		gateway = new GatewaySimulator();
		ControllerStateManagement.registerControllerCommand(gateway);
		energy = new EnergySimulator(EnergyCounter.statusManager(resource("energy.properties")), clock);
		ControllerStateManagement.registerControllerCommand(energy);

		thread = new Thread(server::start, "simulator-under-test");
		thread.setDaemon(true);
		thread.start();
	}

	int port() {
		return server.getPort();
	}

	LightSimulator light() {
		return light;
	}

	AutomationSimulator automation() {
		return automation;
	}

	HeatingSimulator heating() {
		return heating;
	}

	EnergySimulator energy() {
		return energy;
	}

	GatewaySimulator gateway() {
		return gateway;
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
		light.shutdown();
		automation.shutdown();
		server.stop();
	}
}
