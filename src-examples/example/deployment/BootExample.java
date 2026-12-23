package example.deployment;

import net.xqhs.flash.core.DeploymentConfiguration.SourceFileDirectory;
import net.xqhs.flash.core.util.PlatformUtils;
import testing.ManualTest;
import testing.TestCase;

/**
 * Use this class to start some example configurations.
 * <p>
 * Some of them are just examples of how to specify a configuration and don't actually do anything.
 *
 * @author Andrei Olaru
 * @author Miruna Gavrilescu
 */
public class BootExample extends ManualTest {

	/**
	 * This directory.
	 */
	static String THIS_DIRECTORY = PlatformUtils.buildDirPath(SourceFileDirectory.SRC_EXAMPLES,
			BootExample.class);

	/**
	 * Include the sending agent in version0 scenario.
	 */
	static final int	AGENT_A				= 1 << 0;
	/**
	 * Include the receiving agent in version0 scenario.
	 */
	static final int	AGENT_B				= 1 << 1;
	/**
	 * Include a local pylon definition in version0 scenario.
	 */
	static final int	LOCAL_PYLON			= 1 << 2;
	/**
	 * Include a websocket pylon definition in version0 scenario.
	 */
	static final int	WEBSOCKET_PYLON		= 1 << 3;
	/**
	 * Include the node definition in version0 scenario.
	 */
	static final int	NODE				= 1 << 4;

	/**
	 * A customizable configuration of a simple scenario, with several variants.
	 */
	@TestCase(name = "auto", mask = AGENT_A | AGENT_B, isDefault = true,
			description = "just the agents, the node and the pylon will be automatically added")
	@TestCase(name = "localPylon", mask = AGENT_A | AGENT_B | LOCAL_PYLON,
			description = "the node will be automatically added")
	@TestCase(name = "websocketPylon", mask = AGENT_A | AGENT_B | WEBSOCKET_PYLON,
			description = "the node will be automatically added")
	@TestCase(name = "node", mask = AGENT_A | AGENT_B | NODE, description = "the pylon will be automatically added")
	@TestCase(name = "explicit", mask = AGENT_A | AGENT_B | NODE | LOCAL_PYLON,
			description = "everything is explicitly defined in the scenario")
	void version0() {
		aif(AGENT_A | AGENT_B, "-package testing");
		aif(NODE, "-node node1");
		aif(LOCAL_PYLON, "-pylon local:main");
		aif(WEBSOCKET_PYLON, "-pylon webSocket:ws serverPort:8886");
		aif(AGENT_A, "-agent PingPong:AgentA sendTo:AgentB");
		aif(AGENT_B, "-agent PingPong:AgentB");
	}

	/**
	 * Equivalent to the "auto" test case, from an XML file.
	 */
	@TestCase(description = "equivalent to auto, from XML")
	void simpleXML() {
		a(THIS_DIRECTORY + "simpleDeployment.xml");
	}

	/**
	 * The complex deployment in the given XML file.
	 */
	@TestCase(description = "complex deployment, from XML")
	void complexXML() {
		a(THIS_DIRECTORY + "complexDeployment.xml");
	}

	/**
	 * A complex deployment with an auto-created node.
	 */
	@TestCase(description = "complex deployment with automatic node, from XML")
	void complexAutonodeXML() {
		a(THIS_DIRECTORY + "complexDeployment-autonode.xml");
	}

	/**
	 * A configuration which is entirely specified via CLI arguments, with three nodes.
	 */
	@TestCase(description = "three nodes, everything specified via CLI")
	void version1() {
		a("-package example.simplePingPong");
		a("-loader agent:composite");
		a("-pylon webSocket:ws connectTo:ws://localhost:8886");
		a("-node A");
		a("-pylon webSocket:wsMain serverPort:8886");
		a("-agent PingPong:agentA1 sendTo:agentA2 sendTo:agentB2 sendTo:agentC2");
		a("-agent PingPong:agentA2");
		a("-node B");
		a("-agent PingPong:agentB1 sendTo:agentB2 sendTo:agentA1 sendTo:agentC2");
		a("-agent PingPong:agentB2");
		a("-node C");
		a("-agent PingPong:agentC1 sendTo:agentB2 sendTo:agentA1 sendTo:agentB2");
		a("-agent PingPong:agentC2");
	}

	/**
	 * Main method.
	 *
	 * @param args
	 *            - <code>case:name</code> to choose the test case.
	 */
	public static void main(String[] args) {
		run(BootExample.class, args);
		// other ways to choose the test case directly from the code:
		// run(BootExample.class, "explicit"); // a test case, by name
		// run(BootExample.class, "auto", NODE); // a test case, with NODE added to its mask
		// runMask(BootExample.class, "auto", AGENT_A | AGENT_B | WEBSOCKET_PYLON); // a test case, with another mask
	}
}