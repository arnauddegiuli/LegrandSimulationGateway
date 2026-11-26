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


import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import com.domosnap.engine.Log;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.dimension.DimensionValue;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.counter.CounterConverter;
import com.domosnap.simulationServer.ControllerStateManagement;
import com.domosnap.simulationServer.controllermodules.ControllerSimulator;
import com.domosnap.simulationServer.controllermodules.DimensionManager;
import com.domosnap.simulationServer.controllermodules.StatusManager;

/**
 * Energy management (WHO 18) simulator, following "Open Web Net Protocol - Energy Management Functions" 1.0.0
 * (doc/WHO_18.pdf). The consumption is simulated by {@link EnergyHistory}: all the values are consistent.
 * <p>
 * Requests (answer on the command session, then ACK, and on the monitor):
 * <ul>
 * <li>{@code *#18*<w>*113##} active power (W), §5.2.18;</li>
 * <li>{@code *#18*<w>*51##} energy totalizer (Wh), §5.2.19: value of energydimension.properties plus the current
 * year;</li>
 * <li>{@code *#18*<w>*52#<yy>#<M>##} energy of a month, §5.2.20;</li>
 * <li>{@code *#18*<w>*53##} current month, {@code 54} current day, §5.2.21 / §5.2.22;</li>
 * <li>{@code *#18*<w>*511#<M>#<D>##} energy of a day hour by hour (tags 1 to 24, then 25 = total), §5.2.17. The
 * spec has no year: a date after today is in the previous year.</li>
 * </ul>
 * Commands (ACK, then the frames on the monitor only):
 * <ul>
 * <li>{@code *18*57#<M>#<D>*<w>##}: the 511 frames, §5.1.3;</li>
 * <li>{@code *18*58#<M>*<w>##}: 512 frames, average of each hour on the month (25 = average of a day), §5.1.4;</li>
 * <li>{@code *18*59#<M>*<w>##}: 513 frames, each day of the month of the current year, §5.1.5;</li>
 * <li>{@code *18*510#<M>*<w>##}: 514 frames, each day of the month of the previous year, §5.1.6;</li>
 * <li>{@code *#18*<w>*#1200#1*<minutes>##}: active power subscription, §5.2.15 / §5.2.16. The subscription is
 * confirmed on the monitor ({@code *#18*<w>*1200#1*<minutes>##}), then the active power is sent every few seconds
 * during {@code <minutes>} minutes (0 stops it).</li>
 * </ul>
 * Anything else gets a NACK: unknown counter or dimension, requests 512 / 513 / 514 (not in the spec: only the
 * commands 58 / 59 / 510 send them), actuators and Stop &amp; Go (71, 72, 73, 250 to 263, 26, 27, 74, 75).
 */
public class EnergySimulator implements ControllerSimulator {

	/** System property: period of the active power sent during a subscription, in milliseconds. */
	public static final String SUBSCRIPTION_PERIOD_PROPERTY = "simulator.energy.subscriptionPeriodMs";
	private static final long DEFAULT_SUBSCRIPTION_PERIOD_MS = 3000;
	/** Delay before sending on the monitor the frames asked by a command, so that the ACK comes first. */
	private static final long COMMAND_FRAMES_DELAY_MS = 100;

	static final String ACTIVE_POWER_SUBSCRIPTION = "1200";
	private static final String ACTIVE_POWER_SUBSCRIPTION_TYPE = "1";
	private static final int MAX_SUBSCRIPTION_MINUTES = 255;

	private static final String ENERGY_OF_MONTH = "52";
	private static final String DAILY_ON_HOURLY_BASIS = "511";
	private static final String MONTHLY_AVERAGE_ON_HOURLY_BASIS = "512";
	private static final String CURRENT_YEAR_ON_DAILY_BASIS = "513";
	private static final String LAST_YEAR_ON_DAILY_BASIS = "514";
	private static final String START_SENDING_DAILY = "57";
	private static final String START_SENDING_MONTHLY_AVERAGE = "58";
	private static final String START_SENDING_CURRENT_YEAR = "59";
	private static final String START_SENDING_LAST_YEAR = "510";
	/** Tag of the total in the 511 and 512 frames. */
	private static final int TOTAL_TAG = 25;

	private static StatusManager statusList;
	private static DimensionManager dimensionListManager;
	private final Log log = new Log(EnergySimulator.class.getSimpleName());

	private final EnergyHistory history;
	private final Random random = new Random();
	private final Map<String, ScheduledFuture<?>> subscriptions = new ConcurrentHashMap<>();
	private final long subscriptionPeriodMs;
	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "energy-monitor-frames");
		t.setDaemon(true);
		return t;
	});

	public EnergySimulator(StatusManager statusList, DimensionManager sm) {
		this(statusList, sm, Clock.systemDefaultZone());
	}

	/**
	 * @param clock clock of the simulated consumption (a fixed clock gives fixed values, for the tests)
	 */
	public EnergySimulator(StatusManager statusList, DimensionManager sm, Clock clock) {
		EnergySimulator.statusList = statusList;
		dimensionListManager = sm;
		history = new EnergyHistory(clock);
		subscriptionPeriodMs = Long.getLong(SUBSCRIPTION_PERIOD_PROPERTY, DEFAULT_SUBSCRIPTION_PERIOD_MS);
	}

	public static void setStatusManager(DimensionManager dimensionListManager) {
		EnergySimulator.dimensionListManager = dimensionListManager;
	}

	/**
	 * Stop all the subscriptions. Called when the module stops.
	 */
	public void shutdown() {
		scheduler.shutdownNow();
		subscriptions.clear();
	}

	@Override
	public String getWho() {
		return CounterConverter.OPEN_WEB_WHO;
	}

	/**
	 * The commands are not sent on the monitor: a real gateway sends their result (the active power, the 511...
	 * frames) instead.
	 */
	@Override
	public boolean isSentOnMonitor(String command) {
		return false;
	}

	// ------------------------------------------------------------------ Commands

	@Override
	public String execute(String command) {
		try {
			CommandParser parser = CommandParser.parse(command);
			String where = parser.getWhere();
			if (!isKnownCounter(where)) {
				log.finest(Log.Session.SERVER, "Counter doesn't exist [" + command + "]");
				return OpenWebNetConstant.NACK;
			}
			if (CommandEnum.DIMENSION_WRITE == parser.getType()
					&& ACTIVE_POWER_SUBSCRIPTION.equals(parser.getDimension())
					&& List.of(ACTIVE_POWER_SUBSCRIPTION_TYPE).equals(parser.getDimensionParams())) {
				return subscribe(where, parser.getDimensionList());
			}
			if (CommandEnum.STANDARD_COMMAND == parser.getType()) {
				List<String> frames = commandFrames(where, parser.getWhat(), ints(parser.getWhatParams()));
				if (frames != null) {
					scheduler.schedule(() -> frames.forEach(ControllerStateManagement::monitor),
							COMMAND_FRAMES_DELAY_MS, TimeUnit.MILLISECONDS);
					return OpenWebNetConstant.ACK;
				}
			}
			log.finest(Log.Session.SERVER, "Command not supported [" + command + "]");
			return OpenWebNetConstant.NACK;
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Command not supported [" + command + "]: " + e);
			return OpenWebNetConstant.NACK;
		}
	}

	/**
	 * @return the frames to send on the monitor for a command 57, 58, 59 or 510, or null if not supported
	 */
	private List<String> commandFrames(String where, String what, int[] params) {
		if (START_SENDING_DAILY.equals(what) && params.length == 2) {
			LocalDate date = dayOfHistory(params[0], params[1]);
			return date == null ? null : dailyOnHourlyBasis(where, date);
		} else if (params.length == 1 && validMonth(params[0])) {
			int month = params[0];
			LocalDate today = history.today();
			if (START_SENDING_MONTHLY_AVERAGE.equals(what)) {
				int year = month > today.getMonthValue() ? today.getYear() - 1 : today.getYear();
				return monthlyAverageOnHourlyBasis(where, YearMonth.of(year, month));
			} else if (START_SENDING_CURRENT_YEAR.equals(what)) {
				return monthOnDailyBasis(where, CURRENT_YEAR_ON_DAILY_BASIS, YearMonth.of(today.getYear(), month));
			} else if (START_SENDING_LAST_YEAR.equals(what)) {
				return monthOnDailyBasis(where, LAST_YEAR_ON_DAILY_BASIS, YearMonth.of(today.getYear() - 1, month));
			}
		}
		// TODO actuators and Stop & Go: 26, 27, 71, 73, 74, 75
		return null;
	}

	/**
	 * Start (or stop for 0 minute) sending the active power of a counter on the monitor sessions.
	 */
	private String subscribe(String where, List<DimensionValue> values) {
		int minutes;
		try {
			if (values.size() != 1) {
				return OpenWebNetConstant.NACK;
			}
			minutes = Integer.parseInt(values.get(0).getValue());
		} catch (NumberFormatException e) {
			return OpenWebNetConstant.NACK;
		}
		if (minutes < 0 || minutes > MAX_SUBSCRIPTION_MINUTES) {
			return OpenWebNetConstant.NACK;
		}

		ScheduledFuture<?> previous = subscriptions.remove(where);
		if (previous != null) {
			previous.cancel(false);
		}
		// Event of §5.2.15 / §5.2.16: the subscription is confirmed on the monitor
		ControllerStateManagement.monitor("*#" + getWho() + "*" + where + "*" + ACTIVE_POWER_SUBSCRIPTION + "#"
				+ ACTIVE_POWER_SUBSCRIPTION_TYPE + "*" + minutes + "##");
		if (minutes == 0) {
			log.fine(Log.Session.SERVER, "End of the active power subscription of counter [" + where + "]");
			return OpenWebNetConstant.ACK;
		}

		long end = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(minutes);
		log.fine(Log.Session.SERVER, "Active power subscription of counter [" + where + "] for " + minutes + " min");
		ScheduledFuture<?>[] self = new ScheduledFuture<?>[1];
		self[0] = scheduler.scheduleAtFixedRate(() -> {
			if (System.currentTimeMillis() >= end) {
				subscriptions.remove(where, self[0]);
				self[0].cancel(false);
				log.fine(Log.Session.SERVER, "Active power subscription of counter [" + where + "] expired");
				return;
			}
			ControllerStateManagement.monitor(activePower(where));
		}, subscriptionPeriodMs, subscriptionPeriodMs, TimeUnit.MILLISECONDS);
		subscriptions.put(where, self[0]);
		return OpenWebNetConstant.ACK;
	}

	// ------------------------------------------------------------------ Requests

	@Override
	public List<String> status(String command) {
		List<String> result = new ArrayList<>();
		try {
			CommandParser parser = CommandParser.parse(command);
			List<String> frames = updateStatus(parser.getWhere(), parser);
			if (frames == null) {
				result.add(OpenWebNetConstant.NACK);
			} else {
				result.addAll(frames);
				result.add(OpenWebNetConstant.ACK);
			}
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Status request not supported [" + command + "]: " + e);
			result.clear();
			result.add(OpenWebNetConstant.NACK);
		}
		return result;
	}

	/**
	 * @return the answer to the request, or null if the counter, the dimension or the request is not supported.
	 */
	private List<String> updateStatus(String where, CommandParser parser) {
		if (CommandEnum.DIMENSION_REQUEST != parser.getType()) {
			// Status request (*#18*where##), or a dimension with its values: not supported
			if (parser.getDimension() == null && statusList.containsKey(where)) {
				return List.of(statusFrame(statusList.get(where), where));
			}
			log.finest(Log.Session.SERVER, "Request not supported for counter [" + where + "]");
			return null;
		}
		if (!isKnownCounter(where)) {
			log.finest(Log.Session.SERVER, "Unknown counter [" + where + "]");
			return null;
		}

		String dimension = parser.getDimension();
		int[] params = ints(parser.getDimensionParams());
		LocalDate today = history.today();
		if (params.length == 0) {
			if (CounterConverter.CounterDimension.ACTIVE_POWER.getCode().equals(dimension)) {
				return List.of(activePower(where));
			} else if (CounterConverter.CounterDimension.ENERGY_UNIT_TOTALIZER.getCode().equals(dimension)) {
				return List.of(frame(where, dimension, totalizerBase(where) + history.currentYear(where)));
			} else if (CounterConverter.CounterDimension.PARTIAL_TOTALIZER_FOR_CURRENT_MONTH.getCode().equals(dimension)) {
				return List.of(frame(where, dimension, history.month(where, YearMonth.from(today))));
			} else if (CounterConverter.CounterDimension.PARTIAL_TOTALIZER_FOR_CURRENT_DAY.getCode().equals(dimension)) {
				return List.of(frame(where, dimension, history.day(where, today)));
			}
		} else if (DAILY_ON_HOURLY_BASIS.equals(dimension) && params.length == 2) {
			LocalDate date = dayOfHistory(params[0], params[1]);
			return date == null ? null : dailyOnHourlyBasis(where, date);
		} else if (ENERGY_OF_MONTH.equals(dimension) && params.length == 2 && params[0] >= 0 && params[0] <= 99
				&& validMonth(params[1])) {
			YearMonth month = YearMonth.of(2000 + params[0], params[1]);
			if (month.isAfter(YearMonth.from(today))) {
				return null;
			}
			return List.of(frame(where, ENERGY_OF_MONTH + "#" + params[0] + "#" + params[1],
					history.month(where, month)));
		}
		// TODO 72 (totalizers), 71 (actuators), 73 (differential current), 250 to 263 (Stop & Go)
		log.finest(Log.Session.SERVER, "Dimension not supported [" + where + ":" + dimension + "]");
		return null;
	}

	// ------------------------------------------------------------------ Frames

	/** 511 frames: tags 1 to 24 (hours), then 25 = total of the day. */
	private List<String> dailyOnHourlyBasis(String where, LocalDate date) {
		String dimension = DAILY_ON_HOURLY_BASIS + "#" + date.getMonthValue() + "#" + date.getDayOfMonth();
		List<String> frames = new ArrayList<>();
		long total = 0;
		for (int tag = 1; tag <= 24; tag++) {
			int wh = history.hour(where, date, tag);
			total += wh;
			frames.add(frame(where, dimension, tag + "*" + wh));
		}
		frames.add(frame(where, dimension, TOTAL_TAG + "*" + total));
		return frames;
	}

	/** 512 frames: average of each hour on the days of the month up to today, then 25 = sum (average of a day). */
	private List<String> monthlyAverageOnHourlyBasis(String where, YearMonth month) {
		String dimension = MONTHLY_AVERAGE_ON_HOURLY_BASIS + "#" + month.getMonthValue();
		LocalDate today = history.today();
		int days = 0;
		long[] sums = new long[24];
		for (int day = 1; day <= month.lengthOfMonth() && !month.atDay(day).isAfter(today); day++) {
			days++;
			for (int tag = 1; tag <= 24; tag++) {
				sums[tag - 1] += history.hour(where, month.atDay(day), tag);
			}
		}
		List<String> frames = new ArrayList<>();
		long total = 0;
		for (int tag = 1; tag <= 24; tag++) {
			long average = days == 0 ? 0 : Math.round((double) sums[tag - 1] / days);
			total += average;
			frames.add(frame(where, dimension, tag + "*" + average));
		}
		frames.add(frame(where, dimension, TOTAL_TAG + "*" + total));
		return frames;
	}

	/** 513 or 514 frames: one per day of the month (tag = day), 0 for the days in the future. */
	private List<String> monthOnDailyBasis(String where, String dimensionCode, YearMonth month) {
		String dimension = dimensionCode + "#" + month.getMonthValue();
		List<String> frames = new ArrayList<>();
		for (int day = 1; day <= month.lengthOfMonth(); day++) {
			frames.add(frame(where, dimension, day + "*" + history.day(where, month.atDay(day))));
		}
		return frames;
	}

	/** *#18*where*113*watt## */
	private String activePower(String where) {
		return frame(where, CounterConverter.CounterDimension.ACTIVE_POWER.getCode(),
				history.activePower(where, random));
	}

	/** *#18*where*dimension*values## */
	private String frame(String where, String dimension, Object values) {
		return "*#" + getWho() + "*" + where + "*" + dimension + "*" + values + "##";
	}

	private String statusFrame(String what, String where) {
		return "*" + getWho() + "*" + what + "*" + where + "##";
	}

	// ------------------------------------------------------------------ Helpers

	/**
	 * The spec gives no year for 511 / 57: the day of the current year, or of the previous year if it is after today.
	 * @return the date, or null if it doesn't exist
	 */
	private LocalDate dayOfHistory(int month, int day) {
		LocalDate today = history.today();
		try {
			LocalDate date = LocalDate.of(today.getYear(), month, day);
			return date.isAfter(today) ? LocalDate.of(today.getYear() - 1, month, day) : date;
		} catch (DateTimeException e) {
			return null;
		}
	}

	private static boolean validMonth(int month) {
		return month >= 1 && month <= 12;
	}

	/**
	 * @return the base of the totalizer 51: value of energydimension.properties (energy before the current year)
	 */
	private static long totalizerBase(String where) {
		List<DimensionValue> values = dimensionListManager.get(where + "-"
				+ CounterConverter.CounterDimension.ENERGY_UNIT_TOTALIZER.getCode());
		return values == null || values.isEmpty() ? 0 : Long.parseLong(values.get(0).getValue());
	}

	private static int[] ints(List<String> params) {
		int[] result = new int[params.size()];
		for (int i = 0; i < result.length; i++) {
			result[i] = Integer.parseInt(params.get(i));
		}
		return result;
	}

	/**
	 * A counter exists if it has at least one dimension in energydimension.properties.
	 */
	private static boolean isKnownCounter(String where) {
		if (where == null || where.isEmpty()) {
			return false;
		}
		String prefix = where + "-";
		for (String key : dimensionListManager.keySet()) {
			if (key.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}
}
