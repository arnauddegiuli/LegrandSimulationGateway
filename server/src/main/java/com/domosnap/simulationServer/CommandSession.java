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


import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.List;

import com.domosnap.engine.Log;
import com.domosnap.engine.Log.Session;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.OpenWebNetCommand;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.TokenMgrError;

public class CommandSession {
	private final Socket client; // liaison avec client
	private final FrameReader depuisClient; // réception de requête
	private final PrintWriter versClient; // envoi des réponses
	private final Log log = new Log(CommandSession.class.getSimpleName());

	public CommandSession(Socket client, BufferedReader depuisClient, PrintWriter versClient) {
		this.client = client;
		this.depuisClient = new FrameReader(depuisClient);
		this.versClient = versClient;
	}

	private void write(String msg) {
		versClient.print(msg);
		versClient.flush();
		log.fine(Session.SERVER, "Send to COMMAND client: " + msg);
	}

	/**
	 * @return the next frame, {@link FrameReader#TOO_LONG}, or null when the session ends (client gone, inactivity
	 *         timeout, read error)
	 */
	private String read() {
		String frame;
		try {
			frame = depuisClient.read();
			if (frame == null) {
				log.finest(Session.SERVER, "End of read from command client socket.");
			}
		} catch (SocketTimeoutException e) {
			log.fine(Session.SERVER, "No frame from the command client during " + timeout() + " ms: end of the session.");
			frame = null;
		} catch (IOException e) {
			log.severe(Session.SERVER, "Socket not available");
			frame = null;
		}
		log.fine(Session.SERVER, "Read from COMMAND client: " + frame);
		return frame;
	}

	private int timeout() {
		try {
			return client.getSoTimeout();
		} catch (IOException e) {
			return 0;
		}
	}

	public void run() {
		boolean continu = true;
		String lue; // la requête
		while (continu) {
			lue = read();
			if (lue == null) {
				continu = false;
			} else if (FrameReader.TOO_LONG.equals(lue)) {
				log.finest(Session.SERVER, "Frame longer than " + FrameReader.MAX_FRAME_LENGTH + " characters: NACK");
				write(OpenWebNetConstant.NACK);
			} else {
				try {
					OpenWebNetCommand parser = new OpenWebNetCommand(lue);
					if (parser.isStandardCommand() || parser.isDimensionWrite()) {
						write(ControllerStateManagement.executeCommand(lue));
					} else {
						List<String> result = ControllerStateManagement.executeStatus(lue);
						for (String string : result) {
							write(string);
						}
					}	
				} catch (ParseException | RuntimeException | TokenMgrError e) {
					// Never stay silent: the client would wait for its timeout and close the session
					log.finest(Session.SERVER, "Error during parsing command [" + lue + "]: command is not supported or wrong... " + e);
					write(OpenWebNetConstant.NACK);
				}
				
			}
		}
		stop();
	}

	public void stop() {
		try {
			log.fine(Session.SERVER, "End Command Session.");
			if (client != null) {
				client.close();
			}
		} catch (IOException e) {
			log.severe(Session.SERVER, "Exception à la fermeture d'une connexion : "
					+ e.getMessage());
		}
	}
}
