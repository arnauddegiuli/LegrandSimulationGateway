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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.domosnap.engine.Log;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.dimension.DimensionValue;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.light.LightStatusConverter;
import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.controllermodules.ControllerSimulator;
import com.domosnap.simulationServer.controllermodules.StatusManager;
import com.domosnap.simulationServer.controllermodules.Where;

/**
 * Lighting (WHO 1) simulator, following "Who = 1 LIGHTING" version 1.1 (doc/WHO_1.pdf).
 * <p>
 * Configuration (light.properties): the points (see {@link LightPoint#fromConfiguration(String, String)}) and
 * {@code group.<G>=<where>,<where>...}: the points of the group G.
 * Where: {@code <A><PL>} (2 digits) or {@code <AA><PL>} (4 digits: areas 00 and 10, points 10 to 15); area
 * {@code 1} to {@code 9}, {@code 00}, {@code 100} (area 10); group {@code #<G>}; general {@code 0}. Local bus
 * ({@code #4#}) is not supported (NACK).
 * <p>
 * Supported (§3): what 0, 1, 0#speed, 1#speed, 2 to 10, timed ON 11 to 18, blinking 20 to 29, 30, 31, 30#x#y,
 * 31#x#y, 1000#what; status request; dimensions 1 (level and speed), 2 (temporization), 3 (only ON lights),
 * 8 (working time), 9 (max working time).
 * <p>
 * Monitor: a command on a point sends the events of the spec (for example {@code *1*<level>*<where>##} when a
 * dimmer is turned on); a command on an area, a group or the general is sent as it is.
 */
public class LightSimulator implements ControllerSimulator {

	/** Duration (ms) of the timed ON, by what (§2.1). */
	private static final Map<Integer, Long> TIMED = Map.of(
			11, 60_000L, 12, 120_000L, 13, 180_000L, 14, 240_000L, 15, 300_000L, 16, 900_000L,
			17, 30_000L, 18, 500L);

	private static LightSimulator instance;

	private final Log log = new Log(LightSimulator.class.getSimpleName());
	/** The states: the single source of truth, also read by the Felix shell commands. */
	private StatusManager<LightPoint> points = new StatusManager<>();
	private final Map<String, List<String>> groups = new HashMap<>();
	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "light-timers");
		t.setDaemon(true);
		return t;
	});

	/**
	 * @param sm the states of the light points, created with {@link LightPoint#fromConfiguration(String, String)}
	 *           (see {@link LightPoint#statusManager(java.io.InputStream)})
	 */
	public LightSimulator(StatusManager<LightPoint> sm) {
		use(sm);
		instance = this;
	}

	/**
	 * Use other states (Felix shell command light:loadConfiguration).
	 */
	public static void setStatusManager(StatusManager<LightPoint> statusList) {
		if (instance != null) {
			instance.use(statusList);
		}
	}

	/**
	 * @return the states of the light points, by address
	 */
	public StatusManager<LightPoint> getStatusManager() {
		return points;
	}

	private synchronized void use(StatusManager<LightPoint> sm) {
		points.values().forEach(LightPoint::dispose);
		points = sm;
		groups.clear();
		groups.putAll(Where.groups(sm.getConfiguration()));
	}

	public void shutdown() {
		scheduler.shutdownNow();
	}

	@Override
	public String getWho() {
		return new LightStatusConverter().getOpenWebWho();
	}

	// ------------------------------------------------------------------ Addressing

	private static boolean isPoint(String where) {
		return Where.isPoint(where);
	}

	/**
	 * @return the points of a where, possibly none, or null for a where not supported or an unknown point
	 */
	private List<LightPoint> targets(String where) {
		return Where.resolve(where, points, groups, p -> p.area);
	}

	/**
	 * A command on a point sends its own events (see {@link #execute(String)}); a command on an area, a group or the
	 * general is sent on the monitor as it is.
	 */
	@Override
	public boolean isSentOnMonitor(String command) {
		try {
			CommandParser parser = CommandParser.parse(command);
			return CommandEnum.STANDARD_COMMAND == parser.getType() && !isPoint(parser.getWhere());
		} catch (ParseException | RuntimeException e) {
			return false;
		}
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
		List<LightPoint> targets = targets(where);
		if (targets == null) {
			return OpenWebNetConstant.NACK;
		}
		boolean point = isPoint(where);

		if (CommandEnum.STANDARD_COMMAND == parser.getType()) {
			int what = Integer.parseInt(parser.getWhat());
			int[] params = ints(parser.getWhatParams());
			String translation = null;
			if (what == 1000) {
				// Command translation (§3.1.21): the what is the parameter, the event is the command
				if (params.length != 1) {
					return OpenWebNetConstant.NACK;
				}
				translation = "*" + getWho() + "*1000#" + params[0] + "*" + where + "##";
				what = params[0];
				params = new int[0];
			}
			for (LightPoint p : targets) {
				List<String> pointEvents = apply(p, what, params);
				if (pointEvents == null && point) {
					return OpenWebNetConstant.NACK;
				}
				if (pointEvents != null && point) {
					events.addAll(translation == null ? pointEvents : List.of(translation));
				}
			}
			return OpenWebNetConstant.ACK;
		}

		if (CommandEnum.DIMENSION_WRITE == parser.getType() && point && parser.getDimensionParams().isEmpty()) {
			LightPoint p = targets.get(0);
			int[] values = ints(values(parser.getDimensionList()));
			List<String> pointEvents = write(p, parser.getDimension(), values);
			if (pointEvents == null) {
				return OpenWebNetConstant.NACK;
			}
			events.addAll(pointEvents);
			return OpenWebNetConstant.ACK;
		}
		return OpenWebNetConstant.NACK;
	}

	/**
	 * Apply a what to a point.
	 * @return the events of the spec for this point, or null if the what is not supported by the point
	 */
	private List<String> apply(LightPoint p, int what, int[] params) {
		if (what == 0 || what == 1) {
			if (params.length == 0) {
				on(p, what == 1);
				return List.of(statusFrame(p));
			}
			if (params.length == 1 && p.dimmer && params[0] >= 0 && params[0] <= 255) {
				// §3.2.3 / §3.2.4: off / on at a speed
				on(p, what == 1);
				p.speed = params[0];
				return List.of(levelFrame(p));
			}
			return null;
		}
		if (params.length == 0 && what >= 2 && what <= 10) {
			if (!p.dimmer) {
				return null;
			}
			on(p, true);
			p.setLevel10(what);
			return List.of(statusFrame(p));
		}
		if (params.length == 0 && TIMED.containsKey(what)) {
			// §3.1.3 to §3.1.10 (light), §3.2.14 to §3.2.21 (dimmer): on, then off after the delay
			List<String> events = p.dimmer ? List.of(frame(what, p.where), frame(p.level10, p.where))
					: List.of(frame(1, p.where));
			timedOn(p, TIMED.get(what));
			return events;
		}
		if (params.length == 0 && what >= 20 && what <= 29) {
			on(p, true);
			p.blinking = what;
			return List.of(statusFrame(p));
		}
		if ((what == 30 || what == 31) && p.dimmer) {
			int sign = what == 30 ? 1 : -1;
			if (params.length == 0) {
				// §3.2.22 / §3.2.24: one level
				int level = p.on ? p.level10 + sign : p.level10;
				on(p, true);
				p.setLevel10(level);
				return List.of(statusFrame(p));
			}
			if (params.length == 2 && params[0] >= 0 && params[1] >= 0 && params[1] <= 255) {
				// §3.2.23 / §3.2.25: x levels at y speed
				int level = (p.on ? p.level10 : 0) + sign * params[0];
				on(p, true);
				p.setLevel10(level);
				p.speed = params[1];
				return List.of(levelFrame(p));
			}
		}
		return null;
	}

	/**
	 * Dimension writing (§3.4).
	 * @return the events, or null if not supported
	 */
	private List<String> write(LightPoint p, String dimension, int[] values) {
		switch (dimension) {
		case "1": // level at a speed (dimmer)
			if (!p.dimmer || values.length != 2 || values[0] < LightPoint.OFF_LEVEL100 || values[0] > 200
					|| values[1] < 0 || values[1] > 255) {
				return null;
			}
			on(p, values[0] != LightPoint.OFF_LEVEL100);
			if (p.on) {
				p.setLevel100(values[0]);
			}
			p.speed = values[1];
			return List.of(levelFrame(p));
		case "2": // temporization: on during hour*min*sec
			if (values.length != 3 || values[0] < 0 || values[0] > 255 || values[1] < 0 || values[1] > 59
					|| values[2] < 0 || values[2] > 59) {
				return null;
			}
			long ms = ((values[0] * 60L + values[1]) * 60L + values[2]) * 1000L;
			if (ms == 0) {
				on(p, false);
			} else {
				timedOn(p, ms);
			}
			return List.of(statusFrame(p));
		case "9": // max working time
			if (values.length != 1 || values[0] < 1 || values[0] > 100000) {
				return null;
			}
			p.maxWorkingTime = values[0];
			return List.of(dimensionFrame(p, "9", String.valueOf(values[0])));
		default:
			return null;
		}
	}

	private void on(LightPoint p, boolean on) {
		p.cancelTimer();
		p.blinking = 0;
		p.on = on;
	}

	private void timedOn(LightPoint p, long ms) {
		on(p, true);
		long end = System.currentTimeMillis() + ms;
		p.timerEnd = end;
		p.timer = scheduler.schedule(() -> expire(p, end), ms, TimeUnit.MILLISECONDS);
	}

	private void expire(LightPoint p, long end) {
		String event;
		synchronized (this) {
			if (p.timerEnd != end) {
				return; // another command since
			}
			p.timer = null;
			p.timerEnd = 0;
			p.on = false;
			event = statusFrame(p);
		}
		ControllerStateManagement.monitor(event);
	}

	// ------------------------------------------------------------------ Requests

	@Override
	public List<String> status(String command) {
		List<String> result = new ArrayList<>();
		List<String> monitorOnly = new ArrayList<>();
		try {
			CommandParser parser = CommandParser.parse(command);
			synchronized (this) {
				if (!status(parser, result, monitorOnly)) {
					result.clear();
					monitorOnly.clear();
					result.add(OpenWebNetConstant.NACK);
				}
			}
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Status request not supported [" + command + "]: " + e);
			result.clear();
			monitorOnly.clear();
			result.add(OpenWebNetConstant.NACK);
		}
		monitorOnly.forEach(ControllerStateManagement::monitor);
		return result;
	}

	private boolean status(CommandParser parser, List<String> result, List<String> monitorOnly) {
		String where = parser.getWhere();
		List<LightPoint> targets = targets(where);
		if (targets == null) {
			return false;
		}
		boolean point = isPoint(where);
		if (CommandEnum.STANDARD_REQUEST == parser.getType()) {
			// §3.3
			for (LightPoint p : targets) {
				result.add(statusFrame(p));
			}
			result.add(OpenWebNetConstant.ACK);
			return true;
		}
		if (CommandEnum.DIMENSION_REQUEST != parser.getType() || !parser.getDimensionParams().isEmpty()) {
			return false;
		}
		String dimension = parser.getDimension();
		if ("3".equals(dimension)) {
			// §3.5.3: only the points that are on
			for (LightPoint p : targets) {
				if (p.on) {
					result.add(statusFrame(p));
				}
			}
			result.add(OpenWebNetConstant.ACK);
			return true;
		}
		if (!point) {
			return false;
		}
		LightPoint p = targets.get(0);
		switch (dimension) {
		case "1": // §3.5.1: ACK, the value on the monitor only
			if (!p.dimmer) {
				return false;
			}
			monitorOnly.add(levelFrame(p));
			result.add(OpenWebNetConstant.ACK);
			return true;
		case "2": // §3.5.2: ACK, the value on the monitor only
			long remaining = p.timerEnd == 0 ? 0 : Math.max(0, (p.timerEnd - System.currentTimeMillis() + 999) / 1000);
			monitorOnly.add(dimensionFrame(p, "2", (remaining / 3600) + "*" + (remaining % 3600 / 60) + "*" + (remaining % 60)));
			result.add(OpenWebNetConstant.ACK);
			return true;
		case "8": // §3.5.4
			result.add(dimensionFrame(p, "8", String.valueOf(p.workingTime())));
			result.add(OpenWebNetConstant.ACK);
			return true;
		case "9": // §3.5.5
			result.add(dimensionFrame(p, "9", String.valueOf(p.maxWorkingTime)));
			result.add(OpenWebNetConstant.ACK);
			return true;
		default:
			return false;
		}
	}

	// ------------------------------------------------------------------ Frames

	/** *1*<what>*<where>## */
	private String frame(int what, String where) {
		return "*" + getWho() + "*" + what + "*" + where + "##";
	}

	private String statusFrame(LightPoint p) {
		return frame(p.statusWhat(), p.where);
	}

	/** *#1*<where>*1*<level100>*<speed>## */
	private String levelFrame(LightPoint p) {
		return dimensionFrame(p, "1", p.currentLevel100() + "*" + p.speed);
	}

	private String dimensionFrame(LightPoint p, String dimension, String values) {
		return "*#" + getWho() + "*" + p.where + "*" + dimension + "*" + values + "##";
	}

	private static List<String> values(List<DimensionValue> list) {
		List<String> result = new ArrayList<>();
		for (DimensionValue dv : list) {
			result.add(dv.getValue());
		}
		return result;
	}

	private static int[] ints(List<String> values) {
		return values.stream().mapToInt(Integer::parseInt).toArray();
	}

	@Override
	public String toString() {
		return "LightSimulator " + points.keySet() + " groups " + groups;
	}
}
