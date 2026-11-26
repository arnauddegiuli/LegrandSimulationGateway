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


import java.text.MessageFormat;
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
 * Energy management (WHO 18) simulator.
 * <p>
 * Supported:
 * <ul>
 * <li>{@code *#18*<where>*113##}: active power (random value).</li>
 * <li>{@code *#18*<where>*51##}, {@code 53}, {@code 54}: totalizers (values of energydimension.properties).</li>
 * <li>{@code *#18*<where>*#1200#1*<minutes>##}: subscription to the active power. During {@code <minutes>}
 * minutes (0 to 255, 0 stops it) the active power is sent on the monitor sessions every few seconds.</li>
 * </ul>
 * Anything else (unknown counter, unknown dimension, energy history 511 / 513 / 514, command 57...) gets a NACK.
 */
public class EnergySimulator implements ControllerSimulator {

	/** System property: period of the active power sent during a subscription, in milliseconds. */
	public static final String SUBSCRIPTION_PERIOD_PROPERTY = "simulator.energy.subscriptionPeriodMs";
	private static final long DEFAULT_SUBSCRIPTION_PERIOD_MS = 3000;

	/** Dimension of the active power subscription (chapter 5.2.15 / 5.2.16). */
	static final String ACTIVE_POWER_SUBSCRIPTION = "1200";
	/** Parameter of the 1200 dimension: 1 = active power. */
	private static final String ACTIVE_POWER_SUBSCRIPTION_TYPE = "1";
	private static final int MAX_SUBSCRIPTION_MINUTES = 255;

	private static StatusManager statusList;
	private static DimensionManager dimensionListManager;
	private final Log log = new Log(EnergySimulator.class.getSimpleName());

	private final Random random = new Random();
	private final Map<String, ScheduledFuture<?>> subscriptions = new ConcurrentHashMap<>();
	private final long subscriptionPeriodMs;
	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "energy-active-power-subscription");
		t.setDaemon(true);
		return t;
	});

	public EnergySimulator(StatusManager statusList, DimensionManager sm) {
		EnergySimulator.statusList = statusList;
		dimensionListManager = sm;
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
			// TODO 57, 58, 59, 510...
			log.finest(Log.Session.SERVER, "Command not supported [" + command + "]");
			return OpenWebNetConstant.NACK;
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Command not supported [" + command + "]: " + e);
			return OpenWebNetConstant.NACK;
		}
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

	@Override
	public List<String> status(String command) {
		List<String> result = new ArrayList<>();
		try {
			CommandParser parser = CommandParser.parse(command);
			String status = updateStatus(parser.getWhere(), parser);
			if (status == null) {
				result.add(OpenWebNetConstant.NACK);
			} else {
				result.add(status);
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
	private String updateStatus(String where, CommandParser parser) {
		if (CommandEnum.DIMENSION_REQUEST != parser.getType()) {
			// Status request (*#18*where##), or a dimension with its values: not supported
			if (parser.getDimension() == null && statusList.containsKey(where)) {
				String what = statusList.get(where);
				return MessageFormat.format(OpenWebNetConstant.COMMAND, new Object[] {getWho(), what, where});
			}
			log.finest(Log.Session.SERVER, "Request not supported for counter [" + where + "]");
			return null;
		}

		String dimension = parser.getDimension();
		if (!parser.getDimensionParams().isEmpty()) {
			// TODO energy history: 511#M#D, 512#M, 513#M, 514#M
			log.finest(Log.Session.SERVER, "Dimension not supported [" + where + ":" + dimension + parser.getDimensionParams() + "]");
			return null;
		}
		if (!dimensionListManager.containsKey(where + "-" + dimension)) {
			log.finest(Log.Session.SERVER, "Unknown counter or dimension [" + where + ":" + dimension + "]");
			return null;
		}

		// TODO chapter 5.2.20 Request energy totalizer per month 52
		// TODO chapter 5.2.24 Request totalizers 72
		if (CounterConverter.CounterDimension.ACTIVE_POWER.getCode().equals(dimension)) {
			// Chapter 5.2.18 Request active power 113
			return activePower(where);
		} else if (CounterConverter.CounterDimension.ENERGY_UNIT_TOTALIZER.getCode().equals(dimension)
				|| CounterConverter.CounterDimension.PARTIAL_TOTALIZER_FOR_CURRENT_MONTH.getCode().equals(dimension)
				|| CounterConverter.CounterDimension.PARTIAL_TOTALIZER_FOR_CURRENT_DAY.getCode().equals(dimension)) {
			// chapter 5.2.19 Request energy totalizer 51
			// chapter 5.2.21 Request partial totalizer for current month 53
			// chapter 5.2.22 Request partial totalizer for current day 54
			List<DimensionValue> dimensionList = dimensionListManager.get(where + "-" + dimension);
			StringBuilder sb = new StringBuilder();
			for (DimensionValue dv : dimensionList) {
				sb.append(dv.getValue());
				sb.append(OpenWebNetConstant.DIMENSION_SEPARATOR);
			}
			sb.setLength(sb.length() - 1);
			return MessageFormat.format(OpenWebNetConstant.DIMENSION_18_STATUS_RESULT, new Object[] {
					getWho(), where, dimension, sb.toString() });
		}
		log.finest(Log.Session.SERVER, "Dimension not supported [" + where + ":" + dimension + "]");
		return null;
	}

	/**
	 * @return the active power frame of a counter: *#18*where*113*watt##
	 */
	private String activePower(String where) {
		return MessageFormat.format(OpenWebNetConstant.DIMENSION_18_STATUS_RESULT, new Object[] {
				getWho(), where, CounterConverter.CounterDimension.ACTIVE_POWER.getCode(),
				String.valueOf(random.nextInt(14000)) });
	}

	/**
	 * A counter exists if it has at least one dimension in energydimension.properties.
	 */
	private boolean isKnownCounter(String where) {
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

	/**
	 * A real gateway doesn't send the subscription (*#18*where*#1200#1*minutes##) on the monitor: it sends the active
	 * power.
	 */
	@Override
	public boolean isSentOnMonitor(String command) {
		return false;
	}

	@Override
	public String getWho() {
		return CounterConverter.OPEN_WEB_WHO;
	}
}
