package br.isgh.logtomcat.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Evento produzido por {@link LogFollower#poll()}. Imutavel. */
public final class FollowEvent {

    public enum Type { LINES, RESET, ROTATED }

    private final Type type;
    private final List<String> lines;
    private final String file;

    private FollowEvent(Type type, List<String> lines, String file) {
        this.type = type;
        this.lines = lines;
        this.file = file;
    }

    public static FollowEvent lines(List<String> lines) {
        return new FollowEvent(Type.LINES, Collections.unmodifiableList(new ArrayList<>(lines)), null);
    }

    public static FollowEvent reset() {
        return new FollowEvent(Type.RESET, Collections.<String>emptyList(), null);
    }

    public static FollowEvent rotated(String file) {
        return new FollowEvent(Type.ROTATED, Collections.<String>emptyList(), file);
    }

    public Type getType() { return type; }

    public List<String> getLines() { return lines; }

    public String getFile() { return file; }
}
