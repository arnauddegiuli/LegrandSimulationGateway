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

import java.io.InputStream;
import java.util.concurrent.ScheduledFuture;

import com.domosnap.simulationServer.controllermodules.StatusManager;
import com.domosnap.simulationServer.controllermodules.Where;

/**
 * State of a shutter (WHO 2), kept in the StatusManager of the AutomationSimulator.
 * <ul>
 * <li>{@link Type#FIXED}: keeps the last what (0, 1, 2), never reaches the end of its travel. The shutters used by
 * the engine tests.</li>
 * <li>{@link Type#BASIC}: base motor actuator with a position: it stops at the end of its travel.</li>
 * <li>{@link Type#ADVANCED}: advanced motor actuator: level, priority, steps, go to level, dimension 10.</li>
 * </ul>
 */
public final class ShutterPoint {

	public enum Type { FIXED, BASIC, ADVANCED }

	static final int UNKNOWN_LEVEL = 255;
	private static final long DEFAULT_TRAVEL_MS = 20_000;

	final String where;
	final Type type;
	final String area;
	/** Time (ms) to go from closed (0) to opened (100). */
	final long travelMs;

	/** FIXED: the last what. */
	int fixedWhat;
	/** Level (0 closed to 100 opened) at the start of the movement. */
	double level;
	/** 1 up, -1 down, 0 stopped. */
	int direction;
	/** Target level of the movement. */
	double target;
	/** Moving by step (status 13 / 14). */
	boolean step;
	long moveStart;
	int priority;
	ScheduledFuture<?> timer;
	/** Identifies the current movement: a timer of an old movement does nothing. */
	long movement;

	ShutterPoint(String where, Type type, String area, long travelMs) {
		this.where = where;
		this.type = type;
		this.area = area;
		this.travelMs = travelMs;
	}

	/**
	 * Build a shutter from a line of automation.properties:
	 * <ul>
	 * <li>{@code <where>=0}, {@code 1} or {@code 2}: a shutter that keeps its state (stop, up, down) and never
	 * reaches the end of its travel (the shutters used by the engine tests);</li>
	 * <li>{@code <where>=basic:<level>[:<seconds>]}: base motor actuator at a level (0 closed to 100 opened), with
	 * the time of a full travel (default 20 s): it stops at the end of its travel;</li>
	 * <li>{@code <where>=advanced:<level>[:<seconds>]}: advanced motor actuator.</li>
	 * </ul>
	 * @return the shutter, or null if the line is not a shutter (for example a group)
	 * @throws IllegalArgumentException if the value is wrong
	 */
	public static ShutterPoint fromConfiguration(String where, String value) {
		if (!Where.isPointKey(where)) {
			if (where.startsWith(Where.GROUP_PREFIX)) {
				return null;
			}
			throw new IllegalArgumentException("not a shutter");
		}
		String[] parts = value.split(":");
		if (parts.length == 1) {
			ShutterPoint p = new ShutterPoint(where, Type.FIXED, Where.areaOfPoint(where), 0);
			p.fixedWhat = Integer.parseInt(value);
			if (p.fixedWhat < 0 || p.fixedWhat > 2) {
				throw new IllegalArgumentException("what " + value);
			}
			return p;
		}
		Type type = Type.valueOf(parts[0].toUpperCase());
		if (type == Type.FIXED) {
			throw new IllegalArgumentException("type " + parts[0]);
		}
		long travel = parts.length > 2 ? (long) (Double.parseDouble(parts[2]) * 1000) : DEFAULT_TRAVEL_MS;
		ShutterPoint p = new ShutterPoint(where, type, Where.areaOfPoint(where), travel);
		p.level = Math.max(0, Math.min(100, Integer.parseInt(parts[1])));
		return p;
	}

	/**
	 * @return the states of automation.properties
	 */
	public static StatusManager<ShutterPoint> statusManager(InputStream configuration) {
		return new StatusManager<>(configuration, ShutterPoint::fromConfiguration, Where.ORDER);
	}

	/** The shutter is no longer used: stop its movement. */
	void dispose() {
		freeze(System.currentTimeMillis());
	}

	double currentLevel(long now) {
		if (direction == 0 || travelMs <= 0) {
			return level;
		}
		double moved = (now - moveStart) * 100.0 / travelMs;
		return direction > 0 ? Math.min(target, level + moved) : Math.max(target, level - moved);
	}

	/** Stop where it is now. */
	void freeze(long now) {
		level = currentLevel(now);
		direction = 0;
		step = false;
		if (timer != null) {
			timer.cancel(false);
			timer = null;
		}
		movement++;
	}

	/** @return the what of the status: 0 stopped, 1 up, 2 down */
	int what() {
		if (type == Type.FIXED) {
			return fixedWhat;
		}
		return direction > 0 ? 1 : direction < 0 ? 2 : 0;
	}

	/** @return the shutterStatus of the dimension 10: 10 stop, 11 up, 12 down, 13 / 14 step by step */
	int shutterStatus() {
		if (direction == 0) {
			return 10;
		}
		return direction > 0 ? (step ? 13 : 11) : (step ? 14 : 12);
	}

	public String getWhere() {
		return where;
	}

	public Type getType() {
		return type;
	}

	/** @return the what of a status request: 0 stopped, 1 up, 2 down */
	public int getWhat() {
		return what();
	}

	/** @return the level now, 0 (closed) to 100 (opened), or 255 if unknown */
	public int getLevel() {
		return shutterLevel(System.currentTimeMillis());
	}

	public int getPriority() {
		return priority;
	}

	@Override
	public String toString() {
		return type.name().toLowerCase() + " shutter " + where + ": "
				+ (what() == 0 ? "stopped" : what() == 1 ? "up" : "down")
				+ (type == Type.FIXED ? "" : " level " + getLevel() + "%")
				+ (type == Type.ADVANCED ? " priority " + priority : "");
	}

	int shutterLevel(long now) {
		return type == Type.FIXED ? UNKNOWN_LEVEL : (int) Math.round(currentLevel(now));
	}
}
