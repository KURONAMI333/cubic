package com.kuronami.cubic.compat.geckolib.v1;

import com.geckolib.animation.state.ControllerState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.loading.math.MathParser;
import com.geckolib.renderer.base.GeoRenderState;
import com.google.common.reflect.TypeToken;
import com.kuronami.cubic.api.wind.WindSample;
import com.kuronami.cubic.api.wind.WorldWind;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.phys.Vec3;

/**
 * Thread-safe Molang bridge for GeckoLib 5.5.7 using {@link MathParser#setVariable} backed by
 * per-instance {@link GeoRenderState} {@link DataTicket} storage read via
 * {@link ControllerState#renderState()} (MC 26.3).
 *
 * <p>Because each rendered entity/block-entity instance supplies its own {@link GeoRenderState},
 * concurrent or multi-instance evaluation never shares mutable global state.
 */
public final class CubicMolangBridge {
    public static final String QUERY_WIND_X = "query.cubic_wind_x";
    public static final String QUERY_WIND_Y = "query.cubic_wind_y";
    public static final String QUERY_WIND_Z = "query.cubic_wind_z";
    public static final String QUERY_WIND_SPEED = "query.cubic_wind_speed";

    @SuppressWarnings("serial")
    public static final DataTicket<Map<String, Double>> MOLANG_VARS_TICKET =
            DataTicket.create("cubic_molang_vars", new TypeToken<Map<String, Double>>() {});

    private static final Set<String> REGISTERED_MAP_VARS = ConcurrentHashMap.newKeySet();
    private static final Set<String> REGISTERED_TICKET_VARS = ConcurrentHashMap.newKeySet();

    private CubicMolangBridge() {
    }

    /**
     * Binds a Molang variable (e.g. {@code "query.cubic_wind_x"}) to read per-instance values from
     * {@link #MOLANG_VARS_TICKET} on {@link ControllerState#renderState()}, defaulting to {@code 0.0}.
     */
    public static void bindVariable(String molangName) {
        bindVariable(molangName, 0.0);
    }

    /**
     * Binds a Molang variable to read per-instance values from {@link #MOLANG_VARS_TICKET} on
     * {@link ControllerState#renderState()}, returning {@code defaultValue} if unset.
     */
    public static void bindVariable(String molangName, double defaultValue) {
        String key = normalizeVariableName(molangName);
        if (REGISTERED_MAP_VARS.add(key)) {
            MathParser.setVariable(key, state -> readVariable(state, key, defaultValue));
        }
    }

    /**
     * Binds a Molang variable directly to a numeric {@link DataTicket} on {@link GeoRenderState}.
     */
    public static void bindDataTicket(
            String molangName, DataTicket<? extends Number> ticket, double defaultValue) {
        Objects.requireNonNull(ticket, "ticket");
        String key = normalizeVariableName(molangName);
        if (REGISTERED_TICKET_VARS.add(key)) {
            MathParser.setVariable(key, state -> {
                if (state == null || state.renderState() == null) {
                    return defaultValue;
                }
                Number n = state.renderState().getGeckolibData(ticket);
                return n != null && Double.isFinite(n.doubleValue()) ? n.doubleValue() : defaultValue;
            });
        }
    }

    /**
     * Stores an instance-scoped Molang variable value onto {@code renderState} and ensures the
     * corresponding {@link MathParser} variable binding is registered.
     */
    public static void setValue(GeoRenderState renderState, String molangName, double value) {
        Objects.requireNonNull(renderState, "renderState");
        String key = normalizeVariableName(molangName);
        bindVariable(key, 0.0);
        Map<String, Double> map = getOrCreateVarMap(renderState);
        map.put(key, Double.isFinite(value) ? value : 0.0);
    }

    /**
     * Stores multiple instance-scoped Molang variable values onto {@code renderState}.
     */
    public static void setValues(GeoRenderState renderState, Map<String, Double> values) {
        Objects.requireNonNull(renderState, "renderState");
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return;
        }
        Map<String, Double> map = getOrCreateVarMap(renderState);
        for (Map.Entry<String, Double> e : values.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue;
            }
            String key = normalizeVariableName(e.getKey());
            bindVariable(key, 0.0);
            double v = e.getValue();
            map.put(key, Double.isFinite(v) ? v : 0.0);
        }
    }

    /**
     * Publishes {@code wind} onto {@code renderState} under {@link #QUERY_WIND_X},
     * {@link #QUERY_WIND_Y}, {@link #QUERY_WIND_Z}, and {@link #QUERY_WIND_SPEED}.
     */
    public static void setWindValues(GeoRenderState renderState, WindSample wind) {
        Objects.requireNonNull(renderState, "renderState");
        WindSample w = wind != null ? wind : WindSample.ZERO;
        setValue(renderState, QUERY_WIND_X, w.x());
        setValue(renderState, QUERY_WIND_Y, w.y());
        setValue(renderState, QUERY_WIND_Z, w.z());
        setValue(renderState, QUERY_WIND_SPEED, w.magnitude());
    }

    /**
     * Samples {@link WorldWind} at {@code pos} and publishes the resulting wind vector onto
     * {@code renderState}.
     */
    public static void setWindValues(
            GeoRenderState renderState,
            WorldWind wind,
            Vec3 pos,
            double timeSec,
            float skyLight01,
            float rain,
            float thunder,
            int dimensionKind) {
        Objects.requireNonNull(renderState, "renderState");
        Objects.requireNonNull(wind, "wind");
        Objects.requireNonNull(pos, "pos");
        WindSample sample = wind.sample(
                pos.x, pos.y, pos.z, timeSec, skyLight01, rain, thunder, dimensionKind);
        setWindValues(renderState, sample);
    }

    /**
     * Reads a variable value from {@code state}'s {@link GeoRenderState}, returning
     * {@code defaultValue} if missing or non-finite.
     */
    public static double readVariable(
            ControllerState state, String molangName, double defaultValue) {
        if (state == null || state.renderState() == null) {
            return defaultValue;
        }
        Map<String, Double> map = state.renderState().getGeckolibData(MOLANG_VARS_TICKET);
        if (map == null) {
            return defaultValue;
        }
        Double v = map.get(normalizeVariableName(molangName));
        return v != null && Double.isFinite(v) ? v : defaultValue;
    }

    private static Map<String, Double> getOrCreateVarMap(GeoRenderState renderState) {
        Map<String, Double> map = renderState.getGeckolibData(MOLANG_VARS_TICKET);
        if (map == null) {
            map = new ConcurrentHashMap<>();
            renderState.addGeckolibData(MOLANG_VARS_TICKET, map);
        }
        return map;
    }

    static String normalizeVariableName(String name) {
        Objects.requireNonNull(name, "molangName");
        String trimmed = name.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("molangName must not be empty");
        }
        if (trimmed.startsWith("q.")) {
            return "query." + trimmed.substring(2);
        }
        return trimmed;
    }
}
