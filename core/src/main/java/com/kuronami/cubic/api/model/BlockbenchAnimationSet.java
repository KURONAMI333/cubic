package com.kuronami.cubic.api.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable named collection of {@link BlockbenchAnimation} clips parsed from a Bedrock
 * {@code .animation.json} file, together with its {@link LoadReport}.
 */
public final class BlockbenchAnimationSet {
    public static final BlockbenchAnimationSet EMPTY =
            new BlockbenchAnimationSet(Collections.emptyMap(), LoadReport.EMPTY);

    private final Map<String, BlockbenchAnimation> clips;
    private final LoadReport report;

    BlockbenchAnimationSet(Map<String, BlockbenchAnimation> clips, LoadReport report) {
        this.clips = clips.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(clips));
        this.report = Objects.requireNonNull(report, "report");
    }

    public Map<String, BlockbenchAnimation> clips() {
        return clips;
    }

    /**
     * Returns the clip with the given name, or {@code null} if not present.
     */
    public BlockbenchAnimation clip(String name) {
        return name != null ? clips.get(name) : null;
    }

    /**
     * Returns the clip with the given name, throwing {@link IllegalArgumentException} if missing.
     */
    public BlockbenchAnimation requireClip(String name) {
        Objects.requireNonNull(name, "name");
        BlockbenchAnimation clip = clips.get(name);
        if (clip == null) {
            throw new IllegalArgumentException(
                    "Animation clip '" + name + "' not found; available: " + clips.keySet());
        }
        return clip;
    }

    public boolean hasClip(String name) {
        return name != null && clips.containsKey(name);
    }

    public Set<String> names() {
        return clips.keySet();
    }

    public int size() {
        return clips.size();
    }

    public boolean isEmpty() {
        return clips.isEmpty();
    }

    public LoadReport report() {
        return report;
    }

    @Override
    public String toString() {
        return "BlockbenchAnimationSet[clips=" + clips.keySet() + "]";
    }
}
