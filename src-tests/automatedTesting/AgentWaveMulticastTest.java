package automatedTesting;

import net.xqhs.flash.core.agent.AgentWave;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for multicast destination handling in AgentWave.
 */
public class AgentWaveMulticastTest {

    /** Checks that multiple destinations can be added. */
    @Test
    public void testAddDestinations() {
        AgentWave wave = new AgentWave("hello", "AgentA", "pong");

        wave.addDestination("AgentB", "pong");
        wave.addDestination("AgentC/pong");

        assertEquals(
                Arrays.asList("AgentA/pong", "AgentB/pong", "AgentC/pong"),
                wave.getCompleteDestinations()
        );
        assertTrue(wave.isMulticast());
    }

    /** Checks the behavior of a single-destination wave. */
    @Test
    public void testUnicast() {
        AgentWave wave = new AgentWave("hello", "AgentA", "pong");

        assertFalse(wave.isMulticast());
        assertEquals(1, wave.getCompleteDestinations().size());
        assertEquals(1, wave.splitByDestination().size());
    }

    /** Checks that multicast waves are split into unicast waves. */
    @Test
    public void testSplitByDestination() {
        AgentWave wave = new AgentWave("hello", "AgentA", "pong");
        wave.addDestination("AgentB", "pong");
        wave.addDestination("AgentC", "pong");
        wave.addSourceElementFirst("Sender");

        List<AgentWave> waves = wave.splitByDestination();

        assertEquals(3, waves.size());

        for (AgentWave splitWave : waves) {
            assertFalse(splitWave.isMulticast());
            assertEquals("hello", splitWave.getContent());
            assertEquals("Sender", splitWave.getFirstSource());
        }

        assertEquals("AgentA/pong", waves.get(0).getCompleteDestination());
        assertEquals("AgentB/pong", waves.get(1).getCompleteDestination());
        assertEquals("AgentC/pong", waves.get(2).getCompleteDestination());

        assertEquals(3, wave.getCompleteDestinations().size());
    }

    /** Checks that destinations are rotated in order. */
    @Test
    public void testRotateDestinations() {
        AgentWave wave = new AgentWave("hello", "AgentA", "pong");
        wave.addDestination("AgentB", "pong");
        wave.addDestination("AgentC", "pong");

        wave.rotateDestinations(1);

        assertEquals("AgentB/pong", wave.getCompleteDestination());
        assertEquals("AgentB", wave.getFirstDestinationElement());

        wave.rotateDestinations(1);

        assertEquals("AgentC/pong", wave.getCompleteDestination());
        assertEquals("AgentC", wave.getFirstDestinationElement());
    }

    /** Checks that only the first destination is kept. */
    @Test
    public void testRemoveOtherDestinations() {
        AgentWave wave = new AgentWave("hello", "AgentA", "pong");
        wave.addDestination("AgentB", "pong");
        wave.addDestination("AgentC", "pong");

        wave.removeOtherDestinations();

        assertFalse(wave.isMulticast());
        assertEquals(
                Arrays.asList("AgentA/pong"),
                wave.getCompleteDestinations()
        );
    }
}
