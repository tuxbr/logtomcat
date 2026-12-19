package br.isgh.logtomcat.dockeragent.docker;

public record Target(Kind kind, String id, String name) {

    public enum Kind { CONTAINER, SERVICE }
}
