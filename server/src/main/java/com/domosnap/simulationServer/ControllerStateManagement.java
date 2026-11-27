package com.domosnap.simulationServer;

/*
 * #%L
 * DomoSnap Legrand Simulation Gateway Server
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
import java.util.Hashtable;
import java.util.List;

import com.domosnap.engine.Log;
import com.domosnap.engine.Log.Session;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.CommandParser;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.TokenMgrError;
import com.domosnap.simulationServer.controllermodules.ControllerSimulator;

public class ControllerStateManagement {
	
	private final static Hashtable<String, ControllerSimulator> controllerCommandList = new Hashtable<>();
	private final static Log log = new Log(ControllerStateManagement.class.getSimpleName());
	
	private final static List<MonitorSession> monitorList = new ArrayList<>();
	
	/**
	 * Register a new ControllerCommand. Call by a module (for example light module) to register it to the server.
	 * @param controllerCommand controller to register
	 */
	public synchronized static void registerControllerCommand(ControllerSimulator controllerCommand) {
		synchronized (controllerCommandList) {
			controllerCommandList.put(controllerCommand.getWho(), controllerCommand);	
		}
		
	}
	
	/**
	 * Unregister a controller. Call by a module (for example light module) when user stop the module.
	 * @param controllerCommand controller to unregister
	 */
	public synchronized static void unRegisterControllerCommand(ControllerSimulator controllerCommand) {
		synchronized (controllerCommandList) {
			controllerCommandList.remove(controllerCommand.getWho());
		}
	}

	public synchronized static void registerMonitorSession(MonitorSession monitor) {
		synchronized (monitorList) {
			monitorList.add(monitor);
		}
		
	}
	
	public synchronized static void unRegisterMonitorSession(MonitorSession monitor) {
		synchronized (monitorList) {
			monitorList.remove(monitor);
		}
	}	
	
	/**
	 * Send a frame to all the monitor sessions. Called by the server, and by a module that sends values without any
	 * request (for example the active power during a subscription).
	 * ACK and NACK are never sent on a monitor: a real gateway sends them only on the session that sent the frame.
	 * @param frame the frame to send
	 */
	public synchronized static void monitor(String frame) {
		if (frame == null || OpenWebNetConstant.ACK.equals(frame) || OpenWebNetConstant.NACK.equals(frame)) {
			return;
		}
		synchronized (monitorList) {
			// Monitor session closed is only detected when we try to lunch a command on it
			// So, here we clone the monitor list since in monitor(command) method, if monitor session has been closed,
			// it is removed from the monitorList => cause a concurrent modification not prevented by the lock because we
			// are in the same thread...
			List<MonitorSession> monitorList2 = new ArrayList<>(monitorList);
			for (MonitorSession monitor : monitorList2) {
				monitor.monitor(frame);
			}
		}
	}

	/**
	 * Simulate the execution of the command.
	 * @param command command to execute
	 * @return the result of the command: ACK or NACK, never null
	 */
	public synchronized static String executeCommand(String command) {
		try {
			CommandParser parser = CommandParser.parse(command);
			String who = parser.getWho();
			String result;
			ControllerSimulator cc;
			synchronized (controllerCommandList) {
				cc = controllerCommandList.get(who);
			}
			if (cc != null) {
				result = cc.execute(command);
			} else {
				log.finest(Session.SERVER, "Command not supported [" + command + "]");
				result = OpenWebNetConstant.NACK;
			}

			if (result == null) {
				result = OpenWebNetConstant.NACK;
			}
			if (!OpenWebNetConstant.NACK.equalsIgnoreCase(result) && cc != null && cc.isSentOnMonitor(command)) {
				monitor(command);
			}
			return result;
		} catch (ParseException | RuntimeException | TokenMgrError e) {
			log.finest(Session.SERVER, "Error during the execution of the command [" + command + "]: " + e);
			return OpenWebNetConstant.NACK;
		}
	}
	
	/**
	 * Simulate the execution of the command (status request)
	 * @param command the status request to execute
	 * @return the status frames followed by ACK, or NACK. Never empty.
	 */
	public synchronized static List<String> executeStatus(String command) {
		List<String> result = new ArrayList<>();
		try {
			CommandParser parser = CommandParser.parse(command);
			String who = parser.getWho();
			ControllerSimulator cc;
			synchronized (controllerCommandList) {
				cc = controllerCommandList.get(who);
			}
			if (cc != null) {
				List<String> status = cc.status(command);
				if (status != null) {
					result.addAll(status);
				}
			} else {
				log.info(Session.SERVER, "Status request not supported [" + command + "]");
			}
		} catch (ParseException | RuntimeException | TokenMgrError e) {
			log.finest(Session.SERVER, "Error during the execution of the status request [" + command + "]: " + e);
			result.clear();
		}

		if (result.isEmpty()) {
			result.add(OpenWebNetConstant.NACK);
		} else if (!result.contains(OpenWebNetConstant.NACK)) {
			for (String frame : result) {
				monitor(frame);
			}
			// The client waits for the end of the answer: always finish with an ACK
			if (!OpenWebNetConstant.ACK.equals(result.get(result.size() - 1))) {
				result.add(OpenWebNetConstant.ACK);
			}
		}
		return result;
	}
}
