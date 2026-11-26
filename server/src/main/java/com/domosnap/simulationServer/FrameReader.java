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
import java.io.Reader;

/**
 * Reads the OpenWebNet frames of a client: characters up to "##".
 * <p>
 * A frame longer than {@link #MAX_FRAME_LENGTH} is read up to its end and returned as {@link #TOO_LONG}, so that the
 * session can answer NACK and go on.
 */
final class FrameReader {

	/** Longest frame accepted (a real frame is much shorter). */
	static final int MAX_FRAME_LENGTH = 1024;
	/** Returned instead of a frame longer than {@link #MAX_FRAME_LENGTH}. */
	static final String TOO_LONG = "<frame too long>";

	private final Reader in;

	FrameReader(Reader in) {
		this.in = in;
	}

	/**
	 * @return the next frame (ending with "##"), {@link #TOO_LONG}, or null at the end of the stream
	 * @throws IOException on a read error, including {@link java.net.SocketTimeoutException} if the socket has a
	 *                     timeout
	 */
	String read() throws IOException {
		StringBuilder frame = new StringBuilder();
		int length = 0;
		char previous = 0;
		while (true) {
			int c = in.read();
			if (c == -1) {
				return null;
			}
			length++;
			if (length <= MAX_FRAME_LENGTH) {
				frame.append((char) c);
			}
			// "##" ends the frame, but not at its start ("*#" + "#..." can't be an end)
			if (c == '#' && previous == '#' && length > 2) {
				return length <= MAX_FRAME_LENGTH ? frame.toString() : TOO_LONG;
			}
			previous = (char) c;
		}
	}
}
