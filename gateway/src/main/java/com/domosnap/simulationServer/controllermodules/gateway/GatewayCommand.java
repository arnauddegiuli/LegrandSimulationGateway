package com.domosnap.simulationServer.controllermodules.gateway;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway GatewayModule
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


import java.time.ZoneId;
import java.time.ZonedDateTime;

import com.domosnap.engine.adapter.openwebnet.conversion.gateway.GatewayStatusConverter;
import com.domosnap.engine.adapter.openwebnet.conversion.gateway.GatewayStatusConverter.GatewayDimension;
import com.domosnap.simulationServer.ControllerStateManagement;

/**
 * Felix shell commands to change the clock of the simulated gateway (scope "gateway").
 * The date and time are in the time zone of the system.
 */
public class GatewayCommand {

	// OSGi Shell Function	
	static final String[] functions = {
		"date", 			"datetime",
		"time", "status"};

	private final GatewaySimulator simulator;

	public GatewayCommand(GatewaySimulator simulator) {
		this.simulator = simulator;
	}

	/**
	 * @return the values of the simulated gateway (time, date, IP address, model, versions, uptime...), without
	 *         sending anything on the monitor
	 */
	public String status() {
		StringBuilder sb = new StringBuilder();
		for (GatewayDimension d : GatewayDimension.values()) {
			java.util.List<String> answer = simulator.status("*#" + GatewayStatusConverter.OPEN_WEB_WHO + "**" + d.getCode() + "##");
			sb.append(d.name().toLowerCase()).append(": ").append(answer.get(0)).append(System.lineSeparator());
		}
		return sb.toString();
	}
	
	/**
	 * Change the date of the gateway
	 * @param day 1 to 31
	 * @param month 1 to 12
	 * @param year
	 * @return ACK or NACK
	 */
	public String date(int day, int month, int year) {
		ZonedDateTime d = ZonedDateTime.of(year, month, day, 0, 0, 0, 0, ZoneId.systemDefault());
		return write(GatewayDimension.DATE, GatewaySimulator.formatDate(d));
	}

	/**
	 * Change the date and time of the gateway
	 * @param sec
	 * @param min
	 * @param hour
	 * @param day 1 to 31
	 * @param month 1 to 12
	 * @param year
	 * @return ACK or NACK
	 */
	public String datetime(int sec, int min, int hour, int day, int month, int year) {
		ZonedDateTime d = ZonedDateTime.of(year, month, day, hour, min, sec, 0, ZoneId.systemDefault());
		return write(GatewayDimension.DATETIME, GatewaySimulator.formatTime(d) + "*" + GatewaySimulator.formatDate(d));
	}

	/**
	 * Change the time of the gateway!
	 * @param address not used (a gateway has no address), kept for compatibility
	 * @param sec
	 * @param min
	 * @param hour
	 * @return ACK or NACK
	 */
	public String time(String address, int sec, int min, int hour) {
		ZonedDateTime d = ZonedDateTime.now().withHour(hour).withMinute(min).withSecond(sec);
		return write(GatewayDimension.TIME, GatewaySimulator.formatTime(d));
	}

	private String write(GatewayDimension dimension, String values) {
		// *#13**#<dim>*<values>##
		return ControllerStateManagement.executeCommand(
				"*#" + GatewayStatusConverter.OPEN_WEB_WHO + "**#" + dimension.getCode() + "*" + values + "##");
	}
}
