package org.gregochr.home.sonos.upnp.link;

/** For reactions whose asking of the household is not what a test looks at. */
final class UnaskedHousehold {

    private UnaskedHousehold() {
    }

    static HouseholdReads of(LinkRig rig) {
        return new HouseholdReads(rig.sources, key -> false, key -> { });
    }
}
