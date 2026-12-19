package br.isgh.logtomcat.group;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Acoes sobre um servidor. VIEW e implicito no acesso ao servidor e nunca e gravado. */
public enum ServerAction {
    VIEW, SEARCH, STREAM, DOWNLOAD;

    public static final Set<ServerAction> GRANTABLE = Collections.unmodifiableSet(EnumSet.of(SEARCH, STREAM, DOWNLOAD));
    public static final Set<ServerAction> ALL = Collections.unmodifiableSet(EnumSet.allOf(ServerAction.class));
}
