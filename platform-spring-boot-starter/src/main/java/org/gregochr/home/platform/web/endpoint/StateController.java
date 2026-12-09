package org.gregochr.home.platform.web.endpoint;

import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/state}: every resource's state, in the shape a {@code state} event carries. */
@RestController
public class StateController {

    private final StateStore store;
    private final String service;

    /**
     * The body of {@code GET /v1/state}.
     *
     * @param service the service's name
     * @param resources each resource's path and state
     */
    public record StateBody(String service, Map<String, EventCodec.StateWire> resources) {
    }

    /**
     * Creates the controller.
     *
     * @param store the service's state store
     * @param descriptor names the service
     */
    public StateController(StateStore store, ServiceDescriptor descriptor) {
        this.store = store;
        this.service = descriptor.service().value();
    }

    /**
     * Returns every resource's state.
     *
     * @return {@code {"service":"hue","resources":{"rooms/lounge":<state>,...}}}
     */
    @GetMapping("/v1/state")
    public StateBody state() {
        Map<String, EventCodec.StateWire> resources = new LinkedHashMap<>();
        store.snapshot().forEach((path, state) -> resources.put(path, EventCodec.StateWire.of(state)));
        return new StateBody(service, resources);
    }
}
