package com.domosnap.simulationServer.controllermodules.energy;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway Energy Management Module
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

import java.util.List;

import com.domosnap.simulationServer.ControllerStateManagement;

/**
 * Felix shell commands of the energy counters (scope "energy"). The reads ({@link #list()}, {@link #status(String)})
 * look at the counters of the StatusManager and at their simulated consumption, without sending anything on the
 * monitor; {@link #subscribe(String, int)} sends an OpenWebNet frame, as a client does.
 */
public class EnergyCommand {

	// OSGi Shell Function
	static final String[] functions = { "list", "status", "subscribe" };

	private final EnergySimulator simulator;

	public EnergyCommand(EnergySimulator simulator) {
		this.simulator = simulator;
	}

	/** @return every counter */
	public String list() {
		StringBuilder sb = new StringBuilder();
		for (EnergyCounter c : simulator.getStatusManager().values()) {
			sb.append(c).append(System.lineSeparator());
		}
		return sb.toString();
	}

	/** @return a counter and its consumption now: active power (113), today (54), month (53), totalizer (51) */
	public String status(String where) {
		EnergyCounter c = simulator.getStatusManager().get(where);
		if (c == null) {
			return "No counter " + where;
		}
		StringBuilder sb = new StringBuilder(c.toString());
		for (String dimension : List.of("113", "54", "53", "51")) {
			List<String> answer = simulator.status("*#" + simulator.getWho() + "*" + where + "*" + dimension + "##");
			sb.append(System.lineSeparator()).append(answer.get(0));
		}
		return sb.toString();
	}

	/** Send the active power on the monitor during some minutes (0 stops it): {@code *#18*<where>*#1200#1*<min>##}. */
	public String subscribe(String where, int minutes) {
		return ControllerStateManagement.executeCommand(
				"*#" + simulator.getWho() + "*" + where + "*#1200#1*" + minutes + "##");
	}
}
