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

import java.io.IOException;
import java.io.PrintWriter;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import com.domosnap.engine.Log;
import com.domosnap.engine.Log.Session;

/**
 * A monitor session: the frames are queued and sent by a thread of the session, so that a client that doesn't read
 * (or reads slowly) never blocks the simulator. If its queue is full, the session is closed, as a real gateway closes
 * the connection of a client that doesn't follow.
 */
public class MonitorSession {

	/** Frames waiting to be sent to one monitor client; more and the client is disconnected. */
	public static final int QUEUE_SIZE = 1000;

	private final Socket client; // liaison avec client
	private final PrintWriter versClient; // envoi des réponses
	private final Log log = new Log(MonitorSession.class.getSimpleName());
	private final BlockingQueue<String> queue = new ArrayBlockingQueue<>(QUEUE_SIZE);
	private final Thread writer;
	private final AtomicBoolean stopped = new AtomicBoolean();

	public MonitorSession(Socket client, PrintWriter versClient) {
		this.client = client;
		this.versClient = versClient;
		this.writer = new Thread(this::send, "monitor-session-" + client.getPort());
		this.writer.setDaemon(true);
	}

	/**
	 * Start sending the frames, after a first frame (the ACK of the authentication).
	 */
	public void start(String firstFrame) {
		try {
			write(firstFrame);
			writer.start();
		} catch (IOException e) {
			log.severe(Session.SERVER, "Error with IO : " + e.getMessage());
			stop();
		}
	}

	private void write(String msg) throws IOException {
		versClient.print(msg);
		if (versClient.checkError()) { // flushes
			log.severe(Session.SERVER, "ERROR WHEN MONITOR SERVER WRITE: " + msg);
			throw new IOException("write error");
		} else {
			log.fine(Session.SERVER, "Send to MONITOR client: " + msg);
		}
	}

	private void send() {
		try {
			while (!stopped.get()) {
				write(queue.take());
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException e) {
			log.severe(Session.SERVER, "Error with IO : " + e.getMessage());
			stop();
		}
	}

	/**
	 * Queue a frame for the client. Never blocks.
	 */
	public void monitor(String command) {
		if (stopped.get()) {
			return;
		}
		if (!queue.offer(command)) {
			log.severe(Session.SERVER, "Monitor client too slow: " + QUEUE_SIZE + " frames waiting. End of the session.");
			stop();
		}
	}

	public boolean isStopped() {
		return stopped.get();
	}

	public void stop() {
		if (!stopped.compareAndSet(false, true)) {
			return;
		}
		try {
			log.fine(Session.SERVER, "End Monitor Session.");
			client.close();
		} catch (IOException e) {
			log.severe(Session.SERVER, "Error when closing connection : "
					+ e.getMessage());
		} finally {
			writer.interrupt();
			ControllerStateManagement.unRegisterMonitorSession(this);
		}
	}
}
