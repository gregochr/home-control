package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.room.ArtIds;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.CatalogueBuilder;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Which members of a group a group volume writes, and at which cap. */
class GroupTargetTest {

    private static final Group GROUP = new Group(FakeIds.player(1),
        List.of(FakeIds.player(1), FakeIds.player(2), FakeIds.player(3)));

    private static final HouseholdStatus FOUND = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN,
        List.of(), null, 0, false, false);

    private static RoomStates.Published published(Topology topology) {
        Catalogue catalogue = CatalogueBuilder.build(new CatalogueBuilder.Inputs(topology, List.of(), Map.of(),
            FOUND, Catalogue.EMPTY, ArtIds.random(ArtRules.defaults())), TestSettings.defaults());
        return new RoomStates.Published(catalogue, topology);
    }

    @Test
    void aMemberInTheCatalogueIsWrittenUnderItsOwnCap() {
        List<GroupTarget> targets = GroupTarget.of(GROUP, published(Topologies.grouped(1, 1, 2, 3)), 50);

        assertThat(targets).extracting(GroupTarget::label).containsExactly("room_1", "room_2", "room_3");
        assertThat(targets).extracting(GroupTarget::cap).containsOnly(60);
    }

    @Test
    void aMemberTheAssemblerHasNotSeenIsLeftOut() {
        List<GroupTarget> targets = GroupTarget.of(GROUP, published(Topologies.grouped(1, 1, 2)), 50);

        assertThat(targets).extracting(GroupTarget::player).containsExactly(FakeIds.player(1), FakeIds.player(2));
    }

    @Test
    void aMemberTheCatalogueKnowsIsWrittenUnderItsOwnCapEvenIfItsTopologyDoesNotShowItAsVisible() {
        // A room that was asleep is in the catalogue with its key and cap, though its player is not visible in the
        // topology the catalogue was built from; the link's cache now shows it in the group.
        Catalogue withAll = CatalogueBuilder.build(new CatalogueBuilder.Inputs(Topologies.grouped(1, 1, 2, 3),
            List.of(), Map.of(), FOUND, Catalogue.EMPTY, ArtIds.random(ArtRules.defaults())),
            TestSettings.volumes(3, 60, Map.of("room_3", 20)));
        RoomStates.Published published = new RoomStates.Published(withAll, Topologies.grouped(2, 1, 2));

        List<GroupTarget> targets = GroupTarget.of(GROUP, published, 50);

        assertThat(targets).extracting(GroupTarget::label, GroupTarget::cap).containsExactly(
            tuple("room_1", 60), tuple("room_2", 60), tuple("room_3", 20));
    }

    @Test
    void beforeTheAssemblerHasAnyTopologyNothingIsWritten() {
        assertThat(GroupTarget.of(GROUP, new RoomStates.Published(Catalogue.EMPTY, null), 50)).isEmpty();
    }

    @Test
    void aMemberTheAssemblerSawButGaveNoKeyIsWrittenUnderTheGlobalCap() {
        Topology seen = Topologies.grouped(1, 1, 2, 3);
        RoomStates.Published unkeyed = new RoomStates.Published(Catalogue.EMPTY, seen);

        List<GroupTarget> targets = GroupTarget.of(GROUP, unkeyed, 50);

        assertThat(targets).extracting(GroupTarget::cap).containsOnly(50);
        assertThat(targets).extracting(GroupTarget::room).containsOnlyNulls();
    }
}
