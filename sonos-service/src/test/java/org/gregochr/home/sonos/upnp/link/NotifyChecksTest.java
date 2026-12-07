package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.link.NotifyChecks.Decision;
import org.gregochr.home.sonos.upnp.link.NotifyChecks.Request;
import org.junit.jupiter.api.Test;

/** Every NOTIFY check, in order, on synthetic addresses and no socket. */
class NotifyChecksTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";
    private static final String SID = "uuid:FAKE-SID-1";
    private static final String HOST = "192.0.2.1:3400";
    private static final InetAddress PLAYER = Ip.doc(10);
    private static final InetAddress OTHER_PLAYER = Ip.doc(11);
    private static final LinkKey KEY = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private static final TokenInfo ACTIVE = new TokenInfo(KEY, new InetSocketAddress(PLAYER, 1400), SID);
    private static final TokenInfo PENDING = new TokenInfo(KEY, new InetSocketAddress(PLAYER, 1400), null);
    private static final long MAX = 1000;

    private static Map<String, String> good() {
        Map<String, String> headers = new HashMap<>();
        headers.put("host", HOST);
        headers.put("nt", "upnp:event");
        headers.put("nts", "upnp:propchange");
        headers.put("sid", SID);
        headers.put("seq", "7");
        headers.put("content-length", "100");
        return headers;
    }

    private static Decision check(String method, String path, Map<String, String> headers, InetAddress remote,
                                  Optional<String> host, Function<String, Optional<TokenInfo>> tokens) {
        return NotifyChecks.check(new Request(method, path, headers, remote), host,
            List.of(PLAYER, OTHER_PLAYER), tokens, MAX);
    }

    private static Decision checkGood(Map<String, String> headers) {
        return check("NOTIFY", "/notify/" + TOKEN, headers, PLAYER, Optional.of(HOST), t -> Optional.of(ACTIVE));
    }

    @Test
    void aGoodNotifyIsAcceptedWithItsSubscriptionSidAndSeq() {
        Decision decision = checkGood(good());
        assertThat(decision.accepted()).isTrue();
        assertThat(decision.status()).isEqualTo(200);
        assertThat(decision.token()).isEqualTo(TOKEN);
        assertThat(decision.verified()).isEqualTo(ACTIVE);
        assertThat(decision.sid()).isEqualTo(SID);
        assertThat(decision.seq()).isEqualTo(7);
    }

    @Test
    void aNotifyWithNoContentLengthIsAcceptedAndOneAtTheCapToo() {
        Map<String, String> headers = good();
        headers.remove("content-length");
        assertThat(checkGood(headers).accepted()).isTrue();
        headers.put("content-length", "1000");
        assertThat(checkGood(headers).accepted()).isTrue();
    }

    @Test
    void theMaximumSeqIsAcceptedAndOneMoreIsNot() {
        Map<String, String> headers = good();
        headers.put("seq", "4294967295");
        assertThat(checkGood(headers).seq()).isEqualTo(4_294_967_295L);
        headers.put("seq", "4294967296");
        assertThat(checkGood(headers).status()).isEqualTo(400);
        headers.put("seq", "0");
        assertThat(checkGood(headers).accepted()).isTrue();
    }

    @Test
    void anyMethodButNotifyIs405WithNoToken() {
        Decision decision = check("GET", "/notify/" + TOKEN, good(), PLAYER, Optional.of(HOST),
            t -> Optional.of(ACTIVE));
        assertThat(decision.status()).isEqualTo(405);
        assertThat(decision.token()).isNull();
        assertThat(decision.verified()).isNull();
        assertThat(decision.accepted()).isFalse();
    }

    @Test
    void aPathThatIsNotNotifyAndAWellFormedTokenIs404() {
        for (String path : new String[] {"/other/" + TOKEN, "/notify/", "/notify/" + TOKEN.substring(1),
            "/notify/" + TOKEN + "0", "/notify/" + TOKEN.toUpperCase(java.util.Locale.ROOT), "/notify/xyz"}) {
            Decision decision = check("NOTIFY", path, good(), PLAYER, Optional.of(HOST), t -> Optional.of(ACTIVE));
            assertThat(decision.status()).as(path).isEqualTo(404);
            assertThat(decision.token()).isNull();
        }
    }

    @Test
    void theMethodIsCheckedBeforeThePath() {
        assertThat(check("POST", "/nope", good(), PLAYER, Optional.of(HOST), t -> Optional.of(ACTIVE)).status())
            .isEqualTo(405);
    }

    @Test
    void thePathIsCheckedBeforeTheHost() {
        assertThat(check("NOTIFY", "/nope", Map.of(), OTHER_PLAYER, Optional.empty(), t -> Optional.empty()).status())
            .isEqualTo(404);
    }

    @Test
    void whileEventingIsOffEveryRequestIs403() {
        Decision decision = check("NOTIFY", "/notify/" + TOKEN, good(), PLAYER, Optional.empty(),
            t -> Optional.of(ACTIVE));
        assertThat(decision.status()).isEqualTo(403);
        assertThat(decision.token()).isEqualTo(TOKEN);
        assertThat(decision.verified()).isNull();
    }

    @Test
    void aHostThatIsNotExactlyTheAdvertiseAddressAndPortIs403() {
        for (String host : new String[] {"192.0.2.1:3401", "192.0.2.2:3400", "192.0.2.1", "speaker.invalid:3400",
            "192.0.2.1:3400 "}) {
            Map<String, String> headers = good();
            headers.put("host", host);
            assertThat(checkGood(headers).status()).as(host).isEqualTo(403);
        }
        Map<String, String> headers = good();
        headers.remove("host");
        assertThat(checkGood(headers).status()).isEqualTo(403);
    }

    @Test
    void aRemoteThatIsNotAKnownPlayerIs403() {
        Decision decision = check("NOTIFY", "/notify/" + TOKEN, good(), Ip.doc(99), Optional.of(HOST),
            t -> Optional.of(ACTIVE));
        assertThat(decision.status()).isEqualTo(403);
        assertThat(decision.verified()).isNull();
    }

    @Test
    void theHostAndRemoteAreCheckedBeforeTheHeaders() {
        Map<String, String> headers = good();
        headers.put("host", "wrong");
        headers.remove("seq");
        assertThat(checkGood(headers).status()).isEqualTo(403);
    }

    @Test
    void aMissingOrBadSeqNtOrNtsIs400WithTheToken() {
        for (String name : new String[] {"seq", "nt", "nts"}) {
            Map<String, String> headers = good();
            headers.remove(name);
            Decision decision = checkGood(headers);
            assertThat(decision.status()).as(name).isEqualTo(400);
            assertThat(decision.token()).isEqualTo(TOKEN);
            assertThat(decision.verified()).isNull();
        }
        for (String seq : new String[] {"abc", "-1", "1.5", "12345678901", ""}) {
            Map<String, String> headers = good();
            headers.put("seq", seq);
            assertThat(checkGood(headers).status()).as(seq).isEqualTo(400);
        }
        Map<String, String> wrongNt = good();
        wrongNt.put("nt", "upnp:other");
        assertThat(checkGood(wrongNt).status()).isEqualTo(400);
        Map<String, String> wrongNts = good();
        wrongNts.put("nts", "ssdp:alive");
        assertThat(checkGood(wrongNts).status()).isEqualTo(400);
    }

    @Test
    void theHeadersAreCheckedBeforeTheToken() {
        Map<String, String> headers = good();
        headers.remove("seq");
        Decision decision = check("NOTIFY", "/notify/" + TOKEN, headers, PLAYER, Optional.of(HOST),
            t -> Optional.empty());
        assertThat(decision.status()).isEqualTo(400);
    }

    @Test
    void anUnknownTokenIs412() {
        Decision decision = check("NOTIFY", "/notify/" + TOKEN, good(), PLAYER, Optional.of(HOST),
            t -> Optional.empty());
        assertThat(decision.status()).isEqualTo(412);
        assertThat(decision.verified()).isNull();
    }

    @Test
    void aMissingOrWrongSidIs412() {
        Map<String, String> headers = good();
        headers.remove("sid");
        assertThat(checkGood(headers).status()).isEqualTo(412);
        headers.put("sid", "uuid:FAKE-SID-2");
        assertThat(checkGood(headers).status()).isEqualTo(412);
    }

    @Test
    void whileTheSubscribeIsInFlightAnySidIsAcceptedButAMissingOneIsNot() {
        Map<String, String> headers = good();
        headers.put("sid", "uuid:FAKE-SID-2");
        Decision pending = check("NOTIFY", "/notify/" + TOKEN, headers, PLAYER, Optional.of(HOST),
            t -> Optional.of(PENDING));
        assertThat(pending.accepted()).isTrue();
        assertThat(pending.sid()).isEqualTo("uuid:FAKE-SID-2");
        headers.remove("sid");
        assertThat(check("NOTIFY", "/notify/" + TOKEN, headers, PLAYER, Optional.of(HOST),
            t -> Optional.of(PENDING)).status()).isEqualTo(412);
    }

    @Test
    void aKnownPlayerThatIsNotThisSubscriptionsPlayerIs403() {
        Decision decision = check("NOTIFY", "/notify/" + TOKEN, good(), OTHER_PLAYER, Optional.of(HOST),
            t -> Optional.of(ACTIVE));
        assertThat(decision.status()).isEqualTo(403);
        assertThat(decision.verified()).isNull();
    }

    @Test
    void theTokenAndSidAreCheckedBeforeThePlayerOfTheSubscription() {
        Map<String, String> headers = good();
        headers.put("sid", "uuid:FAKE-SID-2");
        Decision decision = check("NOTIFY", "/notify/" + TOKEN, headers, OTHER_PLAYER, Optional.of(HOST),
            t -> Optional.of(ACTIVE));
        assertThat(decision.status()).isEqualTo(412);
    }

    @Test
    void aContentLengthThatIsNotANumberIs400WithTheVerifiedSubscription() {
        for (String length : new String[] {"abc", "-5", "1e3", "", "99999999999"}) {
            Map<String, String> headers = good();
            headers.put("content-length", length);
            Decision decision = checkGood(headers);
            assertThat(decision.status()).as(length).isEqualTo(400);
            assertThat(decision.verified()).isEqualTo(ACTIVE);
        }
    }

    @Test
    void aContentLengthOverTheCapIs413WithTheVerifiedSubscription() {
        Map<String, String> headers = good();
        headers.put("content-length", "1001");
        Decision decision = checkGood(headers);
        assertThat(decision.status()).isEqualTo(413);
        assertThat(decision.verified()).isEqualTo(ACTIVE);
        assertThat(decision.accepted()).isFalse();
    }

    @Test
    void requestsCopyTheirHeadersAndLookThemUp() {
        Map<String, String> headers = new HashMap<>(Map.of("host", "x"));
        Request request = new Request("NOTIFY", "/", headers, PLAYER);
        headers.put("late", "y");
        assertThat(request.header("host")).isEqualTo("x");
        assertThat(request.header("late")).isNull();
    }

    @Test
    void whileARenewalIsInFlightTheOldSidAndAnotherAreBothAcceptedButAMissingOneIsNot() {
        TokenInfo renewing = new TokenInfo(KEY, new InetSocketAddress(PLAYER, 1400), SID, true);
        for (String sid : new String[] {SID, "uuid:FAKE-SID-2"}) {
            Map<String, String> headers = good();
            headers.put("sid", sid);
            Decision decision = check("NOTIFY", "/notify/" + TOKEN, headers, PLAYER, Optional.of(HOST),
                token -> Optional.of(renewing));
            assertThat(decision.accepted()).isTrue();
            assertThat(decision.sid()).isEqualTo(sid);
        }
        Map<String, String> noSid = good();
        noSid.remove("sid");
        assertThat(check("NOTIFY", "/notify/" + TOKEN, noSid, PLAYER, Optional.of(HOST),
            token -> Optional.of(renewing)).status()).isEqualTo(412);
    }
}
