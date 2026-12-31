package org.gregochr.home.hue.state.model;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLHandshakeException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The fake bridge: what it holds, how it is doing, and what it answers. */
final class HueBridge implements HueNet.Server {

    enum Mode { OK, REFUSED, SILENT, BOOTING, KEY, TLS, RESET, ERROR, WRONG_ID }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FULL = "/clip/v2/resource";
    private static final String INTERNAL = "{\"errors\":[{\"description\":\"internal\"}]}";

    private final HueRun run;
    private final ArrayNode resources;
    private Mode mode = Mode.OK;
    private int failReads;
    private boolean slowRead;
    private int streams;

    HueBridge(HueRun run) {
        this.run = run;
        try (var in = HueBridge.class.getResourceAsStream("/hue/fixtures/resources.json")) {
            this.resources = (ArrayNode) JSON.readTree(in).get("data");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Has what that bridge has. */
    void take(HueBridge other) {
        resources.removeAll();
        other.resources.forEach(r -> resources.add(r.deepCopy()));
    }

    boolean healthy() {
        return mode == Mode.OK && failReads == 0 && !slowRead;
    }

    Mode mode() {
        return mode;
    }

    void mode(Mode next) {
        mode = next;
    }

    void failReads(int count) {
        failReads = count;
    }

    void slowNextRead() {
        slowRead = true;
    }

    void heal() {
        if (!healthy()) {
            run.oracle.healthyFrom(run.now());
        }
        mode = Mode.OK;
        failReads = 0;
        slowRead = false;
    }

    /** The bridge ends the stream: the bound on recovering starts again. */
    void endStream(HueNet.Stream stream, IOException failure) {
        if (stream.open()) {
            run.oracle.healthyFrom(run.now());
            run.life.attemptEnded = true;
            stream.end(failure);
        }
    }

    /** A light group changes; with {@code told}, the open stream says so. */
    void change(int value, boolean told) {
        if (!told) {
            changeQuietly(value);
        }
        List<ObjectNode> groups = ofType("grouped_light");
        ObjectNode group = groups.get(value % groups.size());
        ObjectNode patch = JSON.createObjectNode();
        patch.put("id", group.get("id").asString());
        patch.put("type", "grouped_light");
        if (value / 5 % 2 == 0) {
            ObjectNode on = JSON.createObjectNode().put("on", !group.get("on").get("on").asBoolean());
            group.set("on", on);
            patch.set("on", on);
        } else {
            ObjectNode dimming = JSON.createObjectNode().put("brightness", (double) (value % 100));
            group.set("dimming", dimming);
            patch.set("dimming", dimming);
        }
        HueNet.Stream stream = run.life.stream;
        // an open stream is one connection: it loses no change while it lasts, whatever becomes of the requests
        if (told && stream != null && stream.open()) {
            ObjectNode update = JSON.createObjectNode().put("creationtime", "2026-12-05T10:00:00Z")
                .put("id", "00000000-0000-4000-8000-000000000400").put("type", "update");
            update.putArray("data").add(patch);
            run.oracle.toldOnStream();
            stream.push("[" + update + "]");
        }
    }

    /** Differences of more than one type, that only a reconciliation can find. */
    private void changeQuietly(int value) {
        List<ObjectNode> scenes = ofType("scene").stream().filter(scene -> scene.has("status")).toList();
        if (value % 2 == 0) {
            ObjectNode scene = scenes.get(value / 2 % scenes.size());
            boolean active = !scene.get("status").get("active").asString().equals("inactive");
            scene.set("status", JSON.createObjectNode().put("active", active ? "inactive" : "static"));
        }
    }

    private List<ObjectNode> ofType(String type) {
        List<ObjectNode> found = new ArrayList<>();
        resources.forEach(r -> {
            if (r.get("type").asString().equals(type)) {
                found.add((ObjectNode) r);
            }
        });
        return found;
    }

    @Override
    public HueNet.Answer request(HttpRequest request) {
        standBeside();
        Life asked = run.life;
        String path = request.uri().getPath();
        boolean full = path.equals(FULL);
        int connection = asked.stream == null ? 0 : asked.stream.number;
        run.hook("sent " + path);
        Mode answered = mode;
        boolean failed = full && takeFailure();
        ArrayNode data = read(path, answered);
        if (full) {
            delay();
        }
        standBeside();
        run.hook("answered " + path);
        run.log("request " + path + " -> " + answered + (failed ? " failed" : ""));
        boolean stream = path.startsWith("/eventstream");
        if (Side.ON.get() == null && (full || stream && (answered != Mode.OK || failed))) {
            asked.attemptEnded = true;
        }
        if (answered != Mode.OK) {
            run.oracle.healthyFrom(run.now());
        }
        return respond(asked, path, answered, failed, connection, data);
    }

    private HueNet.Answer respond(Life asked, String path, Mode answered, boolean failed, int connection,
            ArrayNode data) {
        HueNet.Answer refusal = refusal(asked, answered);
        if (refusal != null) {
            return refusal;
        }
        if (failed) {
            run.oracle.healthyFrom(run.now());
            return new HueNet.Answer(500, INTERNAL);
        }
        asked.keyAnswered = true;
        if (path.startsWith("/eventstream")) {
            return new HueNet.Answer(200, "");
        }
        if (path.equals(FULL) && answered == Mode.OK) {
            fullReadAnswered(asked, connection);
        }
        return served(data);
    }

    private static void standBeside() {
        Side side = Side.ON.get();
        if (side != null) {
            side.stand();
        }
    }

    private boolean takeFailure() {
        if (mode != Mode.OK || failReads == 0) {
            return false;
        }
        failReads--;
        return true;
    }

    private void delay() {
        if (slowRead) {
            slowRead = false;
            run.advance(4 * HueRun.SECOND);
        }
    }

    private static HueNet.Answer served(ArrayNode data) {
        ObjectNode body = JSON.createObjectNode();
        body.putArray("errors");
        body.set("data", data);
        return new HueNet.Answer(200, body.toString());
    }

    private ArrayNode read(String path, Mode answered) {
        ArrayNode data = JSON.createArrayNode();
        boolean full = path.equals(FULL);
        String type = path.substring(path.lastIndexOf('/') + 1);
        resources.forEach(r -> {
            if (full || r.get("type").asString().equals(type)) {
                JsonNode copy = r.deepCopy();
                if (answered == Mode.WRONG_ID && r.get("type").asString().equals("bridge")) {
                    ((ObjectNode) copy).put("bridge_id", "1111111111111111");
                }
                data.add(copy);
            }
        });
        return data;
    }

    private void fullReadAnswered(Life asked, int connection) {
        if (asked.stream != null && asked.stream.number == connection && asked.stream.open()) {
            asked.readOn = connection;
            asked.everRead = true;
            run.oracle.fullyRead();
        }
    }

    /** The failure thrown or the status returned in this mode, or null where the call is served. */
    private static HueNet.Answer refusal(Life asked, Mode answered) {
        switch (answered) {
            case REFUSED -> throw fail(new ConnectException("Connection refused"));
            case SILENT -> throw fail(new HttpTimeoutException("request timed out"));
            case TLS -> {
                asked.tlsAnswered = true;
                throw fail(new SSLHandshakeException("certificate"));
            }
            case RESET -> throw fail(new IOException("Connection reset"));
            default -> asked.tlsAnswered = true;
        }
        return status(asked, answered);
    }

    private static HueNet.Answer status(Life asked, Mode answered) {
        if (answered == Mode.BOOTING) {
            return new HueNet.Answer(503, "");
        }
        // ADR-0045: "a call has succeeded or been answered 401 or 403"; an error of the bridge's own is neither
        asked.keyAnswered |= answered == Mode.KEY;
        return switch (answered) {
            case KEY -> new HueNet.Answer(401, "{\"errors\":[{\"description\":\"unauthorized\"}]}");
            case ERROR -> new HueNet.Answer(500, INTERNAL);
            default -> null;
        };
    }

    private static HueNet.Failure fail(IOException cause) {
        return new HueNet.Failure(cause);
    }

    @Override
    public HueNet.Stream stream() {
        run.life.stream = new HueNet.Stream(++streams);
        return run.life.stream;
    }
}
