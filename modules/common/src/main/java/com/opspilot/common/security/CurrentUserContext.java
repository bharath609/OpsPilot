package com.opspilot.common.security;

/**
 * Request-scoped holder for the authenticated user. The JWT filter binds and
 * clears it; audit and outbox writers read the actor from here.
 */
public final class CurrentUserContext {

    private static final ThreadLocal<CurrentUser> CURRENT = new ThreadLocal<>();

    private CurrentUserContext() {
    }

    public static void set(CurrentUser user) {
        CURRENT.set(user);
    }

    public static CurrentUser get() {
        return CURRENT.get();
    }

    public static CurrentUser require() {
        CurrentUser user = CURRENT.get();
        if (user == null) {
            throw new IllegalStateException("No authenticated user in the current request");
        }
        return user;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
