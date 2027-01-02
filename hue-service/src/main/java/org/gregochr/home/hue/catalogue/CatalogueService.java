package org.gregochr.home.hue.catalogue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.gregochr.home.hue.bridge.BridgeStatusListener;
import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.Known;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the service's picture of the bridge: the current {@link Catalogue}, the online flag and the reported state
 * of every resource. It is the {@link BridgeStatusListener} the bridge client reports to (STEP-3, "Status seam").
 *
 * <p>On each new view it rebuilds the catalogue, registers the resources it has not registered before, reports the
 * live groups' states, and only then publishes the new catalogue (then the gone states and the home, then the
 * occurrence), so a controller can never resolve a key the queues do not know nor read a catalogued group's empty
 * state. A resource is
 * never unregistered: one that disappears reports {@code gone: true}, and one that comes back reuses its
 * registration. A key change is logged by key, and any difference at all emits {@code catalogue-changed} on
 * {@code bridge/home}.
 *
 * <p>Callbacks come from several threads and are serialised here. Readers use the volatile fields and never wait
 * for this lock, so {@link #ready()} is safe to call from inside the queues.
 */
public final class CatalogueService implements BridgeStatusListener {

    /** The payload of the occurrence emitted when the catalogue changed. */
    static final Map<String, String> CATALOGUE_CHANGED = Map.of("name", "catalogue-changed");

    private static final Logger LOG = LoggerFactory.getLogger(CatalogueService.class);

    private final Pins pins;
    private final DeviceReports reports;
    private final Set<ResourceId> registered = new HashSet<>();
    private final Map<ResourceId, String> lastIds = new HashMap<>();
    private final Set<String> warned = new HashSet<>();
    private final Snapshots snapshots = new Snapshots();
    private volatile CacheView view = CacheView.empty();
    private volatile boolean tlsFailed;
    private volatile boolean keyRejected;
    private volatile Catalogue catalogue;
    private volatile boolean online;
    private boolean attempted;
    private boolean tlsAnswered;
    private boolean keyAnswered;
    /** The cache has stopped being fed since it was last read in full. */
    private boolean unheard;
    /** Whether a loss of the stream is counted and not yet told here. */
    private volatile BooleanSupplier lossUntold = () -> false;

    /**
     * Creates the service. It does nothing until {@link #start()}.
     *
     * @param pins the owner's pins
     * @param reports where registrations, reports and occurrences go
     */
    public CatalogueService(Pins pins, DeviceReports reports) {
        this.pins = Objects.requireNonNull(pins, "pins");
        this.reports = Objects.requireNonNull(reports, "reports");
    }

    /**
     * Registers {@code bridge/home} and reports it offline, before any catalogue exists, so that {@code tlsFailed}
     * and {@code online: false} show even when the bridge was never reachable.
     */
    public synchronized void start() {
        reports.register(HueKinds.HOME);
        registered.add(HueKinds.HOME);
        publish();
    }

    @Override
    public synchronized void online(boolean nowOnline) {
        this.online = nowOnline;
        // a change of the connection is an answer of its own, whether or not the attempt has been told as over
        this.attempted = true;
        publish();
    }

    @Override
    public synchronized void attempted() {
        this.attempted = true;
        publish();
    }

    @Override
    public synchronized void tlsFailed(boolean failed) {
        this.tlsFailed = failed;
        this.tlsAnswered = true;
        publish();
    }

    @Override
    public synchronized void keyRejected(boolean rejected) {
        this.keyRejected = rejected;
        this.keyAnswered = true;
        publish();
    }

    @Override
    public synchronized void tlsAnswered() {
        this.tlsAnswered = true;
        publish();
    }

    @Override
    public synchronized void keyAnswered() {
        this.keyAnswered = true;
        publish();
    }

    @Override
    public void lossesCountedBy(BooleanSupplier untold) {
        this.lossUntold = untold;
    }

    @Override
    public synchronized void streamLost() {
        if (!unheard) {
            unheard = true;
            publish();
        }
    }

    @Override
    public synchronized void caughtUp(CacheView newView) {
        show(newView, true);
    }

    @Override
    public synchronized void cacheChanged(CacheView newView) {
        show(newView, false);
    }

    private void show(CacheView newView, boolean heardAgain) {
        Catalogue next = CatalogueBuilder.build(newView, pins);
        Catalogue previous = catalogue;
        next.groups().forEach(group -> {
            if (!registered.contains(group.resource())) {
                reports.register(group.resource());
                registered.add(group.resource());
            }
            lastIds.put(group.resource(), group.id());
        });
        this.view = newView;
        // only with the view in place: until then what is held is what was held over the gap
        if (heardAgain) {
            unheard = false;
        }
        // A reader that finds a group in the catalogue must find its live state: the live groups' states first,
        // then the catalogue, then the gone states and the home, then the occurrence that tells clients to read it.
        boolean heard = heard();
        publishGroups(next, heard);
        this.catalogue = next;
        publishGoneAndHome(next, heard);
        warnAboutUnresolved(next);
        if (!next.equals(previous)) {
            if (previous != null) {
                CatalogueDiff.renames(previous, next).forEach(rename -> LOG.info(
                    "key changed kind={} from={} to={}", rename.kind(), rename.from(), rename.to()));
            }
            reports.occurrence(HueKinds.HOME, CATALOGUE_CHANGED);
        }
    }

    /**
     * Returns the current catalogue.
     *
     * @return the catalogue, or empty before the first full read of the bridge
     */
    public Optional<Catalogue> catalogue() {
        return Optional.ofNullable(catalogue);
    }

    /**
     * Keeps a group's snapshot (PLAN 6.6) and reports the group's state again, so that {@code snapshotAt} shows.
     *
     * @param group the room or zone
     * @param snapshot the snapshot, which replaces the group's earlier one
     */
    public synchronized void snapshotTaken(Catalogue.Group group, Snapshot snapshot) {
        snapshots.put(group.hueId(), snapshot);
        publish();
    }

    /**
     * Finds a group's snapshot. Readers never wait for the lock that publishes.
     *
     * @param group the room or zone
     * @return its snapshot, or empty if none was taken since the service started
     */
    public Optional<Snapshot> snapshot(Catalogue.Group group) {
        return snapshots.get(group.hueId());
    }

    /**
     * Tells whether the bridge reports this group on or off but with no brightness, as it does for a group with no
     * dimmable lights. A group it reports nothing about is not one. Reads only volatile fields.
     *
     * @param group the room or zone
     * @return true if it has no dimmable lights
     */
    public boolean noDimmableLights(Catalogue.Group group) {
        return view.groupedLight(group.hueId())
            .filter(grouped -> grouped.on() != null)
            .filter(grouped -> grouped.dimming() == null || grouped.dimming().brightness() == null)
            .isPresent();
    }

    /**
     * Returns the catalogue as the API shows it. A read of the cache: it never causes bridge traffic.
     *
     * @return the body
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException 503 {@code device-offline} if the
     *     bridge has not been read yet
     */
    public CatalogueBody catalogueBody() {
        return CatalogueBody.of(catalogue().orElseThrow(HueProblems::bridgeOffline));
    }

    /**
     * Tells whether the bridge is online, as the bridge client last reported.
     *
     * @return true if it is
     */
    public boolean online() {
        return online;
    }

    /**
     * Tells whether commands can be taken: the bridge is usable (online, its identity verified, its key accepted)
     * and a catalogue has been built. This is the same fold that {@code reported.online} shows. Reads only
     * volatile fields.
     *
     * @return true if so
     */
    public boolean ready() {
        return usable() && catalogue != null;
    }

    /**
     * The one source of the reported {@code online} and of the 503 at enqueue: the event stream is caught up, the
     * bridge's identity verified and it accepts the app key. {@code tlsFailed} and {@code keyRejected} stay in the
     * home state as diagnostics. Reads only volatile fields.
     */
    private boolean usable() {
        return online && !tlsFailed && !keyRejected;
    }

    private void publish() {
        Catalogue current = catalogue == null ? Catalogue.EMPTY : catalogue;
        boolean heard = heard();
        publishGroups(current, heard);
        publishGoneAndHome(current, heard);
    }

    /** Whether the cache may be stood by as this report is made: no loss told, and none counted and still to come. */
    private boolean heard() {
        return !unheard && !lossUntold.getAsBoolean();
    }

    private void publishGroups(Catalogue current, boolean heard) {
        for (Catalogue.Group group : current.groups()) {
            // until a first attempt has ended, the service has not found out whether the bridge is usable
            reports.report(group.resource(), StateProjector.group(group, current, view,
                Known.of(usable()).onlyIf(attempted), heard, snapshots.at(group.hueId())));
        }
    }

    private void publishGoneAndHome(Catalogue current, boolean heard) {
        Set<ResourceId> live = new HashSet<>();
        current.groups().forEach(group -> live.add(group.resource()));
        for (ResourceId resource : registered) {
            if (!HueKinds.HOME.equals(resource) && !live.contains(resource)) {
                reports.report(resource, GoneState.of(lastIds.get(resource)));
            }
        }
        // a bridge that is usable but not yet read is neither ready nor offline
        reports.report(HueKinds.HOME, StateProjector.home(catalogue, view,
            Known.of(ready()).onlyIf(attempted && !(usable() && catalogue == null)),
            Known.of(tlsFailed).onlyIf(tlsAnswered), Known.of(keyRejected).onlyIf(keyAnswered), heard));
    }

    /** Logs each resource without a usable key, and each pin that matched nothing, once. */
    private void warnAboutUnresolved(Catalogue next) {
        for (Catalogue.Unresolved entry : next.unresolved()) {
            if (warned.add(entry.label() + " " + entry.reason())) {
                LOG.warn("No usable key kind={} id={} reason={}", entry.kind(), entry.id(), entry.reason());
            }
        }
    }
}
