package org.gregochr.home.sonos.upnp;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Shuffle;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** A fake speaker that takes a play of an item, and the reading of what it was sent. */
abstract class ItemShuffleTestBase {

    static final PlayerId PLAYER = CallsHarness.PLAYER;
    static final String PLAYLIST = "pl.00000000000000000000000000000000";
    static final int FIRST = 7;
    static final String GET = "GetTransportSettings";
    static final String SET = "SetPlayMode";

    CallsHarness harness;
    FakeSpeaker speaker;
    final List<Integer> bounds = new ArrayList<>();

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
        speaker.answer(SET, SoapAnswers.response(SET, "AVTransport", ""));
        speaker.answer("RemoveTrackRangeFromQueue",
            SoapAnswers.response("RemoveTrackRangeFromQueue", "AVTransport", ""));
        added(3);
        mode("NORMAL");
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    void added(int count) {
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>" + FIRST + "</FirstTrackNumberEnqueued><NumTracksAdded>" + count
                + "</NumTracksAdded>"));
    }

    void mode(String name) {
        speaker.answer(GET, SoapAnswers.response(GET, "AVTransport",
            "<PlayMode>" + name + "</PlayMode><RecQualityMode>NOT_IMPLEMENTED</RecQualityMode>"));
    }

    static ItemTarget playlist(Shuffle shuffle) {
        return new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, PLAYLIST),
            "Dinner", shuffle);
    }

    /** A chooser that always picks the given place among the added tracks, and notes what it chose from. */
    IntUnaryOperator picking(int place) {
        return bound -> {
            bounds.add(bound);
            return place;
        };
    }

    CallResult<Void> play(Shuffle shuffle, int place) {
        return play(shuffle, place, Deadlines.fixed(harness.later()));
    }

    CallResult<Void> play(Shuffle shuffle, int place, Deadlines deadlines) {
        ItemPlays plays = new ItemPlays(harness.calls(), new ItemQueueCalls(harness.calls()), picking(place));
        return plays.play(PLAYER, playlist(shuffle), Deadlines.fixed(harness.later()), deadlines);
    }

    List<String> actions() {
        return speaker.requests().stream().map(request -> {
            String header = request.soapAction();
            return header.substring(header.lastIndexOf('#') + 1, header.lastIndexOf('"'));
        }).toList();
    }

    String argument(String action, String name) {
        String body = speaker.requests().get(actions().indexOf(action)).body();
        return body.substring(body.indexOf("<" + name + ">") + name.length() + 2, body.indexOf("</" + name + ">"));
    }
}
