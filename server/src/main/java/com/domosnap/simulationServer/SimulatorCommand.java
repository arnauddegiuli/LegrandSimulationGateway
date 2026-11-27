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

import java.util.List;

import com.domosnap.engine.adapter.openwebnet.connector.OpenWebNetConstant;
import com.domosnap.engine.adapter.openwebnet.conversion.core.OpenWebNetCommand;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.ParseException;
import com.domosnap.engine.adapter.openwebnet.conversion.core.parser.TokenMgrError;

/**
 * Felix shell commands of the simulator (scope "simulator"): send any OpenWebNet frame, as a client of a command
 * session does. The answer is the one the client would get; the monitor sessions get the events.
 * <p>
 * In the gogo shell, quote the frame ({@code *} is a wildcard and {@code #} a comment otherwise):
 * {@code simulator:send '*#1*12##'}.
 */
public class SimulatorCommand {

	// OSGi Shell Function
	static final String[] functions = { "send" };

	/**
	 * Send a frame: a command ({@code *1*1*12##}, {@code *#4*1*#14*0215*1##}...) or a request ({@code *#1*12##},
	 * {@code *#13**15##}...).
	 * @return the answer: the frames then ACK, or NACK
	 */
	public String send(String frame) {
		try {
			OpenWebNetCommand command = new OpenWebNetCommand(frame);
			if (command.isStandardCommand() || command.isDimensionWrite()) {
				return ControllerStateManagement.executeCommand(frame);
			}
			List<String> answer = ControllerStateManagement.executeStatus(frame);
			return String.join("", answer);
		} catch (ParseException | RuntimeException | TokenMgrError e) {
			return OpenWebNetConstant.NACK;
		}
	}
}
