package com.domosnap.simulationServer.controllermodules.heating;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway HeatingModule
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


import com.domosnap.simulationServer.ControllerStateManagement;

/**
 * Felix shell commands of the heating (scope "heating"). The actions send an OpenWebNet frame, as a client does; the
 * reads ({@link #list()}, {@link #status(String)}) look at the states of the StatusManager.
 * <p>
 * Temperatures in °C (21.5); a zone is its number (1 to 99), or #N via the central unit. In the gogo shell,
 * quote what starts with # (a comment otherwise): {@code heating:mode "#11" 303}, {@code heating:status "#0"}.
 */
public class HeatingCommand {

	// OSGi Shell Function
	static final String[] functions = {
		"desiredTemperature", "currentTemperature", "mode", "central", "offset", "list", "status"};

	private final HeatingSimulator simulator;

	public HeatingCommand(HeatingSimulator simulator) {
		this.simulator = simulator;
	}

	/**
	 * Set the set point of a zone, in heating mode: {@code *#4*<zone>*#14*<T>*1##}.
	 */
	public String desiredTemperature(double temperature, String address) {
		return desiredTemperature(temperature, address, 1);
	}

	/**
	 * Set the set point of a zone (or of the central unit #0) in a mode: 1 heating, 2 conditioning, 3 generic.
	 */
	public String desiredTemperature(double temperature, String address, int mode) {
		return ControllerStateManagement.executeCommand(
				"*#" + simulator.getWho() + "*" + address + "*#14*" + temperature(temperature) + "*" + mode + "##");
	}

	/**
	 * Simulate the measured temperature of a zone: {@code *#4*<zone>*#0*<T>##}.
	 */
	public String currentTemperature(double temperature, String address) {
		return ControllerStateManagement.executeCommand(
				"*#" + simulator.getWho() + "*" + address + "*#0*" + temperature(temperature) + "##");
	}

	/**
	 * Set the operation mode of a zone: 102 / 202 / 302 (antifreeze, protection), 103 / 203 / 303 (off),
	 * 111 / 211 / 311 (automatic), 40 (local release).
	 */
	public String mode(String address, String what) {
		return ControllerStateManagement.executeCommand("*" + simulator.getWho() + "*" + what + "*" + address + "##");
	}

	/**
	 * Command of the central unit: 303, 102, 202, programs 1101..., scenarios 1201..., holidays 13002#3103...
	 */
	public String central(String what) {
		return mode("#0", what);
	}

	/** @return the state of the central unit */
	public String central() {
		return status(HeatingPoint.CENTRAL_KEY);
	}

	/**
	 * Simulate the local offset knob of a zone: 00, 01 / 11 (+1 / -1), 02 / 12, 03 / 13, 4 (off), 5 (protection).
	 */
	public String offset(String address, String knob) {
		return ControllerStateManagement.executeCommand(
				"*#" + simulator.getWho() + "*" + address + "*#13*" + knob + "##");
	}

	/** @return the state of every zone, probe, actuator and of the central unit */
	public String list() {
		StringBuilder sb = new StringBuilder();
		for (HeatingPoint p : simulator.getStatusManager().values()) {
			sb.append(p).append(System.lineSeparator());
		}
		return sb.toString();
	}

	/** @return the state of a zone, a probe ({@code 111}), an actuator ({@code 11#1}) or the central unit (#0) */
	public String status(String address) {
		String key = HeatingPoint.CENTRAL_WHERE.equals(address) || HeatingPoint.CENTRAL_KEY.equals(address)
				? HeatingPoint.CENTRAL_KEY : address;
		HeatingPoint p = simulator.getStatusManager().get(key);
		return p == null ? "No heating device " + address : p.toString();
	}

	/** 21.5 -> 0215 */
	private static String temperature(double temperature) {
		return String.format("%04d", Math.round(temperature * 10));
	}
}
