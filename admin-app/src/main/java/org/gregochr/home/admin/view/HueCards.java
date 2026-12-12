package org.gregochr.home.admin.view;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.HueGroup;

/** Builds the Hue group cards: every display rule of a group lives here. */
final class HueCards {

    private static final String ARROW = " → ";

    private HueCards() {
    }

    static HueCard card(HueGroup group, Catalogue names) {
        String name = names.nameOf(group.kind(), group.key());
        Tone tone = tone(group);
        String scene = group.activeScene() == null ? "" : names.nameOf("scenes", group.activeScene());
        String activity = Activity.of(group.pendingCommandId(), group.desiredPresent());
        String kind = "zones".equals(group.kind()) ? "zone" : "room";
        return new HueCard(name, Letters.of(name), kind, "/v1/" + group.kind() + "/" + group.key(),
            pillText(group), tone.css(), onText(group), group.brightness() != null,
            Percent.meter(group.brightness() == null ? 0 : group.brightness()), brightnessText(group),
            group.activeScene() != null, scene, !activity.isEmpty(), activity);
    }

    /**
     * Says whether a group counts as on.
     *
     * @param group the group
     * @return true when it is not gone and reports on
     */
    static boolean on(HueGroup group) {
        return !group.gone() && Boolean.TRUE.equals(group.on());
    }

    private static String pillText(HueGroup group) {
        if (group.gone()) {
            return "Gone";
        }
        if (Boolean.FALSE.equals(group.online())) {
            return "Offline";
        }
        return Boolean.TRUE.equals(group.online()) ? "Online" : "Unknown";
    }

    private static Tone tone(HueGroup group) {
        if (group.gone() || Boolean.FALSE.equals(group.online())) {
            return Tone.BAD;
        }
        return Boolean.TRUE.equals(group.online()) ? Tone.GOOD : Tone.WARN;
    }

    private static String onText(HueGroup group) {
        if (group.on() == null) {
            return "Unknown";
        }
        return group.on() ? "On" : "Off";
    }

    private static String brightnessText(HueGroup group) {
        if (group.brightness() == null) {
            return "";
        }
        String text = Percent.text(group.brightness());
        boolean changing = group.desiredBrightness() != null
            && Percent.meter(group.desiredBrightness()) != Percent.meter(group.brightness());
        return changing ? text + ARROW + Percent.text(group.desiredBrightness()) : text;
    }
}
