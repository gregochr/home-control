/**
 * The Spring listeners that run {@link org.gregochr.home.platform.core.bind.BindCheck} at startup. They are opt-in: no
 * auto-configuration and no {@code spring.factories} of the starter names them, so a service that listens on the LAN
 * is not affected. An app that must stay on this machine asks for both, as admin-app does:
 *
 * <ul>
 *   <li>{@link org.gregochr.home.platform.web.bind.BindCheckListener}, named in the app's own
 *       {@code META-INF/spring.factories}, checks what is configured before the context exists;
 *   <li>{@link org.gregochr.home.platform.web.bind.BoundAddressListener}, declared as a bean, checks what the web
 *       server actually bound.
 * </ul>
 */
package org.gregochr.home.platform.web.bind;
