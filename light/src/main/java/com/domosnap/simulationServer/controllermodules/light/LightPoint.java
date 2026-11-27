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

import java.io.InputStream;
import java.util.concurrent.ScheduledFuture;

import com.domosnap.simulationServer.controllermodules.StatusManager;
import com.domosnap.simulationServer.controllermodules.Where;

/**
 * State of a light point (relay) or of a dimmer, kept in the StatusManager of the LightSimulator.
 */
public final class LightPoint {

	private static final String DIMMER = "dimmer";
	static final int OFF_LEVEL100 = 100;
	static final int DEFAULT_SPEED = 255;
	private static final int DEFAULT_LEVEL10 = 10;

	final String where;
	final boolean dimmer;
	/** Area of the point: "00", "1" to "9", "10". */
	final String area;

	boolean on;
	/** Dimmer level, 2 (20%) to 10 (100%): the level when on, the last level when off. */
	int level10 = DEFAULT_LEVEL10;
	/** Dimmer level, 101 to 200 (100 + percent), kept as written by the dimension 1. */
	int level100 = OFF_LEVEL100 + 10 * DEFAULT_LEVEL10;
	int speed = DEFAULT_SPEED;
	/** Blinking what (20 to 29), or 0. */
	int blinking;
	/** Max working time of the lamp, in hours (dimension 9). */
	int maxWorkingTime = 10000;
	/** Timer of a timed ON (what 11 to 18, dimension 2), or null. */
	ScheduledFuture<?> timer;
	/** End of the timed ON (ms), or 0. */
	long timerEnd;

	LightPoint(String where, boolean dimmer, String area) {
		this.where = where;
		this.dimmer = dimmer;
		this.area = area;
	}

	/**
	 * Build a point from a line of light.properties:
	 * <ul>
	 * <li>{@code <where>=0} or {@code 1}: a light point (relay), off or on;</li>
	 * <li>{@code <where>=dimmer:<level>}: a dimmer, off (0) or on at a level from 2 (20%) to 10 (100%).</li>
	 * </ul>
	 * @return the point, or null if the line is not a point (for example a group)
	 * @throws IllegalArgumentException if the value is wrong
	 */
	public static LightPoint fromConfiguration(String where, String value) {
		if (!Where.isPointKey(where)) {
			if (where.startsWith(Where.GROUP_PREFIX)) {
				return null;
			}
			throw new IllegalArgumentException("not a light point");
		}
		boolean dimmer = value.startsWith(DIMMER);
		LightPoint p = new LightPoint(where, dimmer, Where.areaOfPoint(where));
		if (dimmer) {
			int level = value.contains(":") ? Integer.parseInt(value.substring(value.indexOf(':') + 1)) : 0;
			if (level != 0 && (level < 2 || level > 10)) {
				throw new IllegalArgumentException("dimmer level " + level);
			}
			p.on = level != 0;
			if (p.on) {
				p.setLevel10(level);
			}
		} else if ("0".equals(value) || "1".equals(value)) {
			p.on = "1".equals(value);
		} else {
			throw new IllegalArgumentException("value " + value);
		}
		return p;
	}

	/**
	 * @return the states of light.properties
	 */
	public static StatusManager<LightPoint> statusManager(InputStream configuration) {
		return new StatusManager<>(configuration, LightPoint::fromConfiguration, Where.ORDER);
	}

	/** The point is no longer used: stop its timer. */
	void dispose() {
		cancelTimer();
	}

	void setLevel10(int level) {
		level10 = Math.max(2, Math.min(10, level));
		level100 = OFF_LEVEL100 + 10 * level10;
	}

	void setLevel100(int level) {
		level100 = level;
		level10 = Math.max(2, Math.min(10, (int) Math.round((level - OFF_LEVEL100) / 10.0)));
	}

	/** @return the level (100 to 200) of the dimension 1: 100 when off */
	int currentLevel100() {
		return on ? level100 : OFF_LEVEL100;
	}

	/** @return the what of the status: 0 / 1 for a light, 0 / level for a dimmer, 20 to 29 when blinking */
	int statusWhat() {
		if (!on) {
			return 0;
		}
		if (blinking != 0) {
			return blinking;
		}
		return dimmer ? level10 : 1;
	}

	/** Working time of the lamp, in hours (dimension 8): fixed, from the address. */
	int workingTime() {
		return 100 + Math.floorMod(where.hashCode(), 5000);
	}

	public String getWhere() {
		return where;
	}

	public boolean isDimmer() {
		return dimmer;
	}

	public boolean isOn() {
		return on;
	}

	/** @return the dimmer level, 2 to 10 (the last level when off) */
	public int getLevel10() {
		return level10;
	}

	/** @return the dimmer level, 100 (off) to 200 */
	public int getLevel100() {
		return currentLevel100();
	}

	public int getSpeed() {
		return speed;
	}

	/** @return the what of a status request */
	public int getStatus() {
		return statusWhat();
	}

	@Override
	public String toString() {
		return (dimmer ? "dimmer " : "light ") + where + ": " + (on ? "on" : "off")
				+ (dimmer ? " level " + level10 + " (" + currentLevel100() + ") speed " + speed : "")
				+ (blinking != 0 ? " blinking " + blinking : "") + (timerEnd != 0 ? " timed" : "");
	}

	void cancelTimer() {
		if (timer != null) {
			timer.cancel(false);
			timer = null;
		}
		timerEnd = 0;
	}
}
