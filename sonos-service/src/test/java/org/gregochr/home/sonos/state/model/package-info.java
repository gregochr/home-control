/**
 * The reference model of ADR-0045 for sonos-service: the stories in the build, and random runs on demand (the
 * command is in {@code SonosUnknownModelTest}).
 *
 * <p>What the model does not hold, so that a green run is not read as more than it is:
 *
 * <ul>
 * <li>A full read kept though a newer event was applied while it ran: a player's lane holds its events during its
 * own full read, so the runs hardly reach it. Held by {@code FullReadsTest}
 * {@code aReadIsDiscardedIfANewerEventWasAppliedWhileItRan}.</li>
 * <li>An older event applied over a read that made up for a later loss ({@code EventProcessor}): it needs a loss
 * between the event's arrival and its application. Held by {@code EventArrivedBeforeALossTest}
 * {@code anOldEventAppliedAfterAReadRestoredTheSourceIsALossAndIsReadAfreshAtOnce}.</li>
 * <li>The runs never play a favourite, group or ungroup by command, or relay a stream.</li>
 * </ul>
 */
package org.gregochr.home.sonos.state.model;
