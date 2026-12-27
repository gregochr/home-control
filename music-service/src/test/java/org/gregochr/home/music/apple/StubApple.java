package org.gregochr.home.music.apple;

import java.net.URI;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.testing.TestPatience;

/** Stands in for Apple: it records what was asked and answers as the test says. Nothing here calls anyone. */
public final class StubApple implements AppleTransport {

    public final List<URI> asked = new CopyOnWriteArrayList<>();
    public final List<Duration> limits = new CopyOnWriteArrayList<>();
    /** One count down for each call that has begun. */
    public volatile CountDownLatch entered = new CountDownLatch(1);
    private volatile Function<URI, Exchange> answer = uri -> results();
    private volatile CountDownLatch hold;

    public void answer(Function<URI, Exchange> next) {
        answer = next;
    }

    public void answer(Exchange next) {
        answer = uri -> next;
    }

    /** Holds every call until {@link #letGo()}, or the caller is interrupted. */
    public void hold() {
        hold = new CountDownLatch(1);
    }

    public void letGo() {
        hold.countDown();
    }

    @Override
    public Exchange get(URI uri, Duration limit) throws InterruptedException {
        asked.add(uri);
        limits.add(limit);
        entered.countDown();
        CountDownLatch held = hold;
        if (held != null && !held.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("never let go");
        }
        return answer.apply(uri);
    }

    public static Exchange body(int status, String body) {
        return new Exchange.Answered(status, HttpHeaders.of(Map.of(), (name, value) -> true),
            body.getBytes(StandardCharsets.UTF_8));
    }

    public static Exchange results(String... results) {
        return body(200, "{\"resultCount\":" + results.length + ",\"results\":[" + String.join(",", results) + "]}");
    }

    public static String album(long id, String name, String artist) {
        return "{\"wrapperType\":\"collection\",\"collectionId\":" + id + ",\"collectionName\":\"" + name
            + "\",\"artistName\":\"" + artist + "\"}";
    }

    public static String track(long id, String name, String artist) {
        return "{\"wrapperType\":\"track\",\"kind\":\"song\",\"trackId\":" + id + ",\"collectionId\":999999,"
            + "\"trackName\":\"" + name + "\",\"artistName\":\"" + artist + "\"}";
    }
}
