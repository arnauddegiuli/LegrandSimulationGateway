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
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.domosnap.engine.Log;
import com.domosnap.engine.Log.Session;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;

public class Server {

	private final static Log log = new Log(Server.class.getSimpleName());
	public static final int DEFAULT_PORT = 1234;
	/**
	 * System property: time (ms) a client has to open its session (session type and password). Default 30 s.
	 */
	public static final String HANDSHAKE_TIMEOUT_PROPERTY = "simulator.handshakeTimeoutMs";
	/**
	 * System property: a command session without any frame during this time (ms) is closed, as a real gateway does.
	 * Default 0: never closed.
	 */
	public static final String COMMAND_SESSION_TIMEOUT_PROPERTY = "simulator.commandSessionTimeoutMs";
	private static final int DEFAULT_HANDSHAKE_TIMEOUT_MS = 30000;

	private final int port;
	private final Integer password = 12345;
	private static final int nonce = 603356072;
	private final int poolSize = 50;

	private final ServerSocket serverSocket;
	private final ExecutorService pool;
	private final int handshakeTimeout;
	private final int commandSessionTimeout;

	public Server() throws IOException {
		this(DEFAULT_PORT);
	}

	/**
	 * @param port the port to listen on, 0 for a free port (see {@link #getPort()})
	 */
	public Server(int port) throws IOException {
		log.debugLevel = true;
		log.errorLevel = true;
		log.infolevel = true;
		log.finestLevel = true;
		serverSocket = new ServerSocket(port);
		this.port = serverSocket.getLocalPort();
		pool = Executors.newFixedThreadPool(poolSize);
		handshakeTimeout = Integer.getInteger(HANDSHAKE_TIMEOUT_PROPERTY, DEFAULT_HANDSHAKE_TIMEOUT_MS);
		commandSessionTimeout = Integer.getInteger(COMMAND_SESSION_TIMEOUT_PROPERTY, 0);
	}

	public int getPort() {
		return port;
	}

	public void stop() {
		try {
			serverSocket.close();
		} catch (IOException e) {
			log.severe(Session.SERVER, "Error when closing the server socket: " + e.getMessage());
		}
		pool.shutdownNow();
	}

	public void start() {
		try {
			log.finest(Log.Session.SERVER, "Waiting connection for Monitor/Command on port [" + port + "]...");
			for (;;) {
				pool.execute(new Handler(serverSocket.accept()));
			}
		} catch (IOException e) {
			if (serverSocket.isClosed()) {
				log.finest(Log.Session.SERVER, "Server stopped.");
				return;
			}
			log.finest(Log.Session.SERVER, "Error during Socket creation : "
					+ e.getMessage());
			System.exit(1);
			pool.shutdown();
		}
	}

	public static void main(String args[]) {

		try {
			int port;
			try {
				port = Integer.parseInt(args[0]);
			} catch (Exception e) {
				port = DEFAULT_PORT; // valeur par défaut
			}
			Server s = new Server(port);

			s.start();
		} catch (IOException e) {
			log.finest(Session.SERVER, "Error during Server creation : "
					+ e.getMessage());
			System.exit(1);
		}

	}

	class Handler implements Runnable {
    	private final Socket socket;
    	
    	public Handler(Socket socket) {
			this.socket = socket;
		}

        public void run() {
    		// installation
				
			BufferedReader depuisClient; // réception de requête
			PrintWriter versClient; 	 // envoi des réponses

			try {
				socket.setSoTimeout(handshakeTimeout);
				// Read from client
				depuisClient = new BufferedReader(new InputStreamReader(
						socket.getInputStream()));
				FrameReader frames = new FrameReader(depuisClient);
				// Write to client
				versClient = new PrintWriter(new OutputStreamWriter(
						socket.getOutputStream()), true);
				// Welcome ack
				write(Session.SERVER, OpenWebNetConstant.ACK, versClient);
				String sessionType = read(frames);
				if (OpenWebNetConstant.MONITOR_SESSION.equalsIgnoreCase(sessionType)) {
					if (password != null) {
						write(Session.MONITOR, "*#" + nonce + "##", versClient);
						String result = read(frames);
						if (!"*#25280520##".equals(result)) {
							log.fine(Session.SERVER, "Password error...");
							write(Session.MONITOR, OpenWebNetConstant.NACK, versClient);
							socket.close();
							return;
						}
					}
					
					log.fine(Session.SERVER, "Start Monitor Session...");
					// The client never sends anything on a monitor session
					socket.setSoTimeout(0);
					// Register before the ACK: the client can send a command as soon as it gets it.
					// The ACK is the first frame sent by the session, before the queued ones.
					MonitorSession monitor = new MonitorSession(socket, versClient);
					ControllerStateManagement.registerMonitorSession(monitor);
					monitor.start(OpenWebNetConstant.ACK);
					log.fine(Session.SERVER, "Send to MONITOR client: " + OpenWebNetConstant.ACK);

				} else if (OpenWebNetConstant.COMMAND_SESSION
						.equalsIgnoreCase(sessionType)) {
					if (password != null) {
						write(Session.COMMAND, "*#" + nonce + "##", versClient);
						String result = read(frames);
						if (!"*#25280520##".equals(result)) {
							log.fine(Session.SERVER, "Password error...");
							write(Session.COMMAND, OpenWebNetConstant.NACK, versClient);
							socket.close();
							return;
						}
					}
					log.fine(Session.SERVER, "Start Command Session...");
					socket.setSoTimeout(commandSessionTimeout);
					write(Session.COMMAND, OpenWebNetConstant.ACK, versClient);
					new CommandSession(socket, depuisClient,
							versClient).run();

				} else {
					// Unknown session type, client gone or no answer in time
					write(Session.SERVER, OpenWebNetConstant.NACK, versClient);
					socket.close();
				}
			} catch (IOException e) {
				try {
					socket.close();
				} catch (IOException ee) {
				}
			}
    	}
    	
    	private void write(Session session, String msg, PrintWriter versClient) {
    		versClient.print(msg);
    		versClient.flush();
    		log.fine(Session.SERVER, "Send to " + session.name().toUpperCase() + " client: " + msg);
    	}

    	/**
    	 * @return the next frame of the handshake, or null (client gone, timeout, frame too long)
    	 */
    	private String read(FrameReader frames) {
    		String responseString = null;
    		try {
    			responseString = frames.read();
    			if (FrameReader.TOO_LONG.equals(responseString)) {
    				responseString = null;
    			}
    		} catch (SocketTimeoutException e) {
				log.fine(Session.SERVER, "No frame from the client during the opening of the session: closed.");
    		} catch (IOException e) {
				log.finest(Session.SERVER, "Socket not available");
    		}

    		log.fine(Session.SERVER, "FROM SERVER CLIENT: " + responseString);

    		return responseString;
    	}

    }
}
