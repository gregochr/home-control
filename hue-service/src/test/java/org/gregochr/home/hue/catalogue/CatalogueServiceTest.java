package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.junit.jupiter.api.Test;

class CatalogueServiceTest {

    private final RecordingReports sink = new RecordingReports();
    private final CatalogueService service = new CatalogueService(Pins.NONE, sink);

    @Test
    void startRegistersTheHomeAndReportsItOffline() {
        service.start();
        assertThat(sink.of("register")).extracting(RecordingReports.Call::resource).containsExactly(HueKinds.HOME);
        assertThat(sink.lastReport(HueKinds.HOME)).isEqualTo(HomeState.initial());
        assertThat(service.catalogue()).isEmpty();
        assertThat(service.ready()).isFalse();
    }

    private HomeState home() {
        return (HomeState) sink.lastReport(HueKinds.HOME);
    }

    @Test
    void aFailedFirstAttemptSaysOfflineAndNothingOfWhatItDidNotAnswer() {
        service.start();
        service.attempted();

        assertThat(home().unknown().names()).containsExactly("id", "keyRejected", "on", "tlsFailed", "unresolved");
        assertThat(home().online()).isFalse();
    }

    @Test
    void whatAFailedAttemptAnsweredIsSaid() {
        service.start();
        service.tlsAnswered();
        service.keyRejected(true);
        service.attempted();

        assertThat(home().unknown().names()).containsExactly("id", "on", "unresolved");
        assertThat(home().tlsFailed()).isFalse();
        assertThat(home().keyRejected()).isTrue();
    }

    @Test
    void aBridgeReadButNotYetCaughtUpIsNotSaidToBeOffline() {
        service.start();
        service.cacheChanged(Fx.view());

        assertThat(sink.of("report")).extracting(RecordingReports.Call::data).filteredOn(GroupState.class::isInstance)
            .isNotEmpty().allSatisfy(state -> assertThat(((GroupState) state).unknown().names())
                .containsExactly("online"));
        assertThat(home().unknown().names()).contains("online").doesNotContain("id", "on", "unresolved");

        service.tlsAnswered();
        service.keyAnswered();
        service.online(true);
        service.attempted();

        assertThat(home().unknown().names()).isEmpty();
        assertThat(home().online()).isTrue();
        assertThat(sink.of("report")).extracting(RecordingReports.Call::data).filteredOn(GroupState.class::isInstance)
            .last().satisfies(state -> assertThat(((GroupState) state).unknown().names()).isEmpty());
    }

    @Test
    void aBridgeCaughtUpButNotYetReadIsNeitherOnlineNorOffline() {
        service.start();
        service.online(true);
        service.attempted();

        assertThat(home().unknown().names()).contains("online");
    }

    @Test
    void beforeTheFirstReadTheCatalogueIsA503() {
        assertThatThrownBy(service::catalogueBody).isInstanceOf(CommandRejectedException.class)
            .extracting(error -> ((CommandRejectedException) error).problem().type())
            .isEqualTo(ProblemType.DEVICE_OFFLINE);
    }

    @Test
    void readyNeedsTheBridgeOnlineAndACatalogue() {
        service.start();
        service.online(true);
        assertThat(service.online()).isTrue();
        assertThat(service.ready()).isFalse();
        service.cacheChanged(Fx.view());
        assertThat(service.ready()).isTrue();
        service.online(false);
        assertThat(service.ready()).isFalse();
        assertThat(service.online()).isFalse();
        assertThat(service.catalogue()).isPresent();
    }

    @Test
    void aBridgeThatRefusedTheKeyIsOfflineEverywhereAndCommandsGet503FromTheSameSource() {
        HueAvailability availability = new HueAvailability(service);
        service.start();
        service.attempted();
        service.online(true);
        service.cacheChanged(Fx.view());
        assertThat(((GroupState) sink.lastReport(Fx.ROOM_1)).online()).isTrue();
        assertThat(availability.offline(Fx.ROOM_1, ResourceState.EMPTY)).isFalse();

        service.keyRejected(true);

        assertThat(((GroupState) sink.lastReport(Fx.ROOM_1)).online()).isFalse();
        assertThat(((GroupState) sink.lastReport(Fx.ZONE_A)).online()).isFalse();
        HomeState home = (HomeState) sink.lastReport(HueKinds.HOME);
        assertThat(home.online()).isFalse();
        assertThat(home.keyRejected()).isTrue();
        assertThat(availability.offline(Fx.ROOM_1, ResourceState.EMPTY)).isTrue();
        assertThat(service.ready()).isFalse();

        service.keyRejected(false);

        assertThat(((GroupState) sink.lastReport(Fx.ROOM_1)).online()).isTrue();
        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).online()).isTrue();
        assertThat(availability.offline(Fx.ROOM_1, ResourceState.EMPTY)).isFalse();
    }

    @Test
    void aBridgeWhoseIdentityDidNotVerifyIsOfflineEvenIfTheStreamLooksCaughtUp() {
        HueAvailability availability = new HueAvailability(service);
        service.start();
        service.attempted();
        service.online(true);
        service.cacheChanged(Fx.view());

        service.tlsFailed(true);

        HomeState home = (HomeState) sink.lastReport(HueKinds.HOME);
        assertThat(home.online()).isFalse();
        assertThat(home.tlsFailed()).isTrue();
        assertThat(((GroupState) sink.lastReport(Fx.ROOM_1)).online()).isFalse();
        assertThat(availability.offline(Fx.ROOM_1, ResourceState.EMPTY)).isTrue();

        service.tlsFailed(false);

        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).online()).isTrue();
        assertThat(availability.offline(Fx.ROOM_1, ResourceState.EMPTY)).isFalse();
    }

    @Test
    void theHomeIsOnlineOnlyWhenCommandsCanWorkSoNotBeforeACatalogueExists() {
        service.start();
        service.attempted();

        service.online(true);

        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).online()).isFalse();
        assertThat(service.ready()).isFalse();

        service.cacheChanged(Fx.view());

        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).online()).isTrue();
        assertThat(service.ready()).isTrue();
    }

    @Test
    void theStatusResourceIsBridgeHomeAndARoomNamedHomeIsARoomBesideIt() {
        service.start();
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.changed(Fx.rename(10, "Home")));

        ResourceId roomHome = Fx.group(HueKinds.ROOMS, "home");
        assertThat(sink.of("register")).extracting(RecordingReports.Call::resource).contains(HueKinds.HOME, roomHome);
        assertThat(HueKinds.HOME.path()).isEqualTo("bridge/home");
        assertThat(roomHome.path()).isEqualTo("rooms/home");
        assertThat(sink.lastReport(HueKinds.HOME)).isInstanceOf(HomeState.class);
        assertThat(sink.lastReport(roomHome)).isInstanceOf(GroupState.class);
    }

    @Test
    void everyGroupIsRegisteredBeforeTheCatalogueIsPublished() {
        List<Boolean> catalogueVisibleAtRegistration = new ArrayList<>();
        AtomicReference<CatalogueService> holder = new AtomicReference<>();
        CatalogueService checking = new CatalogueService(Pins.NONE, new RecordingReports() {
            @Override
            public void register(ResourceId resource) {
                super.register(resource);
                catalogueVisibleAtRegistration.add(resource.equals(HueKinds.HOME) ? null
                    : holder.get().catalogue().isPresent());
            }
        });
        holder.set(checking);
        checking.start();
        checking.cacheChanged(Fx.view());
        assertThat(catalogueVisibleAtRegistration).containsExactly(null, false, false, false, false);
    }

    /**
     * The seam: the sink looks at the catalogue every reader sees after each call the service makes to it, which is
     * every point at which the service can be between publishing a group's state and publishing the catalogue.
     * Every group the catalogue lists must already have a live state that is not gone.
     */
    @Test
    void noReaderEverFindsAGroupInTheCatalogueBeforeItsLiveState() {
        List<String> windows = new ArrayList<>();
        Map<ResourceId, Object> latest = new HashMap<>();
        AtomicReference<CatalogueService> holder = new AtomicReference<>();
        Runnable check = () -> holder.get().catalogue().ifPresent(catalogue -> catalogue.groups().stream()
            .filter(group -> !(latest.get(group.resource()) instanceof GroupState))
            .forEach(group -> windows.add(group.resource().path() + " is in the catalogue without a live state")));
        CatalogueService checking = new CatalogueService(Pins.NONE, new RecordingReports() {
            @Override
            public void register(ResourceId resource) {
                super.register(resource);
                check.run();
            }

            @Override
            public void report(ResourceId resource, ReportsOnline reported) {
                super.report(resource, reported);
                latest.put(resource, reported);
                check.run();
            }

            @Override
            public void occurrence(ResourceId resource, Object data) {
                super.occurrence(resource, data);
                check.run();
            }
        });
        holder.set(checking);
        checking.start();

        // An addition: the whole fixture arrives.
        checking.cacheChanged(Fx.view());
        // A removal: zone_a goes.
        checking.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(latest.get(Fx.ZONE_A)).isEqualTo(GoneState.of(HueIds.of(Fx.id(11))));
        // An addition of something that was gone: zone_a comes back.
        checking.cacheChanged(Fx.view());
        // A rename: room_1 is now called Lounge, so its old key goes and a new one appears.
        checking.cacheChanged(Fx.changed(Fx.rename(10, "Lounge")));

        assertThat(windows).isEmpty();
        assertThat(latest.get(Fx.ROOM_1)).isInstanceOf(GoneState.class);
        assertThat(latest.get(Fx.group(HueKinds.ROOMS, "lounge"))).isInstanceOf(GroupState.class);
        assertThat(latest.get(Fx.ZONE_A)).isInstanceOf(GroupState.class);
    }

    @Test
    void theOccurrenceComesAfterEveryStateOfTheChange() {
        service.start();
        service.cacheChanged(Fx.view());

        int occurrence = sink.calls.size() - 1;
        assertThat(sink.calls.get(occurrence).what()).isEqualTo("occurrence");
        int lastReport = 0;
        for (int index = 0; index < occurrence; index++) {
            if (sink.calls.get(index).what().equals("report")) {
                lastReport = index;
            }
        }
        assertThat(lastReport).isEqualTo(occurrence - 1);
        assertThat(sink.calls.get(lastReport).resource()).isEqualTo(HueKinds.HOME);
    }

    @Test
    void registrationsComeBeforeTheFirstReportOfAGroup() {
        service.start();
        service.cacheChanged(Fx.view());
        List<RecordingReports.Call> calls = sink.calls;
        int lastRegister = 0;
        int firstGroupReport = Integer.MAX_VALUE;
        for (int index = 0; index < calls.size(); index++) {
            RecordingReports.Call call = calls.get(index);
            if (call.what().equals("register")) {
                lastRegister = index;
            } else if (call.what().equals("report") && call.data() instanceof GroupState) {
                firstGroupReport = Math.min(firstGroupReport, index);
            }
        }
        assertThat(lastRegister).isLessThan(firstGroupReport);
        assertThat(sink.of("register")).hasSize(5);
    }

    @Test
    void everyGroupAndTheHomeAreReportedOnEachChange() {
        service.start();
        service.attempted();
        service.online(true);
        service.cacheChanged(Fx.view());
        assertThat(sink.lastReport(Fx.ROOM_1)).isInstanceOf(GroupState.class);
        GroupState room = (GroupState) sink.lastReport(Fx.ROOM_1);
        assertThat(room.online()).isTrue();
        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).online()).isTrue();
        service.online(false);
        assertThat(((GroupState) sink.lastReport(Fx.ZONE_A)).online()).isFalse();
    }

    @Test
    void tlsFailureIsReportedOnTheHomeOnly() {
        service.start();
        service.tlsFailed(true);
        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).tlsFailed()).isTrue();
        service.tlsFailed(false);
        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).tlsFailed()).isFalse();
    }

    @Test
    void aRefusedAppKeyIsReportedOnTheHomeOnlyAndKeepsTheOtherFlagsApart() {
        service.start();
        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).keyRejected()).isFalse();

        service.keyRejected(true);
        HomeState refused = (HomeState) sink.lastReport(HueKinds.HOME);
        assertThat(refused.keyRejected()).isTrue();
        assertThat(refused.tlsFailed()).isFalse();
        assertThat(refused.online()).isFalse();

        service.tlsFailed(true);
        service.keyRejected(false);
        HomeState accepted = (HomeState) sink.lastReport(HueKinds.HOME);
        assertThat(accepted.keyRejected()).isFalse();
        assertThat(accepted.tlsFailed()).isTrue();
    }

    @Test
    void theFirstCatalogueEmitsOneCatalogueChanged() {
        service.start();
        service.cacheChanged(Fx.view());
        assertThat(sink.of("occurrence")).hasSize(1);
        assertThat(sink.of("occurrence").get(0).resource()).isEqualTo(HueKinds.HOME);
    }

    @Test
    void anUnchangedCatalogueEmitsNoFurtherCatalogueChanged() {
        service.start();
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.view());
        assertThat(sink.of("occurrence")).hasSize(1);
    }

    @Test
    void anyChangeToTheCatalogueEmitsOneMoreCatalogueChangedOnTheHome() {
        service.start();
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.changed(Fx.rename(301, "Another name")));
        assertThat(sink.of("occurrence")).hasSize(2);
        RecordingReports.Call call = sink.of("occurrence").get(1);
        assertThat(call.resource()).isEqualTo(HueKinds.HOME);
        assertThat(call.data()).isEqualTo(Map.of("name", "catalogue-changed"));
    }

    @Test
    void aRenameIsLoggedByKeysOnly() {
        service.start();
        service.cacheChanged(Fx.view());
        try (LogCapture log = LogCapture.of(CatalogueService.class)) {
            service.cacheChanged(Fx.changed(Fx.rename(10, "Lounge")));
            assertThat(log.everything()).anySatisfy(line -> assertThat(line)
                .contains("key changed").contains("rooms").contains("room_1").contains("lounge"));
            assertThat(log.everything()).noneMatch(line -> line.contains("Lounge") || line.contains("Room 1"));
        }
    }

    @Test
    void aNameChangeThatKeepsTheKeyLogsNoRename() {
        service.start();
        service.cacheChanged(Fx.view());
        try (LogCapture log = LogCapture.of(CatalogueService.class)) {
            service.cacheChanged(Fx.changed(Fx.rename(10, "ROOM 1")));
            assertThat(log.everything()).noneMatch(line -> line.contains("key changed"));
        }
        assertThat(sink.of("occurrence")).as("the first catalogue's and the change's").hasSize(2);
    }

    @Test
    void aGroupThatDisappearsReportsGoneAndIsNeverUnregistered() {
        service.start();
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(sink.lastReport(Fx.ZONE_A)).isEqualTo(GoneState.of(HueIds.of(Fx.id(11))));
        assertThat(sink.of("register")).hasSize(5);
        assertThat(service.catalogue().orElseThrow().group(Fx.ZONE_A)).isEmpty();
    }

    @Test
    void aGroupThatComesBackReusesItsRegistrationAndReportsLiveAgain() {
        service.start();
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.changed(Fx.remove(11)));
        service.cacheChanged(Fx.view());
        assertThat(sink.of("register")).hasSize(5);
        assertThat(sink.lastReport(Fx.ZONE_A)).isInstanceOf(GroupState.class);
    }

    @Test
    void aGoneGroupKeepsReportingGoneOnLaterChanges() {
        service.start();
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.changed(Fx.remove(11)));
        service.online(false);
        assertThat(sink.lastReport(Fx.ZONE_A)).isEqualTo(GoneState.of(HueIds.of(Fx.id(11))));
    }

    @Test
    void aNewRoomIsRegisteredWhenItAppears() {
        service.start();
        service.cacheChanged(Fx.changed(Fx.remove(10)));
        assertThat(sink.of("register")).hasSize(4);
        service.cacheChanged(Fx.view());
        assertThat(sink.of("register")).hasSize(5);
        assertThat(sink.of("register").get(4).resource()).isEqualTo(Fx.ROOM_1);
    }

    @Test
    void anUnresolvedEntryIsWarnedAboutOnceAndWithoutItsName() {
        service.start();
        try (LogCapture log = LogCapture.of(CatalogueService.class)) {
            CacheView view = Fx.changed(Fx.rename(100, "!!!"));
            service.cacheChanged(view);
            service.cacheChanged(view);
            service.online(true);
            assertThat(log.everything()).filteredOn(line -> line.contains("No usable key")).hasSize(1)
                .allSatisfy(line -> assertThat(line).contains("lights").contains("no-key").doesNotContain("!!!"));
        }
    }

    @Test
    void theHomeListsTheUnresolvedEntries() {
        service.start();
        service.cacheChanged(Fx.changed(Fx.rename(100, "!!!")));
        assertThat(((HomeState) sink.lastReport(HueKinds.HOME)).unresolved())
            .containsExactly("lights/" + HueIds.of(Fx.id(100)));
    }

    @Test
    void theCatalogueBodyIsServedFromTheCacheWithNoBridgeTraffic() {
        service.start();
        service.cacheChanged(Fx.view());
        CatalogueBody body = service.catalogueBody();
        assertThat(body.rooms()).hasSize(1);
        assertThat(body.zones()).hasSize(3);
        assertThat(body.scenes()).hasSize(19);
        assertThat(body.lights()).hasSize(6);
        assertThat(body.unresolved()).isEmpty();
    }

    @Test
    void pinsAreAppliedByTheService() {
        CatalogueService pinned = new CatalogueService(new Pins(Map.of("lounge", HueIds.of(Fx.id(10))), Map.of(),
            Map.of(), Map.of()), sink);
        pinned.start();
        pinned.cacheChanged(Fx.view());
        assertThat(pinned.catalogue().orElseThrow().rooms().get(0).key().value()).isEqualTo("lounge");
        assertThat(sink.of("register")).extracting(RecordingReports.Call::resource)
            .contains(Fx.group(HueKinds.ROOMS, "lounge"));
    }

    @Test
    void availabilityIsReadyNegated() {
        HueAvailability availability = new HueAvailability(service);
        service.start();
        assertThat(availability.offline(Fx.ROOM_1, null)).isTrue();
        service.online(true);
        assertThat(availability.offline(Fx.ROOM_1, null)).isTrue();
        service.cacheChanged(Fx.view());
        assertThat(availability.offline(Fx.ROOM_1, null)).isFalse();
    }

    @Test
    void aRenameBetweenKindsIsFoundPerKind() {
        Catalogue before = Fx.catalogue();
        Catalogue after = CatalogueBuilder.build(Fx.changed(data -> {
            Fx.rename(10, "Lounge").accept(data);
            Fx.rename(11, "Attic").accept(data);
            Fx.rename(100, "Lamp").accept(data);
        }), Pins.NONE);
        List<CatalogueDiff.Rename> renames = CatalogueDiff.renames(before, after);
        assertThat(renames).contains(new CatalogueDiff.Rename("rooms", "room_1", "lounge"),
            new CatalogueDiff.Rename("zones", "zone_a", "attic"),
            new CatalogueDiff.Rename("lights", "light_1", "lamp"));
        assertThat(renames).anyMatch(rename -> rename.kind().equals("scenes")
            && rename.from().equals("room_1_scene_1") && rename.to().equals("lounge_scene_1"));
        assertThat(CatalogueDiff.renames(before, before)).isEmpty();
    }

    @Test
    void anEntryThatIsNewIsNotARename() {
        Catalogue before = CatalogueBuilder.build(Fx.changed(Fx.remove(11)), Pins.NONE);
        assertThat(CatalogueDiff.renames(before, Fx.catalogue())).isEmpty();
    }
}
