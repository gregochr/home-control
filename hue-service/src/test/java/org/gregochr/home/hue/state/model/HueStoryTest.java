package org.gregochr.home.hue.state.model;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Timeout;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.gregochr.home.hue.bridge.LogCapture;
import org.slf4j.LoggerFactory;

/**
 * The two windows the random runs do not judge: what is published for a moment while a reconciliation is half done,
 * and what is shown of a read whose catch-up is refused.
 */
// a real thread that waits for a lock no one will give up must fail the run, not hang it
@Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class HueStoryTest {

    /** Against another head's classes, without the build. */
    public static void main(String[] args) {
        HueStoryTest stories = new HueStoryTest();
        for (Runnable story : List.<Runnable>of(stories::aCorrectionIsNotToldAsKnownWhileTheReadThatFoundItGoesOn,
                stories::aReadWhoseCatchUpIsRefusedIsStillShown,
                stories::aReportMadeBeforeACountedLossIsToldStandsByNothing,
                stories::aStaleTimerThatLosesTheRaceSaysNothingOfAHealthyStream,
                stories::offlineIsToldAfterTheLossOfTheStream)) {
            try {
                story.run();
                System.out.println("STORY green");
            } catch (AssertionError e) {
                System.out.println("STORY red: " + e.getMessage().replace('\n', ' '));
            }
        }
        System.exit(0);
    }

    /** Stands a topology read makes before its sixth request: by then the grouped lights are merged. */
    private static final int GROUPS_MERGED = 11;

    /** A run that left our loggers cut off from the root would let "no secret was logged" pass unchecked. */
    @Test
    void afterARunALogCaptureSeesOurLines() {
        HueRun.play(1, List.of(), false, false);
        try (LogCapture log = LogCapture.ofRoot()) {
            LoggerFactory.getLogger("org.gregochr.home.hue.after").info("a line of ours");
            assertThat(log.everything()).anyMatch(line -> line.startsWith("a line of ours"));
        }
    }

    /**
     * A stale-stream timer that is already firing when the catch-up cancels it runs once the catch-up gives up its
     * lock, and says nothing of the stream.
     */
    @Test
    void aStaleTimerThatLosesTheRaceSaysNothingOfAHealthyStream() {
        AtomicReference<Runnable> firing = new AtomicReference<>();
        AtomicBoolean ran = new AtomicBoolean();
        Map<String, String> said = new LinkedHashMap<>();
        HueStory.tell(run -> {
            run.turn(() -> {
                run.at(where -> {
                    if (where.equals("cancelling a timer") && run.stale(run.cancelling())) {
                        firing.set(run.cancelling().task);
                    } else if (where.equals("told caughtUp") && firing.get() != null
                            && ran.compareAndSet(false, true)) {
                        firing.get().run();
                    }
                });
                run.dropStream();
            });
            // the wait before the next attempt takes a turn; what the timer said is delivered after its callback
            run.turn(() -> {
            });
            run.turn(() -> {
            });
            run.turn(() -> said.putAll(run.said("on")));
        });

        assertThat(ran).as("the timer ran once the catch-up was done").isTrue();
        assertThat(said.values()).isNotEmpty().noneMatch(value -> value.endsWith("unknown"));
    }

    /** Nothing is stood by once the bridge has been said to be offline: the loss of the stream is told first. */
    @Test
    void offlineIsToldAfterTheLossOfTheStream() {
        AtomicBoolean offline = new AtomicBoolean();
        Map<String, String> said = new LinkedHashMap<>();
        HueStory.tell(run -> {
            run.turn(() -> {
                run.at(where -> {
                    if (where.equals("told online") && run.last().endsWith("online false")
                            && offline.compareAndSet(false, true)) {
                        said.putAll(run.said("on"));
                    }
                });
                run.refuse();
            });
            for (int turn = 0; turn < 40; turn++) {
                run.turn(() -> {
                    run.runDue();
                    run.onward(100);
                });
            }
        });

        assertThat(offline).as("the bridge was said to be offline").isTrue();
        assertThat(said.values()).isNotEmpty().allMatch(value -> value.endsWith("unknown"));
    }

    @Test
    void aCorrectionIsNotToldAsKnownWhileTheReadThatFoundItGoesOn() {
        Map<String, String> before = new LinkedHashMap<>();
        Map<String, String> after = new LinkedHashMap<>();
        HueStory.tell(run -> {
            run.turn(() -> {
                before.putAll(run.said("on"));
                run.quietly(1);
                run.startTopologyRead();
                run.onward(GROUPS_MERGED);
                // another group's news, which the loop applies and publishes before the read goes on
                run.toldOf(7);
            });
            run.turn(() -> {
                after.putAll(run.said("on"));
                run.onward(100);
            });
        });

        assertThat(after).isNotEmpty();
        after.forEach((resource, said) -> {
            if (!said.endsWith("unknown")) {
                assertThat(said).as(resource).isEqualTo(before.get(resource));
            }
        });
    }

    @Test
    void aReadWhoseCatchUpIsRefusedIsStillShown() {
        Map<String, String> corrected = new LinkedHashMap<>();
        Map<String, String> shown = new LinkedHashMap<>();
        AtomicBoolean reading = new AtomicBoolean();
        AtomicBoolean published = new AtomicBoolean();
        AtomicBoolean stood = new AtomicBoolean();
        HueStory.tell(run -> {
            run.turn(() -> {
                run.at(where -> {
                    if (run.besideTheLoop()) {
                        // the forced reconnect says the stream lost, after its merges were published: it stands there,
                        // the connection ended and the reconnect not yet asked for
                        published.compareAndSet(false, where.equals("told cacheChanged"));
                        if (published.get() && where.equals("told streamLost") && stood.compareAndSet(false, true)) {
                            run.standHere();
                        }
                    } else if (where.equals("sent /clip/v2/resource") && reading.compareAndSet(false, true)) {
                        run.quietly(1);
                        run.startTopologyRead();
                        for (int turn = 0; turn < 1_000 && !stood.get(); turn++) {
                            run.onward(1);
                        }
                        corrected.putAll(run.said("on"));
                        // the bridge changes once more, so the full read holds what the topology read did not
                        run.quietly(2);
                    }
                });
                run.dropStream();
            });
            // the loop's next wait after the read stood: its catch-up was refused and it has not connected again
            Runnable[] wait = new Runnable[1];
            wait[0] = () -> {
                if (stood.get()) {
                    run.onward(100);
                    shown.putAll(run.said("on"));
                } else {
                    run.turn(wait[0]);
                }
            };
            run.turn(wait[0]);
        });

        assertThat(shown).isNotEmpty();
        assertThat(values(shown)).isNotEqualTo(values(corrected));
    }

    /** Known fault (j)'s shape for the stream. Red on 64199f9b: a command's report stands by the lights. */
    @Test
    void aReportMadeBeforeACountedLossIsToldStandsByNothing() {
        Map<String, String> before = new LinkedHashMap<>();
        Map<String, String> told = new LinkedHashMap<>();
        HueStory.tell(run -> {
            run.turn(() -> before.putAll(run.said("on")));
            run.turn(() -> {
                run.publishBetweenCountAndTelling();
                told.putAll(run.said("on"));
            });
        });

        assertThat(before.values()).isNotEmpty().noneMatch(said -> said.endsWith("unknown"));
        assertThat(told.values()).isNotEmpty().allMatch(said -> said.endsWith("unknown"));
    }

    private static List<String> values(Map<String, String> said) {
        return said.values().stream().map(value -> value.replace(" unknown", "")).toList();
    }
}
