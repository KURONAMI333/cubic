package com.kuronami.cubic.api.model;

import com.kuronami.cubic.internal.model.MolangParser;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable read-only variable provider for deterministic Molang expression evaluation.
 *
 * <p>Provides {@code query.anim_time} / {@code q.anim_time} automatically from {@link #animTimeSec()}
 * and supports arbitrary custom {@code query.*} / {@code variable.*} entries.
 */
public final class MolangContext {
    public static final MolangContext ZERO = new MolangContext(0.0, Collections.emptyMap());

    private final double animTimeSec;
    private final Map<String, Double> variables;

    private MolangContext(double animTimeSec, Map<String, Double> variables) {
        this.animTimeSec = Double.isFinite(animTimeSec) ? animTimeSec : 0.0;
        this.variables = variables;
    }

    public static MolangContext ofAnimTime(double animTimeSec) {
        if (animTimeSec == 0.0) {
            return ZERO;
        }
        return new MolangContext(animTimeSec, Collections.emptyMap());
    }

    public static Builder builder() {
        return new Builder();
    }

    public double animTimeSec() {
        return animTimeSec;
    }

    /**
     * Returns a copy of this context with {@code animTimeSec} replaced.
     */
    public MolangContext withAnimTime(double animTimeSec) {
        if (Double.compare(this.animTimeSec, animTimeSec) == 0) {
            return this;
        }
        return new MolangContext(animTimeSec, variables);
    }

    /**
     * Resolves a Molang variable or query name (case-insensitive, supporting {@code q.}, {@code v.},
     * {@code t.}, {@code c.} prefixes). Unbound variables default to {@code 0.0}.
     */
    public double resolve(String name) {
        if (name == null || name.isEmpty()) {
            return 0.0;
        }
        String canonical = MolangParser.canonicalizeVarName(name);
        Double custom = variables.get(canonical);
        if (custom != null) {
            return custom;
        }
        if ("query.anim_time".equals(canonical) || "anim_time".equals(canonical)) {
            return animTimeSec;
        }
        return 0.0;
    }

    public static final class Builder {
        private double animTimeSec;
        private final Map<String, Double> variables = new HashMap<>();

        private Builder() {
        }

        public Builder animTime(double animTimeSec) {
            if (!Double.isFinite(animTimeSec)) {
                throw new IllegalArgumentException("animTimeSec must be finite: " + animTimeSec);
            }
            this.animTimeSec = animTimeSec;
            return this;
        }

        public Builder var(String name, double value) {
            Objects.requireNonNull(name, "name");
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Molang variable '" + name + "' must be finite: " + value);
            }
            variables.put(MolangParser.canonicalizeVarName(name), value);
            return this;
        }

        public MolangContext build() {
            if (variables.isEmpty()) {
                return animTimeSec == 0.0 ? ZERO : new MolangContext(animTimeSec, Collections.emptyMap());
            }
            return new MolangContext(animTimeSec, Collections.unmodifiableMap(new HashMap<>(variables)));
        }
    }
}
