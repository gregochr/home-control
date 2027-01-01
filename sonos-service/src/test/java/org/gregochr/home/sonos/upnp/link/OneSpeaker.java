package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.ZoneXml;

/** A healthy speaker for {@link FailingRequestTest}: what it answers, and the search that finds it. */
final class OneSpeaker {

    private OneSpeaker() {
    }

    /** A search is answered once; a wait for more passes the time it was to wait. */
    static SsdpChannel searchAnsweredOnce(ManualClock clock, InetAddress from, String reply) {
        Queue<SsdpChannel.Packet> left = new ConcurrentLinkedQueue<>(List.of(new SsdpChannel.Packet(from, reply)));
        return new SsdpChannel() {
            @Override
            public void send(byte[] datagram) {
                // nothing to send to
            }

            @Override
            public Optional<Packet> receive(Deadline deadline) {
                Packet next = left.poll();
                if (next == null) {
                    clock.advance(deadline.remaining());
                }
                return Optional.ofNullable(next);
            }

            @Override
            public void close() {
                // nothing held
            }
        };
    }

    /** The rooms and the favourites' reader, wired as the service wires them: a list read is a list heard. */
    static void listensAsTheServiceDoes(SonosLink link, Executor executor, LongSupplier ticker) {
        RoomStates states = new RoomStates(link.transport(), new RecordingReports(), TestSettings.defaults(),
            StateLock.plain());
        link.transport().addListener(states);
        link.transport().addListener(new FavouritesCache(executor, link.transport()::favourites, ticker,
            TestPatience.NETWORK, () -> states.favourites().reading(link::browsedUnderALiveSubscription,
                link::favouritesLosses, link::favouritesHeard, link::favouritesRead)));
    }

    /** The two favourites a healthy speaker lists. */
    static FakeSpeaker.Answer favourites() {
        return new FakeSpeaker.Answer(200, SoapAnswers.browse("browse/favourites-page1.xml", 2, 2));
    }

    /** Answers everything a healthy speaker does. */
    static void answers(FakeSpeaker speaker) {
        speaker.answer("GetHouseholdID", SoapAnswers.response("GetHouseholdID", "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, speaker.address().getPort()), 1));
        Map.of("GetTransportInfo", "transport-info", "GetMediaInfo", "media-info", "GetPositionInfo",
                "position-info", "GetVolume", "volume", "GetMute", "mute", "GetOutputFixed", "output-fixed")
            .forEach((action, file) -> speaker.answer(action, Fixtures.text("soap/" + file + ".xml")));
        speaker.always("Browse", favourites());
        for (EventService service : EventService.values()) {
            speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)),
                SubHarness.granted("uuid:FAKE-SID-1", 1800));
            speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(service)), new FakeSpeaker.Answer(200, ""));
        }
    }
}
