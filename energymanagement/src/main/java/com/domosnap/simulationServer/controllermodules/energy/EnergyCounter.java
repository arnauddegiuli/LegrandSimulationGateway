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


import java.io.InputStream;
import java.util.Comparator;

import com.domosnap.simulationServer.controllermodules.StatusManager;

/**
 * An energy counter (WHO 18), kept in the StatusManager of the EnergySimulator. Its consumption is computed by
 * EnergyHistory; the counter only keeps what can't be computed.
 */
public final class EnergyCounter {

	private static final String COUNTER = "counter";

	final String where;
	/** Energy (Wh) before the 1st January of the current year: the base of the totalizer 51. */
	final long totalizerBase;

	EnergyCounter(String where, long totalizerBase) {
		this.where = where;
		this.totalizerBase = totalizerBase;
	}

	/**
	 * Build a counter from a line of energy.properties: {@code <where>=counter;51=<energy totalizer base>}.
	 * @throws IllegalArgumentException if the line is wrong
	 */
	public static EnergyCounter fromConfiguration(String where, String value) {
		if (!where.matches("5\\d{1,3}")) {
			throw new IllegalArgumentException("not a counter (5N)");
		}
		String[] parts = value.split(";");
		if (!COUNTER.equals(parts[0].trim())) {
			throw new IllegalArgumentException("not a counter");
		}
		long base = 0;
		for (int i = 1; i < parts.length; i++) {
			String[] kv = parts[i].split("=", 2);
			if (kv.length != 2 || !"51".equals(kv[0].trim())) {
				throw new IllegalArgumentException("dimension " + parts[i]);
			}
			base = Long.parseLong(kv[1].trim());
		}
		return new EnergyCounter(where, base);
	}

	/**
	 * @return the states of energy.properties
	 */
	public static StatusManager<EnergyCounter> statusManager(InputStream configuration) {
		return new StatusManager<>(configuration, EnergyCounter::fromConfiguration,
				Comparator.comparingInt(Integer::parseInt));
	}

	public String getWhere() {
		return where;
	}

	public long getTotalizerBase() {
		return totalizerBase;
	}

	@Override
	public String toString() {
		return "counter " + where + ": totalizer base " + totalizerBase + " Wh";
	}
}
