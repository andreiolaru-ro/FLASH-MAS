<!--- ---------------------------------------------
Copyright (C) 2021 Andrei Olaru.

This file is part of Flash-MAS. The CONTRIBUTORS.md file lists people who have been previously involved with this project.

Flash-MAS is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or any later version.

Flash-MAS is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more details.

You should have received a copy of the GNU General Public License along with Flash-MAS.  If not, see <http://www.gnu.org/licenses/>.
--------------------------------------------- -->

This page describes how to import FLASH-MAS in an IDE, how to build it with Maven, and how to run it.

## Importing in an IDE

### Eclipse

Importing the project in Eclipse is trivial because the root directory contains a `.project` and a `.classpath` file.

Just use Import project, Java project, and give the root directory of the project.

### IntelliJ IDEA

#### Importing the project as an Eclipse Project

* Create the project with **New Project**, using `FLASH-MAS` as project name and using the existing location of the `FLASH-MAS` directory as Location.
* A warning is expected, that the directory is not empty.
* Go to Project Structure (click on the wheel in the title bar, select project Structure)
  * select the SDK (whatever you have installed)
  * select language level 8
  * go to Modules in the structure to the left of the window
  * click on `+`, selet Import Module, be sure `FLASH-MAS` (the project root directory) is selected, click Ok
    * select Import module from external model, select Eclipse, Next
    * Next (for Eclipse projects directory)
    * Select all, Next
    * Create
* Done

#### Setting up the project manually

In order to import the project, extract the `.idea` directory in the `intellijsetup.idea.zip` archive to the root directory, such that there exist the file `<project root>/.idea/workspace.xml`

if this does not work, see the next section.

### Other IDEs

In order to be able to compile and execute the project it is necessary that in the project setup:
* all directories beginning with `src` are set as source folders
* all the `.jar` files in `lib/` are set as libraries
* Java compliance level is set to Java 8 (1.8)

## Building with Maven

All commands should be run from the root directory of the project. More details are available in the [Quick Reference](../Quick-Reference.pdf).

| Purpose | Command |
|---|---|
| Build, without running the tests | `mvn clean install -P build-only` (or `mvn clean install -DskipTests`) |
| Run the tests | `mvn test -P tests-only` |
| Build and run the tests | `mvn clean install` |
| Generate a jar with all dependencies | `mvn clean package` |

* The jar with all dependencies is generated in the `target/` directory, as `Flash-MAS-<version>-jar-with-dependencies.jar`. Note that it currently does not include the libraries in `lib/`, so these must also be added to the classpath.
* The source directories are configured in `pom.xml`, in the `build-helper-maven-plugin`: `src`, `src-examples`, `src-experiments` and `src-tests-manual` are source directories, and `src-tests` contains the automated tests.

## Running

### From the command line

Since the libraries have been organized on directories, there is a script that gathers all jars in a single directory. The script should be run **from the project root directory** and can be found at `script/make-lib-all.sh`.

Running FLASH-MAS should be as simple as:

* in Linux:

  ```bash
  java -cp "bin:lib-all/*" quick.Boot <args>
  ```

* in Windows:

  ```bash
  java -cp "bin;lib-all/*" quick.Boot <args>
  ```

If the project was built with Maven (see above), the compiled classes are in `target/classes`, so `target/classes` should be used instead of `bin`:

```bash
java -cp "target/classes:lib-all/*" quick.Boot <args>
```

The examples below use the Linux syntax; in Windows, use `;` instead of `:` in the value for `-cp`.

A simple Hello World agent can be started with:

```bash
java -cp "bin:lib-all/*" quick.Boot -agent HelloWorldAgent classpath:example.helloWorld.HelloWorldAgent
```

A composite agent ping-pong scenario can be run with:

```bash
java -cp "bin:lib-all/*" quick.Boot -package testing -loader agent:composite -node node1 -agent composite:AgentA -shard messaging -shard PingTest otherAgent:AgentB -shard EchoTesting -agent composite:AgentB -shard messaging -shard PingBackTest -shard EchoTesting
```

One "simple deployment" WebSocket test can be run with:

```bash
java -cp "bin:lib-all/*" quick.Boot -package test.simplePingPong -node node1 -pylon webSocket:pylon1 serverPort:8885 -agent AgentA classpath:PingPongAgent sendTo:AgentB -node node2 -pylon webSocket:pylon2 connectTo:ws://localhost:8885 -agent AgentB classpath:PingPongAgent
```

### From an IDE

To run the project from an IDE, you can run the class `test.compositePingPong.Boot` (in source directory `src-tests-manual`), which contains a `main` method. The expected results are in the `package-info.java` file for that package. Good tests for websocket-based communication are the classes with names starting with `Boot` in the package `test.webSocketDeployment` (also in `src-tests-manual`).
