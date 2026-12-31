package com.kuronami.cubic.api.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable collection of non-fatal load diagnostics produced while parsing Blockbench/Bedrock
 * geometry or animation assets.
 */
public final class LoadReport {
    public static final LoadReport EMPTY = new LoadReport(Collections.emptyList());

    public enum Severity {
        INFO,
        WARN
    }

    public record Entry(Severity severity, String code, String target, String message) {
        public Entry {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(message, "message");
        }
    }

    private final List<Entry> entries;
    private final int warningCount;

    private LoadReport(List<Entry> entries) {
        this.entries = entries;
        int warns = 0;
        for (Entry e : entries) {
            if (e.severity() == Severity.WARN) {
                warns++;
            }
        }
        this.warningCount = warns;
    }

    public static LoadReport of(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return EMPTY;
        }
        return new LoadReport(Collections.unmodifiableList(new ArrayList<>(entries)));
    }

    public List<Entry> entries() {
        return entries;
    }

    public List<Entry> warnings() {
        if (warningCount == 0) {
            return Collections.emptyList();
        }
        List<Entry> out = new ArrayList<>(warningCount);
        for (Entry e : entries) {
            if (e.severity() == Severity.WARN) {
                out.add(e);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public List<Entry> infos() {
        int infoCount = entries.size() - warningCount;
        if (infoCount == 0) {
            return Collections.emptyList();
        }
        List<Entry> out = new ArrayList<>(infoCount);
        for (Entry e : entries) {
            if (e.severity() == Severity.INFO) {
                out.add(e);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public int size() {
        return entries.size();
    }

    public int warningCount() {
        return warningCount;
    }

    public boolean hasWarnings() {
        return warningCount > 0;
    }

    public LoadReport merged(LoadReport other) {
        if (other == null || other.isEmpty()) {
            return this;
        }
        if (this.isEmpty()) {
            return other;
        }
        List<Entry> combined = new ArrayList<>(this.entries.size() + other.entries.size());
        combined.addAll(this.entries);
        combined.addAll(other.entries);
        return new LoadReport(Collections.unmodifiableList(combined));
    }

    @Override
    public String toString() {
        return "LoadReport[entries=" + entries.size() + ", warnings=" + warningCount + "]";
    }
}
