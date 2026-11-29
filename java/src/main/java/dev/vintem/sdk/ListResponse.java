package dev.vintem.sdk;

import java.util.List;

/** The {@code {"data": [...]}} wrapper of the list endpoints; resources return {@code data}. */
record ListResponse<T>(List<T> data) {}
