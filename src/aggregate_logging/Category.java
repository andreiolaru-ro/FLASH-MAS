package aggregate_logging;

/**
 * Categories of messages used in the simulations (e.g. Wolf-Sheep) and when entities are deployed.
 */
public enum Category implements LogAggregate {
    /**
     * Steps and changes of state of entities: an entity started, stopped, made a step, etc.
     */
    LIFECYCLE,
    /**
     * An entity eats another one (e.g. a sheep eats grass, a wolf eats a sheep).
     */
    EATING,
    /**
     * Messages sent or received between entities.
     */
    COMMUNICATION,
    /**
     * Things that went wrong, e.g. an entity failed to start, stop or load.
     */
    ERRORS,
    /**
     * Registering and loading entities when the deployment starts.
     */
    SETUP
}
