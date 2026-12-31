package org.gregochr.home.hue.state.model;

import org.gregochr.home.hue.catalogue.CatalogueService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.hue.bridge.ModelHueSeams;

/** One life of the service, and what the network has seen of it. */
final class Life {

    ModelHueSeams seams;
    final Map<String, Object> reported = new LinkedHashMap<>();
    final List<Timer> timers = new ArrayList<>();
    /** Fired timers whose tasks have started and not yet taken a lock. */
    final List<Runnable> started = new ArrayList<>();
    HueNet.Stream stream;
    /** The probes and reconciliations under way. */
    final List<Side> sides = new ArrayList<>();
    /** When the periodic probe and reconciliation are next due. */
    long probeDue;
    long reconcileDue;
    /** The number of the stream on which a full read was answered, or 0. */
    int readOn;
    boolean attemptEnded;
    boolean requested;
    boolean tlsAnswered;
    boolean keyAnswered;
    /** Whether a change of the connection has been told: caught up, lost, or online or not. */
    boolean connectionTold;
    CatalogueService catalogue;
    /** As many losses of the stream as the listener has taken in. */
    long takenIn;
    boolean everRead;

    /** Starts one of the monitor's background reads, unless one of its name is still going. */
    private Side beside(String name, Runnable work) {
        if (sides.stream().anyMatch(side -> side.name.equals(name))) {
            return null;
        }
        Side side = new Side(name, work);
        sides.add(side);
        return side;
    }

    void probe() {
        beside("probe", seams::probe);
    }

    void reconcile() {
        beside("reconcile", seams::reconcile);
    }

    /** The topology's read shares the reconciliation's name: one of the two at a time. */
    void topology() {
        Side begun = beside("reconcile", seams::reconcileTopology);
        if (begun != null) {
            begun.forces = true;
        }
    }

    void resume(int pick) {
        if (sides.isEmpty()) {
            return;
        }
        Side side = sides.get(Math.floorMod(pick, sides.size()));
        if (side.resume()) {
            sides.remove(side);
        }
    }

    boolean correcting() {
        return sides.stream().anyMatch(Side::correcting);
    }
}
