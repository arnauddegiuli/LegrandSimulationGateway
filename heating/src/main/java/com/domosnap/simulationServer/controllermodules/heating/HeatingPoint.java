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

import java.io.InputStream;
import java.util.Comparator;
import java.util.Map;

import com.domosnap.simulationServer.controllermodules.StatusManager;

/**
 * State of a heating device (WHO 4), kept in the StatusManager of the HeatingSimulator, by where:
 * <ul>
 * <li>{@link Kind#ZONE}: a zone (master probe), where {@code 1} to {@code 99};</li>
 * <li>{@link Kind#PROBE}: a slave probe, where {@code <probe><NN>} ({@code 111} = probe 1 of zone 11);</li>
 * <li>{@link Kind#ACTUATOR}: an actuator, where {@code <zone>#<actuator>};</li>
 * <li>{@link Kind#CENTRAL}: the central unit, where {@code #0} (key {@link #CENTRAL_KEY}).</li>
 * </ul>
 */
public final class HeatingPoint {

	public enum Kind { ZONE, PROBE, ACTUATOR, CENTRAL }

	static final String CENTRAL_WHERE = "#0";
	/** Key of the central unit in heating.properties and in the StatusManager ("#0" would be a comment). */
	public static final String CENTRAL_KEY = "central";
	private static final String SPEC_ZONE = "zone:";
	private static final String PROBE = "probe:";
	private static final String ACTUATOR = "actuator:";

	/** Order of the wheres: the zones by number, then the probes, the actuators and the central unit. */
	static final Comparator<String> ORDER = Comparator.<String>comparingInt(HeatingPoint::rank)
			.thenComparing((a, b) -> rank(a) == 0 ? Integer.compare(Integer.parseInt(a), Integer.parseInt(b))
					: a.compareTo(b));

	final String where;
	final Kind kind;

	/** Zone or central unit: the operation mode (what). */
	String what;
	/** Zone: measured temperature, set point (4 digits). */
	String measure = "0200";
	String setPoint = "0200";
	/** Zone: local offset knob: 00, 01, 11, 02, 12, 03, 13, 4 (local off), 5 (local protection). */
	String offset = "00";
	String fanCoil = "0";
	String valves = "0*0";
	/** Probe: the temperature; actuator: its status. */
	String value;
	/** Central unit: holiday deadline. */
	String holidayDate = "31*12*2099";
	String holidayHour = "23*59";

	HeatingPoint(String where, Kind kind) {
		this.where = where;
		this.kind = kind;
	}

	/**
	 * Build a device from a line of heating.properties: {@code <where>=<head>;<dimension>=<values>;...}
	 * <ul>
	 * <li>zone: {@code <zone>=[zone:]<what>;0=<measure>;11=<fan coil>;13=<knob>;14=<set point>;19=<CV>*<HV>};</li>
	 * <li>slave probe: {@code <probe><zone>=probe:<temperature>};</li>
	 * <li>actuator: {@code <zone>#<actuator>=actuator:<status>};</li>
	 * <li>central unit: {@code central=<what>;30=<dd*mm*yyyy>;31=<hh*mm>}.</li>
	 * </ul>
	 * @throws IllegalArgumentException if the line is wrong
	 */
	public static HeatingPoint fromConfiguration(String where, String value) {
		String[] parts = value.split(";");
		String head = parts[0].trim();
		Map<String, String> dimensions = new java.util.LinkedHashMap<>();
		for (int i = 1; i < parts.length; i++) {
			String[] kv = parts[i].split("=", 2);
			if (kv.length != 2) {
				throw new IllegalArgumentException("dimension " + parts[i]);
			}
			dimensions.put(kv[0].trim(), kv[1].trim());
		}
		HeatingPoint p;
		if (CENTRAL_KEY.equals(where)) {
			p = new HeatingPoint(CENTRAL_WHERE, Kind.CENTRAL);
			p.what = head;
			for (Map.Entry<String, String> d : dimensions.entrySet()) {
				switch (d.getKey()) {
				case "30": p.holidayDate = d.getValue(); break;
				case "31": p.holidayHour = d.getValue(); break;
				default: throw new IllegalArgumentException("dimension " + d.getKey() + " of the central unit");
				}
			}
		} else if (where.matches("\\d{1,2}")) {
			p = new HeatingPoint(where, Kind.ZONE);
			p.what = head.startsWith(SPEC_ZONE) ? head.substring(SPEC_ZONE.length()) : head;
			for (Map.Entry<String, String> d : dimensions.entrySet()) {
				switch (d.getKey()) {
				case "0": p.measure = d.getValue(); break;
				case "11": p.fanCoil = d.getValue(); break;
				case "13": p.offset = d.getValue(); break;
				case "14": p.setPoint = d.getValue(); break;
				case "19": p.valves = d.getValue(); break;
				default: throw new IllegalArgumentException("dimension " + d.getKey() + " of a zone");
				}
			}
		} else if (where.matches("[1-8]\\d{2}") && head.startsWith(PROBE) && dimensions.isEmpty()) {
			p = new HeatingPoint(where, Kind.PROBE);
			p.value = head.substring(PROBE.length());
		} else if (where.matches("\\d{1,2}#\\d") && head.startsWith(ACTUATOR) && dimensions.isEmpty()) {
			p = new HeatingPoint(where, Kind.ACTUATOR);
			p.value = head.substring(ACTUATOR.length());
		} else {
			throw new IllegalArgumentException("not a heating device");
		}
		return p;
	}

	/**
	 * @return the states of heating.properties
	 */
	public static StatusManager<HeatingPoint> statusManager(InputStream configuration) {
		return new StatusManager<>(configuration, HeatingPoint::fromConfiguration, ORDER);
	}

	private static int rank(String where) {
		if (where.matches("\\d{1,2}")) {
			return 0;
		}
		if (where.matches("\\d{3}")) {
			return 1;
		}
		return where.contains("#") && !where.startsWith("#") ? 2 : 3;
	}

	public String getWhere() {
		return where;
	}

	public Kind getKind() {
		return kind;
	}

	/** @return the operation mode of a zone or of the central unit */
	public String getWhat() {
		return what;
	}

	/** @return the measured temperature of a zone (4 digits), or the temperature of a probe */
	public String getMeasure() {
		return kind == Kind.PROBE ? value : measure;
	}

	/** @return the set point of a zone (4 digits) */
	public String getSetPoint() {
		return setPoint;
	}

	/** @return the local offset knob of a zone */
	public String getOffset() {
		return offset;
	}

	/** @return the status of an actuator */
	public String getValue() {
		return value;
	}

	@Override
	public String toString() {
		switch (kind) {
		case ZONE:
			return "zone " + where + ": mode " + what + " measure " + measure + " set point " + setPoint + " offset "
					+ offset + " fan coil " + fanCoil + " valves " + valves;
		case PROBE:
			return "probe " + where + ": " + value;
		case ACTUATOR:
			return "actuator " + where + ": " + value;
		default:
			return "central unit: mode " + what + " holiday " + holidayDate + " " + holidayHour;
		}
	}
}
