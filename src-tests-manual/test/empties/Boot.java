package test.empties;

import net.xqhs.flash.core.DeploymentConfiguration.SourceFileDirectory;
import net.xqhs.flash.core.util.PlatformUtils;
import testing.ManualTest;
import testing.TestCase;

/**
 * Runs empty deployments, from XML files or from the CLI.
 *
 * @author Andrei Olaru
 */
public class Boot extends ManualTest {

	/**
	 * This directory.
	 */
	static String THIS_DIRECTORY = PlatformUtils.buildDirPath(SourceFileDirectory.SRC_TESTS_MANUAL, Boot.class);

	/**
	 * Empty XML deployment file.
	 */
	@TestCase(name = "empty XML deployment", description = "empty scenario, from XML")
	void emptyScenarioXML() {
		a(THIS_DIRECTORY + "empty-scenario.xml");
	}

	/**
	 * Empty nodes in XML deployment file.
	 */
	@TestCase(name = "empty XML nodes", description = "empty nodes, from XML")
	void emptyNodesXML() {
		a(THIS_DIRECTORY + "empty-nodes.xml");
	}

	/**
	 * Empty agents in XML deployment file.
	 */
	@TestCase(name = "empty XML agents", description = "empty agents, from XML")
	void emptyAgentsXML() {
		a(THIS_DIRECTORY + "empty-agents.xml");
	}

	/**
	 * Empty scenario, no arguments at all.
	 */
	@TestCase(name = "no args", description = "empty scenario, no arguments")
	void emptyScenario() {
		// nothing to add
	}

	/**
	 * Two empty nodes, from the CLI.
	 */
	@TestCase(name = "empty CLI nodes", description = "two empty nodes, from CLI", isDefault = true)
	void emptyNodes() {
		a("-node node1 -node node2");
	}

	/**
	 * Two agents without names, from the CLI.
	 */
	@TestCase(name = "noname agents", description = "agents without names, from CLI")
	void emptyAgents() {
		a("-agent -agent");
	}

	/**
	 * Main method.
	 *
	 * @param args
	 *            - <code>case:name</code> to choose the test case.
	 */
	public static void main(String[] args) {
		run(Boot.class, "noname agents");
	}
}