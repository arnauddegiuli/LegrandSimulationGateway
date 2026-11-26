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

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import com.domosnap.engine.Log;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.CommandEnum;
import com.domosnap.engine.adapter.openwebnet.conversion.core.dimension.DimensionValue;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.gateway.GatewayStatusConverter;
import com.domosnap.engine.adapter.openwebnet.conversion.gateway.GatewayStatusConverter.GatewayDimension;
import com.domosnap.simulationServer.controllermodules.ControllerSimulator;

/**
 * Gateway (WHO 13) simulator: a fixed simulated gateway (see gateway.properties) with its own clock.
 * <p>
 * A request {@code *#13**<dim>##} gets {@code *#13**<dim>*<values>##} then ACK, as a real gateway (empty where).
 * The writes {@code *#13**#0*...##} (time), {@code *#13**#1*...##} (date) and {@code *#13**#22*...##} (date and
 * time) change the simulated clock. Formats:
 * <ul>
 * <li>time zone: sign (0 = +, 1 = -) then hours on 2 digits: 001 = GMT+1, 105 = GMT-5;</li>
 * <li>day of the week: 00 (Sunday) to 06;</li>
 * <li>IP address, net mask and MAC address: bytes in decimal.</li>
 * </ul>
 */
public class GatewaySimulator implements ControllerSimulator {

	static final String CONFIGURATION = "gateway.properties";

	private final Log log = new Log(GatewaySimulator.class.getSimpleName());
	private final Properties configuration;
	private final Instant startTime = Instant.now();

	/** Difference between the simulated clock and the system clock. */
	private Duration clockOffset = Duration.ZERO;
	/** Time zone of the simulated clock. */
	private ZoneId clockZone = ZoneId.systemDefault();

	/**
	 * Gateway with the configuration gateway.properties of this module.
	 */
	public GatewaySimulator() {
		this(loadDefaultConfiguration());
	}

	/**
	 * @param configuration the simulated gateway: model, ip, netmask, mac, firmware, kernel, distribution
	 *                      (see gateway.properties)
	 */
	public GatewaySimulator(Properties configuration) {
		this.configuration = configuration;
	}

	private static Properties loadDefaultConfiguration() {
		Properties p = new Properties();
		try (InputStream is = GatewaySimulator.class.getResourceAsStream("/" + CONFIGURATION)) {
			if (is != null) {
				p.load(is);
			}
		} catch (IOException e) {
			new Log(GatewaySimulator.class.getSimpleName()).severe(Log.Session.SERVER,
					"Impossible to read " + CONFIGURATION + ": " + e.getMessage());
		}
		return p;
	}

	@Override
	public String getWho() {
		return GatewayStatusConverter.OPEN_WEB_WHO;
	}

	// ------------------------------------------------------------------ Clock

	/**
	 * @return the current date and time of the simulated gateway
	 */
	public synchronized ZonedDateTime now() {
		return Instant.now().plus(clockOffset).atZone(clockZone);
	}

	/**
	 * Change the simulated clock.
	 */
	public synchronized void setClock(ZonedDateTime dateTime) {
		clockOffset = Duration.between(Instant.now(), dateTime.toInstant());
		clockZone = dateTime.getZone();
		log.fine(Log.Session.SERVER, "Gateway clock set to " + dateTime);
	}

	// ------------------------------------------------------------------ Writes

	@Override
	public String execute(String command) {
		try {
			CommandParser parser = CommandParser.parse(command);
			if (CommandEnum.DIMENSION_WRITE != parser.getType() || !parser.getDimensionParams().isEmpty()) {
				return OpenWebNetConstant.NACK;
			}
			List<String> values = values(parser.getDimensionList());
			String dimension = parser.getDimension();
			ZonedDateTime now = now();
			if (GatewayDimension.TIME.getCode().equals(dimension) && values.size() == 4) {
				ZoneOffset zone = parseTimeZone(values.get(3));
				LocalTime time = parseTime(values, 0);
				setClock(ZonedDateTime.of(now.withZoneSameInstant(zone).toLocalDate(), time, zone));
				return OpenWebNetConstant.ACK;
			} else if (GatewayDimension.DATE.getCode().equals(dimension) && values.size() == 4) {
				LocalDate date = parseDate(values, 0);
				setClock(ZonedDateTime.of(date, now.toLocalTime(), now.getZone()));
				return OpenWebNetConstant.ACK;
			} else if (GatewayDimension.DATETIME.getCode().equals(dimension) && values.size() == 8) {
				ZoneOffset zone = parseTimeZone(values.get(3));
				setClock(ZonedDateTime.of(parseDate(values, 4), parseTime(values, 0), zone));
				return OpenWebNetConstant.ACK;
			} else if ((GatewayDimension.IP_ADDRESS.getCode().equals(dimension)
					|| GatewayDimension.NETMASK.getCode().equals(dimension)) && values.size() == 4) {
				for (String b : values) {
					checkRange(b, 0, 255);
				}
				configuration.setProperty(GatewayDimension.IP_ADDRESS.getCode().equals(dimension) ? "ip" : "netmask",
						String.join("*", values));
				return OpenWebNetConstant.ACK;
			}
			log.finest(Log.Session.SERVER, "Write not supported [" + command + "]");
			return OpenWebNetConstant.NACK;
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Write not supported [" + command + "]: " + e);
			return OpenWebNetConstant.NACK;
		}
	}

	// ------------------------------------------------------------------ Requests

	@Override
	public List<String> status(String command) {
		List<String> result = new ArrayList<>();
		try {
			CommandParser parser = CommandParser.parse(command);
			String values = null;
			if (CommandEnum.DIMENSION_REQUEST == parser.getType() && parser.getDimensionParams().isEmpty()) {
				values = values(parser.getDimension());
			}
			if (values == null) {
				log.finest(Log.Session.SERVER, "Request not supported [" + command + "]");
				result.add(OpenWebNetConstant.NACK);
			} else {
				// A real gateway has no where: *#13**<dim>*<values>##
				result.add("*#" + getWho() + "**" + parser.getDimension() + "*" + values + "##");
				result.add(OpenWebNetConstant.ACK);
			}
		} catch (ParseException | RuntimeException e) {
			log.finest(Log.Session.SERVER, "Request not supported [" + command + "]: " + e);
			result.clear();
			result.add(OpenWebNetConstant.NACK);
		}
		return result;
	}

	/**
	 * @return the values of a dimension, separated by *, or null if the dimension is not supported
	 */
	private String values(String dimension) {
		ZonedDateTime now = now();
		if (GatewayDimension.TIME.getCode().equals(dimension)) {
			return formatTime(now);
		} else if (GatewayDimension.DATE.getCode().equals(dimension)) {
			return formatDate(now);
		} else if (GatewayDimension.DATETIME.getCode().equals(dimension)) {
			return formatTime(now) + "*" + formatDate(now);
		} else if (GatewayDimension.UPTIME.getCode().equals(dimension)) {
			long s = Duration.between(startTime, Instant.now()).getSeconds();
			return (s / 86400) + "*" + (s % 86400 / 3600) + "*" + (s % 3600 / 60) + "*" + (s % 60);
		} else if (GatewayDimension.IP_ADDRESS.getCode().equals(dimension)) {
			return configuration.getProperty("ip");
		} else if (GatewayDimension.NETMASK.getCode().equals(dimension)) {
			return configuration.getProperty("netmask");
		} else if (GatewayDimension.MAC_ADDRESS.getCode().equals(dimension)) {
			return configuration.getProperty("mac");
		} else if (GatewayDimension.MODEL.getCode().equals(dimension)) {
			return configuration.getProperty("model");
		} else if (GatewayDimension.FIRMWARE_VERSION.getCode().equals(dimension)) {
			return configuration.getProperty("firmware");
		} else if (GatewayDimension.KERNEL_VERSION.getCode().equals(dimension)) {
			return configuration.getProperty("kernel");
		} else if (GatewayDimension.DISTRIBUTION_VERSION.getCode().equals(dimension)) {
			return configuration.getProperty("distribution");
		}
		return null;
	}

	// ------------------------------------------------------------------ Formats

	/** hh*mm*ss*tz */
	static String formatTime(ZonedDateTime t) {
		return String.format("%02d*%02d*%02d*%s", t.getHour(), t.getMinute(), t.getSecond(),
				formatTimeZone(t.getOffset()));
	}

	/** ww*dd*mm*yyyy, ww from 00 (Sunday) to 06 */
	static String formatDate(ZonedDateTime t) {
		return String.format("%02d*%02d*%02d*%04d", t.getDayOfWeek().getValue() % 7, t.getDayOfMonth(),
				t.getMonthValue(), t.getYear());
	}

	/** Sign (0 = +, 1 = -) then hours on 2 digits: 001 = GMT+1, 105 = GMT-5. */
	static String formatTimeZone(ZoneOffset offset) {
		int seconds = offset.getTotalSeconds();
		return (seconds < 0 ? "1" : "0") + String.format("%02d", Math.abs(seconds) / 3600);
	}

	static ZoneOffset parseTimeZone(String tz) {
		if (tz.length() != 3 || (tz.charAt(0) != '0' && tz.charAt(0) != '1')) {
			throw new IllegalArgumentException("Wrong time zone [" + tz + "]");
		}
		int hours = checkRange(tz.substring(1), 0, 14);
		return ZoneOffset.ofHours(tz.charAt(0) == '1' ? -hours : hours);
	}

	private static LocalTime parseTime(List<String> values, int pos) {
		return LocalTime.of(checkRange(values.get(pos), 0, 23), checkRange(values.get(pos + 1), 0, 59),
				checkRange(values.get(pos + 2), 0, 59));
	}

	/** ww*dd*mm*yyyy: the day of the week is checked but computed from the date. */
	private static LocalDate parseDate(List<String> values, int pos) {
		checkRange(values.get(pos), 0, 6);
		return LocalDate.of(checkRange(values.get(pos + 3), 1, 9999), checkRange(values.get(pos + 2), 1, 12),
				checkRange(values.get(pos + 1), 1, 31));
	}

	private static int checkRange(String value, int min, int max) {
		int i = Integer.parseInt(value);
		if (i < min || i > max) {
			throw new IllegalArgumentException("Value [" + value + "] not in [" + min + ", " + max + "]");
		}
		return i;
	}

	private static List<String> values(List<DimensionValue> dimensionList) {
		List<String> result = new ArrayList<>();
		for (DimensionValue dv : dimensionList) {
			result.add(dv.getValue());
		}
		return result;
	}
}
