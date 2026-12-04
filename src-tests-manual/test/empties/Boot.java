package test.empties;

import net.xqhs.flash.core.DeploymentConfiguration.SourceFileDirectory;
import net.xqhs.flash.core.util.ManualTest;
import net.xqhs.flash.core.util.PlatformUtils;
import net.xqhs.flash.core.util.TestCase;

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
	 * Empty deployments from XML files.
	 */
	@TestCase(description = "empty scenario, from XML")
	void emptyScenarioXML() {
		a(THIS_DIRECTORY + "empty-scenario.xml");
	}

	@SuppressWarnings("javadoc")
	@TestCase(description = "empty nodes, from XML")
	void emptyNodesXML() {
		a(THIS_DIRECTORY + "empty-nodes.xml");
	}

	@SuppressWarnings("javadoc")
	@TestCase(description = "empty agents, from XML")
	void emptyAgentsXML() {
		a(THIS_DIRECTORY + "empty-agents.xml");
	}

	/**
	 * Empty scenario, no arguments at all.
	 */
	@TestCase(description = "empty scenario, no arguments")
	void emptyScenario() {
		// nothing to add
	}

	/**
	 * Two empty nodes, from the CLI.
	 */
	@TestCase(description = "two empty nodes, from CLI", isDefault = true)
	void emptyNodes() {
		a("-node node1 -node node2");
	}

	/**
	 * Two agents without names, from the CLI.
	 */
	@TestCase(description = "agents without names, from CLI")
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
		run(Boot.class, args);
	}
}