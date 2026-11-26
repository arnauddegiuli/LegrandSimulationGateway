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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.domosnap.engine.Log;
import com.domosnap.engine.Log.Session;
import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;

public class Server {

	private final static Log log = new Log(Server.class.getSimpleName());
	public static final int DEFAULT_PORT = 1234;

	private final int port;
	private final Integer password = 12345;
	private static final int nonce = 603356072;
	private final int poolSize = 50;

	private final ServerSocket serverSocket;
	private final ExecutorService pool;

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
				// Read from client
				depuisClient = new BufferedReader(new InputStreamReader(
						socket.getInputStream()));
				// Write to client
				versClient = new PrintWriter(new OutputStreamWriter(
						socket.getOutputStream()), true);
				// Welcome ack
				write(Session.SERVER, OpenWebNetConstant.ACK, versClient);
				String sessionType = read(socket, depuisClient);
				if (OpenWebNetConstant.MONITOR_SESSION.equalsIgnoreCase(sessionType)) {
					if (password != null) {
						write(Session.MONITOR, "*#" + nonce + "##", versClient);
						String result = read(socket, depuisClient);
						if (!"*#25280520##".equals(result)) {
							log.fine(Session.SERVER, "Password error...");
							write(Session.MONITOR, OpenWebNetConstant.NACK, versClient);
							return;
						}
					}
					
					log.fine(Session.SERVER, "Start Monitor Session...");
					// Register before the ACK: the client can send a command as soon as it gets it
					ControllerStateManagement.registerMonitorSession(
							new MonitorSession(socket, versClient)
					);
					write(Session.MONITOR, OpenWebNetConstant.ACK, versClient);

				} else if (OpenWebNetConstant.COMMAND_SESSION
						.equalsIgnoreCase(sessionType)) {
					if (password != null) {
						write(Session.COMMAND, "*#" + nonce + "##", versClient);
						String result = read(socket, depuisClient);
						if (!"*#25280520##".equals(result)) {
							log.fine(Session.SERVER, "Password error...");
							write(Session.COMMAND, OpenWebNetConstant.NACK, versClient);
							return;
						}
					}
					log.fine(Session.SERVER, "Start Command Session...");
					write(Session.COMMAND, OpenWebNetConstant.ACK, versClient);
					new CommandSession(socket, depuisClient,
							versClient).run();

				} else {
					write(Session.SERVER, OpenWebNetConstant.NACK, versClient);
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

    	private String read(Socket client, BufferedReader depuisClient) {
    		int indice = 0;
    		boolean exit = false;
    		char respond[] = new char[1024];
    		char c = ' ';
    		int ci = 0;
    		String responseString = null;

    		try {
    			do {
    				if (client != null && !client.isInputShutdown()) {
    					ci = depuisClient.read();
    					if (ci == -1) {
    						// End of stream: the client closed the connection during the handshake
    						break;
    					} else {
    						c = (char) ci;
    						if (c == '#' && indice > 1
    								&& '#' == respond[indice - 1]) {
    							respond[indice] = c;
    							exit = true;
    							break;
    						} else {
    							respond[indice] = c;
    							indice = indice + 1;
    						}
    					}
    				}
    			} while (true);
    		} catch (IOException e) {
				log.finest(Session.SERVER, "Socket not available");
    		}

    		if (exit) {
    			responseString = new String(respond, 0, indice + 1);
    		}

    		log.fine(Session.SERVER, "FROM SERVER CLIENT: " + responseString);

    		return responseString;
    	}

    }
}
