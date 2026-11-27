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
import com.domosnap.engine.adapter.openwebnet.conversion.shutter.ShutterStatusConverter;
import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.controllermodules.ControllerSimulator;
import com.domosnap.simulationServer.controllermodules.StatusManager;
import com.domosnap.simulationServer.controllermodules.Where;

/**
 * Automation (WHO 2, shutters) simulator, following "Automation" version 1.0 (doc/WHO_2.pdf).
 * <p>
 * Configuration (automation.properties): the shutters (see {@link ShutterPoint#fromConfiguration(String, String)})
 * and {@code group.<G>=<where>,...}: the shutters of the group #G.
 * Supported: what 0, 1, 2 (§3.0.1); 10#priority, 11#step#priority, 12#step#priority (advanced, §3.0.2); status
 * request (§3.0.4, §3.0.5); dimension 10 request (advanced, §3.0.6); dimension 11 GoToLevel
 * {@code *#2*<where>*#11#<priority>*<level>##} (advanced, §3.0.7). Same where as WHO 1 (see {@link Where}).
 * <p>
 * Monitor, for a command on a shutter: the what ({@code *2*<what>*<where>##}), and for an advanced actuator
 * {@code *2*1000#<what>*<where>##} and the dimension 10 before it; when the shutter reaches the end of its travel
 * or its level: (the dimension 10 and) {@code *2*0*<where>##}. A command on an area, a group or the general is sent
 * as it is, then each shutter sends its end of travel.
 */
public class AutomationSimulator implements ControllerSimulator {


	private static AutomationSimulator instance;

	private final Log log = new Log(AutomationSimulator.class.getSimpleName());
	/** The states: the single source of truth, also read by the Felix shell commands. */
	private StatusManager<ShutterPoint> points = new StatusManager<>();
	private final Map<String, List<String>> groups = new HashMap<>();
	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "shutter-movements");
		t.setDaemon(true);
		return t;
	});

	/**
	 * @param sm the states of the shutters, created with {@link ShutterPoint#fromConfiguration(String, String)}
	 *           (see {@link ShutterPoint#statusManager(java.io.InputStream)})
	 */
	public AutomationSimulator(StatusManager<ShutterPoint> sm) {
		use(sm);
		instance = this;
	}

	/**
	 * Use other states (Felix shell command automation:loadConfiguration).
	 */
	public static void setStatusManager(StatusManager<ShutterPoint> statusList) {
		if (instance != null) {
			instance.use(statusList);
		}
	}

	/**
	 * @return the states of the shutters, by address
	 */
	public StatusManager<ShutterPoint> getStatusManager() {
		return points;
	}

	private synchronized void use(StatusManager<ShutterPoint> sm) {
		points.values().forEach(ShutterPoint::dispose);
		points = sm;
		groups.clear();
		groups.putAll(Where.groups(sm.getConfiguration()));
	}

	public void shutdown() {
		scheduler.shutdownNow();
	}

	@Override
	public String getWho() {
		return new ShutterStatusConverter().getOpenWebWho();
	}

	/**
	 * A command on a shutter sends its own events; a command on an area, a group or the general is sent as it is.
	 */
	@Override
	public boolean isSentOnMonitor(String command) {
		try {
			CommandParser parser = CommandParser.parse(command);
			return CommandEnum.STANDARD_COMMAND == parser.getType() && !Where.isPoint(parser.getWhere());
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
		List<ShutterPoint> targets = Where.resolve(where, points, groups, p -> p.area);
		if (targets == null) {
			return OpenWebNetConstant.NACK;
		}
		boolean point = Where.isPoint(where);
		long now = System.currentTimeMillis();

		if (CommandEnum.STANDARD_COMMAND == parser.getType()) {
			int what = Integer.parseInt(parser.getWhat());
			int[] params = ints(parser.getWhatParams());
			for (ShutterPoint p : targets) {
				List<String> pointEvents = apply(p, what, params, now);
				if (pointEvents == null && point) {
					return OpenWebNetConstant.NACK;
				}
				if (pointEvents != null && point) {
					events.addAll(pointEvents);
				}
			}
			return OpenWebNetConstant.ACK;
		}

		if (CommandEnum.DIMENSION_WRITE == parser.getType() && "11".equals(parser.getDimension())) {
			// §3.0.7.1 GoToLevel: *#2*<where>*#11#<priority>*<level>##
			int[] params = ints(parser.getDimensionParams());
			int[] values = ints(values(parser.getDimensionList()));
			if (params.length != 1 || values.length != 1 || values[0] < 0 || values[0] > 100) {
				return OpenWebNetConstant.NACK;
			}
			for (ShutterPoint p : targets) {
				if (p.type != ShutterPoint.Type.ADVANCED) {
					if (point) {
						return OpenWebNetConstant.NACK;
					}
					continue;
				}
				p.priority = params[0];
				double current = p.currentLevel(now);
				int direction = values[0] > current ? 1 : values[0] < current ? -1 : 0;
				List<String> pointEvents = move(p, direction, values[0], false, now);
				if (point) {
					events.addAll(pointEvents);
				}
			}
			return OpenWebNetConstant.ACK;
		}
		return OpenWebNetConstant.NACK;
	}

	/**
	 * @return the events for this shutter, or null if the what is not supported by it
	 */
	private List<String> apply(ShutterPoint p, int what, int[] params, long now) {
		if (what >= 0 && what <= 2 && params.length == 0) {
			if (p.type == ShutterPoint.Type.FIXED) {
				p.fixedWhat = what;
				return List.of(frame(what, p.where));
			}
			if (what == 0) {
				return move(p, 0, 0, false, now);
			}
			return move(p, what == 1 ? 1 : -1, what == 1 ? 100 : 0, false, now);
		}
		if (p.type != ShutterPoint.Type.ADVANCED) {
			return null;
		}
		if (what == 10 && params.length <= 1) {
			// StopAdvanced: 10#<priority>
			if (params.length == 1) {
				p.priority = params[0];
			}
			return move(p, 0, 0, false, now);
		}
		if ((what == 11 || what == 12) && params.length <= 2) {
			// UpAdvanced / DownAdvanced: 11#<step>#<priority>; no step or 100 = all opened / closed
			int step = params.length >= 1 ? params[0] : 100;
			if (step < 1 || step > 100) {
				return null;
			}
			if (params.length == 2) {
				p.priority = params[1];
			}
			double current = p.currentLevel(now);
			int direction = what == 11 ? 1 : -1;
			double target = Math.max(0, Math.min(100, current + direction * step));
			return move(p, direction, target, step < 100, now);
		}
		return null;
	}

	/**
	 * Start a movement (direction 0 = stop) of a shutter with a position.
	 * @return the events of the start (the end is sent by a timer)
	 */
	private List<String> move(ShutterPoint p, int direction, double target, boolean step, long now) {
		p.freeze(now);
		List<String> events = new ArrayList<>();
		int what = direction > 0 ? 1 : direction < 0 ? 2 : 0;
		if (direction != 0) {
			// Already there: the timer sends the end at once
			p.direction = direction;
			p.target = target;
			p.step = step;
			p.moveStart = now;
			long movement = p.movement;
			long duration = (long) (Math.abs(target - p.level) / 100.0 * p.travelMs);
			p.timer = scheduler.schedule(() -> arrive(p, movement), duration, TimeUnit.MILLISECONDS);
		}
		if (p.type == ShutterPoint.Type.ADVANCED) {
			events.add("*" + getWho() + "*1000#" + what + "*" + p.where + "##");
			events.add(dimension10(p, now));
		}
		events.add(frame(what, p.where));
		return events;
	}

	private void arrive(ShutterPoint p, long movement) {
		List<String> events;
		synchronized (this) {
			if (p.movement != movement) {
				return; // another command since
			}
			long now = System.currentTimeMillis();
			p.level = p.target;
			p.direction = 0;
			p.step = false;
			p.timer = null;
			p.movement++;
			events = endEvents(p, now);
		}
		events.forEach(ControllerStateManagement::monitor);
	}

	private List<String> endEvents(ShutterPoint p, long now) {
		List<String> events = new ArrayList<>();
		if (p.type == ShutterPoint.Type.ADVANCED) {
			events.add(dimension10(p, now));
		}
		events.add(frame(0, p.where));
		return events;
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
		List<ShutterPoint> targets = Where.resolve(where, points, groups, p -> p.area);
		if (targets == null) {
			return false;
		}
		long now = System.currentTimeMillis();
		if (CommandEnum.STANDARD_REQUEST == parser.getType()) {
			// §3.0.4 / §3.0.5: the what; an advanced actuator also sends its dimension 10 on the monitor
			for (ShutterPoint p : targets) {
				result.add(frame(p.what(), p.where));
				if (p.type == ShutterPoint.Type.ADVANCED) {
					monitorOnly.add(dimension10(p, now));
				}
			}
			result.add(OpenWebNetConstant.ACK);
			return true;
		}
		if (CommandEnum.DIMENSION_REQUEST == parser.getType() && "10".equals(parser.getDimension())
				&& parser.getDimensionParams().isEmpty()) {
			// §3.0.6.1: advanced actuators only
			for (ShutterPoint p : targets) {
				if (p.type == ShutterPoint.Type.ADVANCED) {
					result.add(dimension10(p, now));
				} else if (Where.isPoint(where)) {
					return false;
				}
			}
			result.add(OpenWebNetConstant.ACK);
			return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ Frames

	/** *2*<what>*<where>## */
	private String frame(int what, String where) {
		return "*" + getWho() + "*" + what + "*" + where + "##";
	}

	/** *#2*<where>*10*<shutterStatus>*<shutterLevel>*<shutterPriority>*<shutterInfo>## */
	private String dimension10(ShutterPoint p, long now) {
		return "*#" + getWho() + "*" + p.where + "*10*" + p.shutterStatus() + "*" + p.shutterLevel(now) + "*"
				+ p.priority + "*0##";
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
}
