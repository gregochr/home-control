/**
 * Follows a service's server-sent event stream for any client: connect, resume, order, back off, pause, and hand
 * each event to a {@link org.gregochr.home.platform.client.follow.StreamHandler}. It depends on
 * {@code platform-core} and no other module or package of the project.
 */
package org.gregochr.home.platform.client.follow;
