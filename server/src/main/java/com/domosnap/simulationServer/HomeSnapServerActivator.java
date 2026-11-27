package com.domosnap.simulationServer;

import java.io.IOException;
import java.util.Dictionary;
import java.util.Hashtable;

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

import com.domosnap.engine.Log;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;

public class HomeSnapServerActivator implements BundleActivator {

	private Server server;
	private final Log log = new Log(HomeSnapServerActivator.class.getSimpleName());

	@Override
	public void start(BundleContext context) throws Exception {
		new Thread(new Handler()).start();

		Dictionary<String, Object> dict = new Hashtable<>();
		dict.put("osgi.command.scope", "simulator");
		dict.put("osgi.command.function", SimulatorCommand.functions);
		context.registerService(SimulatorCommand.class.getName(), new SimulatorCommand(), dict);
	}

	@Override
	public void stop(BundleContext arg0) throws Exception {
		server.stop();
	}
	
	class Handler implements Runnable {

		@Override
		public void run() {
			try {
				server = new Server();
				server.start();
			} catch (IOException e) {
				log.finest(Log.Session.SERVER, "Error during Server creation : "
						+ e.getMessage());
			}
		}
		
	}
	

}
