package com.domosnap.simulationServer.controllermodules.light;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway LightModule
 * %%
 * Copyright (C) 2011 - 2026 A. de Giuli
 * %%
 * This file is part of MyDomo done by A. de Giuli (arnaud.degiuli(at)free.fr).
 * 
 *     MyDomo is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 * 
 *     MyDomo is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 * 
 *     You should have received a copy of the GNU General Public License
 *     along with MyDomo.  If not, see <http://www.gnu.org/licenses/>.
 * #L%
 */

import java.io.FileInputStream;
import java.io.FileNotFoundException;

import com.domosnap.simulationServer.ControllerStateManagement;

/**
 * Felix shell commands of the lighting (scope "light"). The actions send an OpenWebNet frame, as a client does; the
 * reads ({@link #list()}, {@link #status(String)}) look at the states of the StatusManager.
 * <p>
 * In the gogo shell, quote a group (# starts a comment otherwise): {@code light:off "#9"}.
 */
public class LightCommand {

	// OSGi Shell Function
	static final String[] functions = { "on", "off", "level", "list", "status", "loadConfiguration" };

	private final LightSimulator simulator;

	public LightCommand(LightSimulator simulator) {
		this.simulator = simulator;
	}

	/** Turn on a light point, a dimmer (at its last level), an area, a group (#G) or the general (0). */
	public String on(String address) {
		return send("1", address);
	}

	/** Turn off. */
	public String off(String address) {
		return send("0", address);
	}

	/** Set the level of a dimmer: 2 (20%) to 10 (100%). */
	public String level(String address, int level) {
		return send(String.valueOf(level), address);
	}

	/** @return the state of every light point and dimmer */
	public String list() {
		StringBuilder sb = new StringBuilder();
		for (LightPoint p : simulator.getStatusManager().values()) {
			sb.append(p).append(System.lineSeparator());
		}
		return sb.toString();
	}

	/** @return the state of a light point or of a dimmer */
	public String status(String address) {
		LightPoint p = simulator.getStatusManager().get(address);
		return p == null ? "No light point " + address : p.toString();
	}

	/** Replace the states by the configuration of a file (same format as light.properties). */
	public String loadConfiguration(String file) {
		try {
			FileInputStream fis = new FileInputStream(file);
			LightSimulator.setStatusManager(LightPoint.statusManager(fis));
		} catch (FileNotFoundException e) {
			e.printStackTrace();
			return "Load failed.";
		}
		return "Load done (at least file exist...).";
	}

	private String send(String what, String address) {
		return ControllerStateManagement.executeCommand("*" + simulator.getWho() + "*" + what + "*" + address + "##");
	}
}
