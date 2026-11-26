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
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Random;

/**
 * Simulated consumption of the energy counters, in Wh.
 * <p>
 * The consumption of an hour is computed from a daily profile (night, morning, evening), a factor per counter, a
 * factor per day and a noise per hour. Everything is derived from the counter and the date, so the same question
 * always gets the same answer, and all the values are consistent: the 24 hours of a day give the day, the days give
 * the month, and the totalizers (51, 53, 54) are sums of the same hours.
 * <p>
 * The current hour is counted in proportion to the time elapsed, the hours in the future are 0.
 */
final class EnergyHistory {

	/** Average power (W) of each hour of the day: tag 1 = 0h-1h ... tag 24 = 23h-24h. */
	private static final int[] PROFILE = {
			180, 150, 140, 140, 150, 220, 650, 900, 600, 350, 300, 400,
			500, 350, 300, 300, 400, 800, 1200, 1300, 1100, 800, 450, 250 };

	private final Clock clock;

	EnergyHistory(Clock clock) {
		this.clock = clock;
	}

	LocalDateTime now() {
		return LocalDateTime.now(clock);
	}

	LocalDate today() {
		return now().toLocalDate();
	}

	/**
	 * @param tag 1 to 24: tag 1 = from 0h to 1h
	 * @return the energy (Wh) of an hour: 0 in the future, in proportion to the time elapsed for the current hour
	 */
	int hour(String where, LocalDate date, int tag) {
		LocalDateTime start = date.atTime(tag - 1, 0);
		LocalDateTime now = now();
		if (!now.isAfter(start)) {
			return 0;
		}
		int full = fullHour(where, date, tag);
		LocalDateTime end = start.plusHours(1);
		if (!now.isBefore(end)) {
			return full;
		}
		return (int) (full * Duration.between(start, now).getSeconds() / 3600);
	}

	/**
	 * @return the energy (Wh) of a day: sum of its 24 hours
	 */
	int day(String where, LocalDate date) {
		int total = 0;
		for (int tag = 1; tag <= 24; tag++) {
			total += hour(where, date, tag);
		}
		return total;
	}

	/**
	 * @return the energy (Wh) of a month: sum of its days
	 */
	long month(String where, YearMonth month) {
		long total = 0;
		for (int day = 1; day <= month.lengthOfMonth(); day++) {
			total += day(where, month.atDay(day));
		}
		return total;
	}

	/**
	 * @return the energy (Wh) from the 1st January of the current year up to now
	 */
	long currentYear(String where) {
		LocalDate today = today();
		long total = 0;
		for (int m = 1; m <= today.getMonthValue(); m++) {
			total += month(where, YearMonth.of(today.getYear(), m));
		}
		return total;
	}

	/**
	 * @return the average power (W) of the current hour, with a noise: the active power
	 */
	int activePower(String where, Random random) {
		LocalDateTime now = now();
		int full = fullHour(where, now.toLocalDate(), now.getHour() + 1);
		return (int) (full * (0.85 + 0.3 * random.nextDouble()));
	}

	private static int fullHour(String where, LocalDate date, int tag) {
		long daySeed = 31L * where.hashCode() + date.toEpochDay();
		double counterFactor = 0.7 + Math.floorMod(where.hashCode(), 61) / 100.0; // 0.7 to 1.3
		double dayFactor = 0.8 + 0.4 * new Random(daySeed).nextDouble();      // 0.8 to 1.2
		double noise = 0.8 + 0.4 * new Random(daySeed * 31 + tag).nextDouble(); // 0.8 to 1.2
		return (int) Math.round(PROFILE[tag - 1] * counterFactor * dayFactor * noise);
	}
}
