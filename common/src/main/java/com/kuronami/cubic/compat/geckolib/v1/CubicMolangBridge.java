package com.kuronami.cubic.compat.geckolib.v1;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import software.bernie.geckolib.loading.math.MathParser;

public final class CubicMolangBridge {
    public static final String WIND_X = "cubic.wind_x";
    public static final String WIND_Y = "cubic.wind_y";
    public static final String WIND_Z = "cubic.wind_z";

    private static final ThreadLocal<Deque<Map<String, Double>>> SCOPES =
            ThreadLocal.withInitial(ArrayDeque::new);
    private static final Set<String> REGISTERED = ConcurrentHashMap.newKeySet();

    private CubicMolangBridge() {
    }

    private static void register(String name) {
        if (REGISTERED.add(name)) {
            MathParser.setVariable(name, () -> lookup(name));
        }
    }

    private static double lookup(String name) {
        Map<String, Double> scope = SCOPES.get().peek();
        Double value = scope != null ? scope.get(name) : null;
        return value != null ? value : 0.0;
    }

    public static Scope openScope(Map<String, Double> values) {
        Objects.requireNonNull(values, "values");
        Map<String, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : values.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            register(entry.getKey());
            copy.put(entry.getKey(), entry.getValue());
        }
        return push(copy);
    }

    public static Scope openScope(String name, double value) {
        Objects.requireNonNull(name, "name");
        register(name);
        return push(new LinkedHashMap<>(Collections.singletonMap(name, value)));
    }

    public static Scope openWindScope(float windX, float windY, float windZ) {
        Map<String, Double> values = new LinkedHashMap<>();
        values.put(WIND_X, (double) windX);
        values.put(WIND_Y, (double) windY);
        values.put(WIND_Z, (double) windZ);
        return openScope(values);
    }

    private static Scope push(Map<String, Double> values) {
        Deque<Map<String, Double>> deque = SCOPES.get();
        deque.push(values);
        return new Scope(Thread.currentThread(), values);
    }

    public static double get(String name) {
        return lookup(name);
    }

    public static final class Scope implements AutoCloseable {
        private final Thread owner;
        private final Map<String, Double> values;
        private boolean closed;

        private Scope(Thread owner, Map<String, Double> values) {
            this.owner = owner;
            this.values = values;
        }

        public Scope set(String name, double value) {
            Objects.requireNonNull(name, "name");
            ensureOpen();
            ensureOwner();
            register(name);
            values.put(name, value);
            return this;
        }

        public double get(String name) {
            return lookup(name);
        }

        private void ensureOpen() {
            if (closed) {
                throw new IllegalStateException("Scope already closed");
            }
        }

        private void ensureOwner() {
            if (Thread.currentThread() != owner) {
                throw new IllegalStateException("Scope belongs to another thread");
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            if (Thread.currentThread() != owner) {
                throw new IllegalStateException("Scope belongs to another thread");
            }
            Deque<Map<String, Double>> deque = SCOPES.get();
            Map<String, Double> top = deque.peek();
            if (top == values) {
                deque.pop();
            } else {
                deque.remove(values);
            }
            closed = true;
            if (deque.isEmpty()) {
                SCOPES.remove();
            }
        }
    }
}
