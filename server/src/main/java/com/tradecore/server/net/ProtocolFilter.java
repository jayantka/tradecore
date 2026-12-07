package com.tradecore.server.net;

import java.io.ObjectInputFilter;

/**
 * Allow-list for objects read off a client socket. Java deserialization can
 * run code in any serializable class on the classpath, so the server only
 * accepts the shared protocol and model classes plus the JDK types they are
 * built from; anything else stops the read before the object is created.
 */
public final class ProtocolFilter {

    static final String PATTERN = "maxdepth=20;maxarray=100000;"
            + "com.tradecore.common.**;java.lang.*;java.util.*;!*";

    public static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(PATTERN);

    private ProtocolFilter() {
    }
}
