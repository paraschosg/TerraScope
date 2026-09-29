package com.terrascope.ui.shell;

import com.terrascope.service.TerraScopeException;

/** Brief messages that do not interrupt. May be called from any thread. */
public interface Toasts {

    void info(String message);

    void success(String message);

    void warning(String message);

    /** @param advice what the user can do; may be blank */
    void error(String message, String advice);

    default void error(TerraScopeException problem) {
        error(problem.getMessage(), problem.advice());
    }
}
