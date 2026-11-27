package com.domosnap.simulationServer.controllermodules;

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

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;

import com.domosnap.engine.Log;

/**
 * State of the devices of a module, by address: the single source of truth of the simulator. The simulator reads and
 * changes the states here, and the Felix shell commands can read them.
 * <p>
 * It is created from a configuration (a .properties file, see {@link #getConfiguration()}) and a factory that knows
 * the devices of the module: the factory builds the state of each line of the configuration, or returns null for a
 * line that is not a device (for example a group). The StatusManager stays neutral: it knows neither the devices nor
 * their format.
 *
 * @param <S> the state of a device (for example a LightPoint), or String for a module that keeps one value per device
 */
public class StatusManager<S> implements Map<String, S> {

	private final Log log = new Log(StatusManager.class.getSimpleName());
	private final Map<String, String> configuration = new LinkedHashMap<>();
	private TreeMap<String, S> states = new TreeMap<>();

	public StatusManager() {
	}

	/**
	 * @param is the configuration (.properties)
	 */
	public StatusManager(InputStream is) {
		read(is);
	}

	/**
	 * @param is      the configuration (.properties)
	 * @param factory builds the initial state of a device from a line {@code where=value} of the configuration, or
	 *                returns null if the line is not a device; a line it rejects (exception) is logged and skipped
	 * @param order   the order of the addresses (for example the order of the light points)
	 */
	public StatusManager(InputStream is, BiFunction<String, String, S> factory, Comparator<String> order) {
		read(is);
		states = new TreeMap<>(order);
		for (Map.Entry<String, String> e : configuration.entrySet()) {
			String where = e.getKey().trim();
			String value = e.getValue().trim();
			try {
				S state = factory.apply(where, value);
				if (state != null) {
					states.put(where, state);
				}
			} catch (RuntimeException ex) {
				log.severe(Log.Session.SERVER, "Wrong configuration [" + where + "=" + value + "]: " + ex.getMessage());
			}
		}
	}

	/**
	 * @param factory see {@link #StatusManager(InputStream, BiFunction, Comparator)}; addresses in natural order
	 */
	public StatusManager(InputStream is, BiFunction<String, String, S> factory) {
		this(is, factory, Comparator.naturalOrder());
	}

	/**
	 * Read a configuration (.properties). The states don't change: the simulator builds them from the configuration.
	 */
	public synchronized void read(InputStream f) {
		Properties p = new Properties();
		try (InputStream is = f) {
			p.load(is);
			for (String key : p.stringPropertyNames()) {
				configuration.put(key, p.getProperty(key));
			}
		} catch (IOException e) {
			throw new IllegalArgumentException("Impossible to read the configuration: " + e.getMessage(), e);
		}
	}

	/**
	 * @return the configuration read at the creation: key = value of the .properties file
	 */
	public synchronized Map<String, String> getConfiguration() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(configuration));
	}

	/**
	 * Set the order of the addresses (for example the order of the light points).
	 */
	public synchronized void setOrder(Comparator<String> order) {
		TreeMap<String, S> sorted = new TreeMap<>(order);
		sorted.putAll(states);
		states = sorted;
	}

	@Override
	public synchronized int size() {
		return states.size();
	}

	@Override
	public synchronized boolean isEmpty() {
		return states.isEmpty();
	}

	@Override
	public synchronized boolean containsKey(Object key) {
		try {
			return states.containsKey(key);
		} catch (ClassCastException | NumberFormatException e) {
			return false; // a key that the order doesn't know (for example "11#2" for numbers): not a device
		}
	}

	@Override
	public synchronized boolean containsValue(Object value) {
		return states.containsValue(value);
	}

	@Override
	public synchronized S get(Object key) {
		try {
			return states.get(key);
		} catch (ClassCastException | NumberFormatException e) {
			return null;
		}
	}

	@Override
	public synchronized S put(String key, S value) {
		return states.put(key, value);
	}

	@Override
	public synchronized S remove(Object key) {
		try {
			return states.remove(key);
		} catch (ClassCastException | NumberFormatException e) {
			return null;
		}
	}

	@Override
	public synchronized void putAll(Map<? extends String, ? extends S> m) {
		states.putAll(m);
	}

	@Override
	public synchronized void clear() {
		states.clear();
	}

	/** @return a copy of the addresses, in order */
	@Override
	public synchronized Set<String> keySet() {
		return new LinkedHashSet<>(states.keySet());
	}

	/** @return a copy of the states, in the order of the addresses */
	@Override
	public synchronized Collection<S> values() {
		return new ArrayList<>(states.values());
	}

	/** @return a copy of the entries, in the order of the addresses */
	@Override
	public synchronized Set<Map.Entry<String, S>> entrySet() {
		return new LinkedHashSet<>(new LinkedHashMap<>(states).entrySet());
	}

	@Override
	public synchronized String toString() {
		return states.toString();
	}
}
