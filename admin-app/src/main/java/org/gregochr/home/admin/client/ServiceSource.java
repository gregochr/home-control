package org.gregochr.home.admin.client;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;

/** What the pages read their data through: the port the view layer sees, so page tests use a stub. */
public interface ServiceSource {

    /**
     * Reads what the Devices page shows, from every service, in parallel. It never throws for a service that fails.
     *
     * @return one read per source
     */
    DevicesReads devices();

    /**
     * Reads what the Commands page shows, from every service, in parallel. It never throws for a service that fails.
     *
     * @param query what the page was asked for, already checked
     * @return one read per source
     */
    CommandsReads commands(CommandsQuery query);
}
