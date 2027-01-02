package org.gregochr.home.hue.state.model;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Random;

import org.gregochr.home.hue.bridge.BridgeStatusListener;
import org.gregochr.home.hue.bridge.ModelHueSeams;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.command.DeviceReports;

/** The real service of one life, wired to the run's fakes and watched as it tells and publishes. */
final class HueService {

    private static final String BRIDGE_ID = "0000000000000000";

    private HueService() {
    }

    static ModelHueSeams over(HueRun run, Life life, long seed) {
        CatalogueService catalogue = new CatalogueService(Pins.NONE, proxy(DeviceReports.class, (method, args) -> {
            if (method.getName().equals("report")) {
                Object before = life.reported.put(args[0].toString(), args[1]);
                run.published(args[0].toString(), (Record) before, (Record) args[1]);
            }
        }));
        catalogue.start();
        life.catalogue = catalogue;
        BridgeStatusListener listener = proxy(BridgeStatusListener.class, (method, args) -> {
            // a loss is taken in once the listener has returned from being told of those counted when it was called
            long counted = method.getName().equals("streamLost") ? life.seams.losses() : 0;
            method.invoke(catalogue, args);
            life.takenIn = Math.max(life.takenIn, counted);
            String name = method.getName();
            if (name.equals("lossesCountedBy")) {
                // wiring, made while the service is built: nothing is told and nothing can fall in
                return;
            }
            boolean flag = args != null && args[0] instanceof Boolean;
            run.told(name, flag ? " " + args[0] : "");
        });
        return new ModelHueSeams(new HueNet(run.bridge), listener, run.clock, run, run, new Random(seed ^ 77),
            seed % 7 == 3 ? 2 : 1000, BRIDGE_ID);
    }

    private interface Call {
        void made(Method method, Object[] args) throws ReflectiveOperationException;
    }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "model's " + type.getSimpleName();
                };
            }
            try {
                call.made(method, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            return null;
        }));
    }
}
