package com.domosnap.simulationServer.controllermodules;

import java.util.List;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway Interfaces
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
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Addressing of the point to point devices (lights, shutters): where table of WHO 1 and WHO 2.
 * <ul>
 * <li>general: {@code 0};</li>
 * <li>area: {@code 1} to {@code 9}, {@code 00}, {@code 100} (area 10);</li>
 * <li>group: {@code #<G>};</li>
 * <li>point: {@code <A><PL>} (2 digits), or {@code <AA><PL>} (4 digits) for the areas 00 and 10 and the points 10
 * to 15;</li>
 * <li>local bus ({@code ...#4#<interface>}): not supported.</li>
 * </ul>
 */
public final class Where {

	/**
	 * Order of the points: by number, then 2 digits before 4 digits ("15" before "0015", which are 2 points).
	 */
	public static final Comparator<String> ORDER = Comparator.<String>comparingInt(Integer::parseInt)
			.thenComparingInt(String::length);

	private Where() {
	}

	/** @return true for a point to point where, false for the general, an area or a group */
	public static boolean isPoint(String where) {
		return where != null && where.matches("\\d{2}|\\d{4}") && !"00".equals(where);
	}

	/** @return true if the where can be the key of a point in a configuration */
	public static boolean isPointKey(String key) {
		return isPoint(key);
	}

	/** @return the area of a point: "00", "1" to "9", "10" */
	public static String areaOfPoint(String point) {
		if (point.length() == 2) {
			return point.substring(0, 1);
		}
		String a = point.substring(0, 2);
		return "00".equals(a) || "10".equals(a) ? a : String.valueOf(Integer.parseInt(a));
	}

	/**
	 * @param points  the points by where
	 * @param groups  the wheres of the points of each group, by group number
	 * @param areaOf  the area of a point (see {@link #areaOfPoint(String)})
	 * @return the points of a where, possibly none (area or group without point), or null for a where not
	 *         supported or a point that doesn't exist
	 */
	public static <T> List<T> resolve(String where, Map<String, T> points, Map<String, List<String>> groups,
			Function<T, String> areaOf) {
		if (where == null || where.contains("#4#")) {
			return null; // local bus: not supported
		}
		if ("0".equals(where)) {
			return new ArrayList<>(points.values());
		}
		if (where.startsWith("#")) {
			List<T> result = new ArrayList<>();
			for (String w : groups.getOrDefault(where.substring(1), List.of())) {
				T p = points.get(w);
				if (p != null) {
					result.add(p);
				}
			}
			return result;
		}
		if (where.contains("#")) {
			return null;
		}
		String area = where.matches("[1-9]") || "00".equals(where) ? where : "100".equals(where) ? "10" : null;
		if (area != null) {
			return filter(points.values(), p -> area.equals(areaOf.apply(p)));
		}
		T p = points.get(where);
		return p == null ? null : List.of(p);
	}

	private static <T> List<T> filter(Collection<T> all, java.util.function.Predicate<T> keep) {
		List<T> result = new ArrayList<>();
		for (T t : all) {
			if (keep.test(t)) {
				result.add(t);
			}
		}
		return result;
	}

	/** Prefix of a group in a configuration: {@code group.<G>=<where>,<where>...}. */
	public static final String GROUP_PREFIX = "group.";

	/**
	 * @return the groups of a configuration: the wheres of the points by group number
	 */
	public static Map<String, List<String>> groups(Map<String, String> configuration) {
		Map<String, List<String>> groups = new java.util.HashMap<>();
		for (Map.Entry<String, String> e : configuration.entrySet()) {
			String key = e.getKey().trim();
			if (key.startsWith(GROUP_PREFIX)) {
				groups.put(key.substring(GROUP_PREFIX.length()), parseGroup(e.getValue()));
			}
		}
		return groups;
	}

	/** Parse "w1,w2,w3" (the value of a group in a configuration). */
	public static List<String> parseGroup(String value) {
		List<String> members = new ArrayList<>();
		for (String w : value.split(",")) {
			if (!w.isBlank()) {
				members.add(w.trim());
			}
		}
		return members;
	}
}
