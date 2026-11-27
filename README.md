LegrandSimulationGateway
========================

Simulate a Legrand OpenWebNet gateway


Build
=====
Java 17 or later, Maven 3.9.

    mvn clean package

The build runs the tests of the integration-tests module (frames on a real socket, without OSGi).

In distribution module, find packaged simulator.


Run 
===
In the distribution directory (distribution/target/distribution-<version>-distrib):

    java -jar bin/felix.jar

The simulator listens on port 1234 (password 12345). Stop it with the shell command `stop 0`.

Without a terminal (background, CI), redirect the input, otherwise the shell can suspend the process:

    java -jar bin/felix.jar < /dev/null &

The framework keeps running when the shell ends (`gosh.args=--noshutdown` in conf/config.properties).


Shell commands
==============
`help` lists the commands; `help <command>` describes one. The actions send an OpenWebNet frame, as a client does;
`list` and `status` show the states of the simulator.

| Scope        | Commands                                                                                 |
|--------------|------------------------------------------------------------------------------------------|
| `light`      | `on`, `off`, `level <where> <2-10>`, `list`, `status <where>`, `loadConfiguration <file>` |
| `automation` | `up`, `down`, `stop`, `level <where> <0-100>`, `list`, `status <where>`, `loadConfiguration <file>` |
| `heating`    | `desiredTemperature <T> <zone> [mode]`, `currentTemperature <T> <zone>`, `mode <zone> <what>`, `central [<what>]`, `offset <zone> <knob>`, `list`, `status <where>` |
| `energy`     | `list`, `status <counter>`, `subscribe <counter> <minutes>`                               |
| `gateway`    | `date <d> <m> <y>`, `time <where> <s> <m> <h>`, `datetime <s> <m> <h> <d> <m> <y>`, `status` |
| `simulator`  | `send <frame>`: any OpenWebNet frame, the answer is the one a client gets                 |

Quote what starts with `#` (a comment in the shell) and the frames (`*` is a wildcard):

    light:off "#9"
    heating:status "#0"
    simulator:send '*#1*12##'


Configuration and logs
======================
The devices are in the .properties files of each module (light.properties, automation.properties, heating.properties,
energy.properties, gateway.properties). conf/system.properties sets the logs and the timeouts of the sessions.
