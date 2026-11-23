package com.tradecore.common.protocol;

import java.io.Serializable;

/**
 * Every object sent over the client/server socket. DRAFT shared contract:
 * agree changes as a team.
 *
 * <p>Senders must call {@code ObjectOutputStream.reset()} after each write,
 * or a re-sent object arrives as its first-sent state.
 */
public interface Message extends Serializable {

    int DEFAULT_PORT = 9090;
}
