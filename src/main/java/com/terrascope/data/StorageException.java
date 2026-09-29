package com.terrascope.data;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * The database could not be read or written. Unchecked, because the services that read storage
 * declare no checked exception and a caller cannot repair a broken database.
 */
public final class StorageException extends UncheckedIOException {

    private static final long serialVersionUID = 1L;

    public StorageException(String message) {
        super(message, new IOException(message));
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause instanceof IOException io ? io : new IOException(message, cause));
    }
}
