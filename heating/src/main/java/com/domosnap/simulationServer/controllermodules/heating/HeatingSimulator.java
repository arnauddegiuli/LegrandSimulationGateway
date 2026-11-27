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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.domosnap.engine.Log;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.dimension.DimensionValue;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.heating.HeatingZoneConverter;
import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.controllermodules.ControllerSimulator;
import com.domosnap.simulationServer.controllermodules.StatusManager;

/**
 * Heating adjustment (WHO 4) simulator, following "Heating adjustment" version 1.0.1 (doc/WHO_4.pdf).
 * <p>
 * Zones (where {@code N} = master probe, {@code #N} = zone via the central unit, {@code <probe><NN>} = probe of a
 * zone, {@code 0NN} = all the probes of a zone, {@code N#A} / {@code N#0} / {@code 0#0} = actuators):
 * <ul>
 * <li>commands {@code *4*<what>*<N or #N>##}: 102 / 202 / 302 (antifreeze, protection), 103 / 203 / 303 (off),
 * 111 / 211 / 311 (automatic), 40 (local release: offset back to 0);</li>
 * <li>{@code *#4*<N or #N>*#14*<T>*<M>##}: manual set point (M 1 heating, 2 conditioning, 3 generic);</li>
 * <li>requests: zone status {@code *#4*N##}, mode {@code *#4*#N##}, dimensions 0 (also the probes), 11 (fan coil),
 * 12 (set point with the local offset), 13 (local offset), 14 (set point), 19 (valves), 20 (actuators);</li>
 * <li>simulation (not in the spec): {@code *#4*N*#0*<T>##} sets the measured temperature, {@code *#4*N*#13*<OL>##}
 * the local offset.</li>
 * </ul>
 * Central unit ({@code #0}, §1.6, §1.7): its mode ({@code *4*<what>*#0##}: 303, 102, 202, programs 1101-1103,
 * 2101-2103, 3101-3103, 3100, scenarios 1201-1216, 2201-2216, 3201-3216, 3200, holidays 115 / 215 / 315,
 * 13xxx / 23xxx / 33xxx[#program], 3000[#program]); manual {@code *#4*#0*#14*<T>*<M>##}; holiday deadline date
 * (30) and hour (31). Its commands apply to all the zones.
 * <p>
 * Configuration: heating.properties, one line per device (see {@link HeatingPoint#fromConfiguration(String, String)}).
 * Not supported (NACK): split (22), diagnostic (WHO 1004).
 */
public class HeatingSimulator implements ControllerSimulator {

	/** Modes of a zone: 0 / 1 (conditioning / heating mode, what table §1.1: the engine sends 1), §1.4.2 to §1.4.6. */
	private static final Set<String> ZONE_MODES = Set.of("0", "1", "102", "202", "302", "103", "203", "303", "111", "211",
			"311");

	private static HeatingSimulator instance;

	private final Log log = new Log(HeatingSimulator.class.getSimpleName());
	/** The states (zones, probes, actuators, central unit): the single source of truth, also read by the Felix shell commands. */
	private StatusManager<HeatingPoint> points = new StatusManager<>();

	/**
	 * @param sm the states of the heating devices, created with
	 *           {@link HeatingPoint#fromConfiguration(String, String)} (see
	 *           {@link HeatingPoint#statusManager(java.io.InputStream)})
	 */
	public HeatingSimulator(StatusManager<HeatingPoint> sm) {
		use(sm);
		instance = this;
	}

	/**
	 * Use other states.
	 */
	public static void setStatusManager(StatusManager<HeatingPoint> statusList) {
		if (instance != null) {
			instance.use(statusList);
		}
	}

	/**
	 * @return the states of the zones, the probes, the actuators and the central unit, by where
	 */
	public StatusManager<HeatingPoint> getStatusManager() {
		return points;
	}

	private synchronized void use(StatusManager<HeatingPoint> sm) {
		points = sm;
		if (points.get(HeatingPoint.CENTRAL_KEY) == null) {
			// A central unit is always there, in heating mode by default
			points.put(HeatingPoint.CENTRAL_KEY, HeatingPoint.fromConfiguration(HeatingPoint.CENTRAL_KEY, "1"));
		}
	}

	// ------------------------------------------------------------------ States

	private HeatingPoint central() {
		return points.get(HeatingPoint.CENTRAL_KEY);
	}

	/** @return the zone 1 to 99, or null */
	private HeatingPoint zone(String number) {
		if (number == null || !number.matches("\\d{1,2}")) {
			return null;
		}
		HeatingPoint p = points.get(number);
		return p != null && p.kind == HeatingPoint.Kind.ZONE ? p : null;
	}

	/** @return the zones, by number */
	private List<HeatingPoint> zones() {
		return pointsOf(HeatingPoint.Kind.ZONE);
	}

	private List<HeatingPoint> pointsOf(HeatingPoint.Kind kind) {
		List<HeatingPoint> result = new ArrayList<>();
		for (HeatingPoint p : points.values()) {
			if (p.kind == kind) {
				result.add(p);
			}
		}
		return result;
	}

	@Override
	public String getWho() {
		return HeatingZoneConverter.OPEN_WEB_WHO;
	}

	/**
	 * The commands of the zones and of the central unit send their own events; a general command is sent on the
	 * monitor as it is.
	 */
	@Override
	public boolean isSentOnMonitor(String command) {
		try {
			return "0".equals(CommandParser.parse(command).getWhere());
		} catch (ParseException | RuntimeException e) {
			return false;
		}
	}

	/** @return the zone number of N or #N (null otherwise) */
	private static String zoneNumber(String where) {
		if (where == null) {
			return null;
		}
		String w = where.startsWith("#") ? where.substring(1) : where;
		return w.matches("\\d{1,2}") && !"0".equals(w) ? String.valueOf(Integer.parseInt(w)) : null;
	}

	// ------------------------------------------------------------------ Commands

	@Override
	public String execute(String command) {
		List<String> events = new ArrayList<>();
		String result;
		try {
			CommandParser parser = CommandParser.parse(command);
			synchronized (this) {
				result = execute(parser, events);
			}
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Command not supported [" + command + "]: " + e);
			return OpenWebNetConstant.NACK;
		}
		if (OpenWebNetConstant.NACK.equals(result)) {
			log.finest(Log.Session.SERVER, "Command not supported [" + command + "]");
		} else {
			events.forEach(ControllerStateManagement::monitor);
		}
		return result;
	}

	private String execute(CommandParser parser, List<String> events) {
		String where = parser.getWhere();
		if ("#0".equals(where)) {
			return central(parser, events);
		}
		if ("0".equals(where)) {
			// General: every zone (NACK if no zone accepts the command)
			boolean done = false;
			for (HeatingPoint z : zones()) {
				if (zoneCommand(z, parser, z.where, new ArrayList<>())) {
					done = true;
				}
			}
			return done ? OpenWebNetConstant.ACK : OpenWebNetConstant.NACK;
		}
		HeatingPoint z = zone(zoneNumber(where));
		if (z == null) {
			return OpenWebNetConstant.NACK;
		}
		return zoneCommand(z, parser, where, events) ? OpenWebNetConstant.ACK : OpenWebNetConstant.NACK;
	}

	/**
	 * @param where N or #N, as in the command: the events use the same where
	 */
	private boolean zoneCommand(HeatingPoint z, CommandParser parser, String where, List<String> events) {
		if (CommandEnum.STANDARD_COMMAND == parser.getType() && parser.getWhatParams().isEmpty()) {
			String what = parser.getWhat();
			if ("40".equals(what)) {
				// §1.4.7 local release: the knob back to 0
				z.offset = "00";
				events.add(frame(what, where));
				events.add(measureFrame(z));
				return true;
			}
			if (!ZONE_MODES.contains(what)) {
				return false;
			}
			z.what = what;
			events.add(frame(what, where));
			events.add(measureFrame(z));
			return true;
		}
		if (CommandEnum.DIMENSION_WRITE == parser.getType() && parser.getDimensionParams().isEmpty()) {
			List<String> values = values(parser.getDimensionList());
			switch (parser.getDimension()) {
			case "14": { // §1.4.1 manual set point T, mode M
				if (values.size() != 2 || !temperature(values.get(0), 50, 400) || !values.get(1).matches("[123]")) {
					return false;
				}
				z.setPoint = values.get(0);
				z.what = values.get(1) + "10"; // 110, 210, 310
				events.add(frame(z.what, where));
				events.add(dimension(z.where, "14", z.setPoint + "*3"));
				events.add(measureFrame(z));
				return true;
			}
			case "0": // simulation: measured temperature
				if (values.size() != 1 || !temperature(values.get(0), 0, 500) || where.startsWith("#")) {
					return false;
				}
				z.measure = values.get(0);
				events.add(measureFrame(z));
				return true;
			case "13": // simulation: local offset knob
				if (values.size() != 1 || !values.get(0).matches("0[0-3]|1[1-3]|[45]") || where.startsWith("#")) {
					return false;
				}
				z.offset = values.get(0);
				events.add(dimension(z.where, "13", z.offset));
				events.add(dimension(z.where, "12", adjustedSetPoint(z) + "*3"));
				return true;
			default:
				return false;
			}
		}
		return false;
	}

	/**
	 * Central unit commands (§1.6).
	 */
	private String central(CommandParser parser, List<String> events) {
		if (CommandEnum.DIMENSION_WRITE == parser.getType() && parser.getDimensionParams().isEmpty()) {
			List<String> values = values(parser.getDimensionList());
			switch (parser.getDimension()) {
			case "14": { // §1.6.1 manual T, mode M for all the zones
				if (values.size() != 2 || !temperature(values.get(0), 50, 400) || !values.get(1).matches("[123]")) {
					return OpenWebNetConstant.NACK;
				}
				String mode = values.get(1) + "10";
				central().what = mode + "#" + values.get(0);
				events.add(frame(central().what, "#0"));
				for (HeatingPoint z : specZones()) {
					z.setPoint = values.get(0);
					z.what = mode;
					events.add(frame(mode, z.where));
					events.add(measureFrame(z));
				}
				return OpenWebNetConstant.ACK;
			}
			case "30": // §1.6.21 holiday deadline date dd*mm*yyyy
				if (values.size() != 3 || !values.get(0).matches("\\d{2}") || !values.get(1).matches("\\d{2}")
						|| !values.get(2).matches("\\d{4}")) {
					return OpenWebNetConstant.NACK;
				}
				central().holidayDate = String.join("*", values);
				events.add("*#" + getWho() + "*#0*30*" + central().holidayDate + "##");
				return OpenWebNetConstant.ACK;
			case "31": // §1.6.22 holiday deadline hour hh*mm
				if (values.size() != 2 || !values.get(0).matches("\\d{2}") || !values.get(1).matches("\\d{2}")) {
					return OpenWebNetConstant.NACK;
				}
				central().holidayHour = String.join("*", values);
				events.add("*#" + getWho() + "*#0*31*" + central().holidayHour + "##");
				return OpenWebNetConstant.ACK;
			default:
				return OpenWebNetConstant.NACK;
			}
		}
		if (CommandEnum.STANDARD_COMMAND != parser.getType()) {
			return OpenWebNetConstant.NACK;
		}
		String what = parser.getWhat();
		List<String> params = parser.getWhatParams();
		String zoneMode = centralZoneMode(what, params);
		if (zoneMode == null) {
			return OpenWebNetConstant.NACK;
		}
		central().what = params.isEmpty() ? what : what + "#" + params.get(0);
		events.add(frame(central().what, "#0"));
		for (HeatingPoint z : specZones()) {
			z.what = zoneMode;
			events.add(frame(zoneMode, z.where));
			events.add(measureFrame(z));
		}
		return OpenWebNetConstant.ACK;
	}

	/**
	 * @return the mode of the zones for a central unit command, or null if not supported
	 */
	private static String centralZoneMode(String what, List<String> params) {
		if (params.size() > 1) {
			return null;
		}
		if (params.size() == 1) {
			// holiday with the program at its end: 13xxx#31xx, 3000#31xx
			if (!(what.matches("[123]3\\d{3}") || "3000".equals(what)) || !params.get(0).matches("[123]1\\d{2}")) {
				return null;
			}
		}
		if (what.matches("303|102|202")) {
			return what;
		}
		if (what.matches("[123]10[1-3]|3100") || what.matches("[123]2(0[1-9]|1[0-6])|3200") || "3000".equals(what)) {
			return what.startsWith("2") ? "211" : what.startsWith("1") ? "111" : "311"; // automatic
		}
		if (what.matches("[123]15") || what.matches("[123]3\\d{3}")) {
			return what.startsWith("2") ? "202" : what.startsWith("1") ? "102" : "302"; // holiday: protection
		}
		return null;
	}

	private List<HeatingPoint> specZones() {
		return zones();
	}

	// ------------------------------------------------------------------ Requests

	@Override
	public List<String> status(String command) {
		List<String> result = new ArrayList<>();
		try {
			CommandParser parser = CommandParser.parse(command);
			synchronized (this) {
				if (!status(parser, result)) {
					result.clear();
					result.add(OpenWebNetConstant.NACK);
				} else {
					result.add(OpenWebNetConstant.ACK);
				}
			}
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Status request not supported [" + command + "]: " + e);
			result.clear();
			result.add(OpenWebNetConstant.NACK);
		}
		return result;
	}

	private boolean status(CommandParser parser, List<String> result) {
		String where = parser.getWhere();
		String dimension = parser.getDimension();
		if (!parser.getDimensionParams().isEmpty()
				|| CommandEnum.STANDARD_REQUEST != parser.getType() && CommandEnum.DIMENSION_REQUEST != parser.getType()) {
			return false;
		}
		if ("#0".equals(where)) {
			// §1.7.2 / §1.7.3 / §1.7.4
			if (dimension == null) {
				result.add(frame(central().what, "#0"));
			} else if ("30".equals(dimension)) {
				result.add("*#" + getWho() + "*#0*30*" + central().holidayDate + "##");
			} else if ("31".equals(dimension)) {
				result.add("*#" + getWho() + "*#0*31*" + central().holidayHour + "##");
			} else {
				return false;
			}
			return true;
		}
		if ("20".equals(dimension)) {
			return actuators(where, result);
		}
		if ("0".equals(where)) {
			// General: every zone
			for (HeatingPoint z : zones()) {
				zoneStatus(z, z.where, dimension, result);
			}
			return true;
		}
		if ("0".equals(dimension) && (where.matches("[1-8]\\d{2}") || where.matches("0\\d{2}"))) {
			return probes(where, result);
		}
		HeatingPoint z = zone(zoneNumber(where));
		if (z == null) {
			return false;
		}
		if (where.startsWith("#")) {
			// §1.7.1 zone operation mode via the central unit
			if (dimension != null) {
				return false;
			}
			result.add(frame(z.what, where));
			return true;
		}
		return zoneStatus(z, z.where, dimension, result);
	}

	/**
	 * @return false if the dimension is not supported by the zone
	 */
	private boolean zoneStatus(HeatingPoint z, String where, String dimension, List<String> result) {
		if (dimension == null) {
			// §1.5.6 zone status
			result.add(measureFrame(z));
			result.add(dimension(where, "12", adjustedSetPoint(z) + "*3"));
			result.add(frame(z.what, where));
			result.add(dimension(where, "13", z.offset));
			result.add(dimension(where, "14", z.setPoint + "*3"));
			return true;
		}
		switch (dimension) {
		case "0": result.add(measureFrame(z)); return true;
		case "11": result.add(dimension(where, "11", z.fanCoil)); return true;
		case "12": result.add(dimension(where, "12", adjustedSetPoint(z) + "*3")); return true;
		case "13": result.add(dimension(where, "13", z.offset)); return true;
		case "14": result.add(dimension(where, "14", z.setPoint + "*3")); return true;
		case "19": result.add(dimension(where, "19", z.valves)); return true;
		default: return false;
		}
	}

	/** §1.5.1: a probe {@code <probe><NN>}, or all the probes of a zone {@code 0NN} (master first). */
	private boolean probes(String where, List<String> result) {
		if (where.startsWith("0")) {
			String zone = String.valueOf(Integer.parseInt(where.substring(1)));
			HeatingPoint z = zone(zone);
			if (z == null) {
				return false;
			}
			result.add(measureFrame(z));
			String suffix = where.substring(1);
			for (HeatingPoint p : pointsOf(HeatingPoint.Kind.PROBE)) {
				if (p.where.endsWith(suffix)) {
					result.add(dimension(p.where, "0", p.value));
				}
			}
			return true;
		}
		HeatingPoint probe = points.get(where);
		if (probe == null || probe.kind != HeatingPoint.Kind.PROBE) {
			return false;
		}
		result.add(dimension(where, "0", probe.value));
		return true;
	}

	/** §1.5.8: an actuator {@code N#A}, the actuators of a zone {@code N#0}, all the actuators {@code 0#0}. */
	private boolean actuators(String where, List<String> result) {
		if (where == null || !where.matches("\\d{1,2}#\\d")) {
			return false;
		}
		String zone = where.substring(0, where.indexOf('#'));
		String actuator = where.substring(where.indexOf('#') + 1);
		Map<String, String> found = new LinkedHashMap<>();
		for (HeatingPoint a : pointsOf(HeatingPoint.Kind.ACTUATOR)) {
			String[] parts = a.where.split("#");
			if (("0".equals(zone) || parts[0].equals(zone)) && ("0".equals(actuator) || parts[1].equals(actuator))) {
				found.put(a.where, a.value);
			}
		}
		if (found.isEmpty()) {
			return false;
		}
		found.forEach((w, v) -> result.add(dimension(w, "20", v)));
		return true;
	}

	// ------------------------------------------------------------------ Values and frames

	/** Set point adjusted with the local offset knob (dimension 12), from 0020 to 0430. */
	private static String adjustedSetPoint(HeatingPoint z) {
		int t = Integer.parseInt(z.setPoint);
		if (z.offset.matches("0[0-3]")) {
			t += 10 * Integer.parseInt(z.offset.substring(1));
		} else if (z.offset.matches("1[1-3]")) {
			t -= 10 * Integer.parseInt(z.offset.substring(1));
		}
		return String.format("%04d", Math.max(20, Math.min(430, t)));
	}

	private static boolean temperature(String t, int min, int max) {
		return t.matches("0\\d{3}") && Integer.parseInt(t) >= min && Integer.parseInt(t) <= max;
	}

	/** *4*<what>*<where>## */
	private String frame(String what, String where) {
		return "*" + getWho() + "*" + what + "*" + where + "##";
	}

	/** *#4*<where>*<dim>*<values>## */
	private String dimension(String where, String dimension, String values) {
		return "*#" + getWho() + "*" + where + "*" + dimension + "*" + values + "##";
	}

	private String measureFrame(HeatingPoint z) {
		return dimension(z.where, "0", z.measure);
	}

	private static List<String> values(List<DimensionValue> list) {
		List<String> result = new ArrayList<>();
		for (DimensionValue dv : list) {
			result.add(dv.getValue());
		}
		return result;
	}
}
