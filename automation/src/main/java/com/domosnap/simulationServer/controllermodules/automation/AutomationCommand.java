package com.domosnap.simulationServer.controllermodules.automation;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway AutomationModule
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
 * Felix shell commands of the shutters (scope "automation"). The actions send an OpenWebNet frame, as a client does;
 * the reads ({@link #list()}, {@link #status(String)}) look at the states of the StatusManager.
 * <p>
 * In the gogo shell, quote a group (# starts a comment otherwise): {@code automation:up "#7"}.
 */
public class AutomationCommand {

	// OSGi Shell Function
	static final String[] functions = { "up", "down", "stop", "level", "list", "status", "loadConfiguration" };

	private final AutomationSimulator simulator;

	public AutomationCommand(AutomationSimulator simulator) {
		this.simulator = simulator;
	}

	/** Move up a shutter, an area, a group (#G) or the general (0). */
	public String up(String address) {
		return ControllerStateManagement.executeCommand(frame("1", address));
	}

	/** Move down. */
	public String down(String address) {
		return ControllerStateManagement.executeCommand(frame("2", address));
	}

	/** Stop. */
	public String stop(String address) {
		return ControllerStateManagement.executeCommand(frame("0", address));
	}

	/** Go to a level, 0 (closed) to 100 (opened): advanced shutters only. */
	public String level(String address, int level) {
		return ControllerStateManagement.executeCommand(
				"*#" + simulator.getWho() + "*" + address + "*#11#0*" + level + "##");
	}

	/** @return the state of every shutter */
	public String list() {
		StringBuilder sb = new StringBuilder();
		for (ShutterPoint p : simulator.getStatusManager().values()) {
			sb.append(p).append(System.lineSeparator());
		}
		return sb.toString();
	}

	/** @return the state of a shutter */
	public String status(String address) {
		ShutterPoint p = simulator.getStatusManager().get(address);
		return p == null ? "No shutter " + address : p.toString();
	}

	/** Replace the states by the configuration of a file (same format as automation.properties). */
	public String loadConfiguration(String file) {
		try {
			FileInputStream fis = new FileInputStream(file);
			AutomationSimulator.setStatusManager(ShutterPoint.statusManager(fis));
		} catch (FileNotFoundException e) {
			e.printStackTrace();
			return "Load failed.";
		}
		return "Load done (at least file exist...).";
	}

	private String frame(String what, String address) {
		return "*" + simulator.getWho() + "*" + what + "*" + address + "##";
	}
}
