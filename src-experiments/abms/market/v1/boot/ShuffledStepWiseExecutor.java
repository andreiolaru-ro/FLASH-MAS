package abms.market.v1.boot;

import java.util.BitSet;
import java.util.List;

import abms.smartMeeting.ScenarioTrace;
import net.xqhs.flash.abms.RandomContext;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SimulationContext;
import net.xqhs.flash.abms.StepWiseExecutor;
import net.xqhs.flash.abms.SteppableEntity;
import net.xqhs.flash.core.Entity;

public class ShuffledStepWiseExecutor extends StepWiseExecutor {

    private Simulation simulationReference;
    private RandomContext randomContext;
    private int[] awakeIndexBuffer = new int[0];

    @Override
    public boolean addContext(EntityProxy<Simulation> context) {
        simulationReference = (Simulation) context;
        return super.addContext(context);
    }

    @Override
    public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
        if (context instanceof Simulation) {
            simulationReference = (Simulation) context;
        }
        return super.addGeneralContext(context);
    }

    @Override
    protected void runStep(long step) {
        li("Step []", Long.valueOf(step));
        ScenarioTrace.setStep(step);
        List<Entity<?>> snapshot = simulationReference.getSimulationObjectsSnapshot();
        BitSet awake = simulationReference.getAwakeObjects();
        simulationReference.applyWakeUps(step);
        SimulationContext[] contexts = simulationReference.getSimulationContexts().toArray(new SimulationContext[0]);
        simulationReference.clearDeregistered();

        if (randomContext == null) {
            for (SimulationContext context : contexts) {
                if (context instanceof RandomContext) {
                    randomContext = (RandomContext) context;
                    break;
                }
            }
        }

        if (awakeIndexBuffer.length < snapshot.size()) {
            awakeIndexBuffer = new int[snapshot.size()];
        }
        int awakeCount = 0;
        for (int index = awake.nextSetBit(0); index >= 0 && index < snapshot.size(); index = awake.nextSetBit(index + 1)) {
            awakeIndexBuffer[awakeCount++] = index;
        }
        if (randomContext != null && awakeCount > 1) {
            for (int k = awakeCount - 1; k > 0; k--) {
                int swapIndex = randomContext.nextInt(k + 1);
                int temp = awakeIndexBuffer[k];
                awakeIndexBuffer[k] = awakeIndexBuffer[swapIndex];
                awakeIndexBuffer[swapIndex] = temp;
            }
        }

        for (int position = 0; position < awakeCount; position++) {
            stepAwakeEntity(awakeIndexBuffer[position], step, snapshot, awake, contexts);
        }

        for (SimulationContext context : contexts) {
            context.validateAndExecutePendingActions();
        }
        simulationReference.stepCompleted();
    }

    private void stepAwakeEntity(int entityIndex, long step, List<Entity<?>> snapshot, BitSet awake,
                                 SimulationContext[] contexts) {
        Entity<?> entity = snapshot.get(entityIndex);
        if (simulationReference.isDeregistered(entity)) {
            return;
        }
        for (SimulationContext context : contexts) {
            context.sendEvents(entity);
            if (simulationReference.isDeregistered(entity)) {
                return;
            }
        }
        if (simulationReference.isDeregistered(entity)) {
            return;
        }
        if (entity instanceof SteppableEntity) {
            SteppableEntity steppable = (SteppableEntity) entity;
            awake.clear(entityIndex);
            steppable.step();
            long nextStep = steppable.nextStep(step);
            if (nextStep == step + 1) {
                awake.set(entityIndex);
            } else if (nextStep != Long.MAX_VALUE) {
                simulationReference.wakeUpAt(entity, nextStep);
            }
        }
    }
}
